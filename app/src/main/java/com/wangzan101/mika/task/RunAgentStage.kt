package com.wangzan101.mika.task

import com.wangzan101.mika.core.agent.RetryingChatModel
import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.os.Build
import android.util.Log
import android.view.Display
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.channel.ownerTargets
import com.wangzan101.mika.cap.web.LazyWebPort
import com.wangzan101.mika.cap.web.WebHandover
import com.wangzan101.mika.cap.web.WebSites
import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.agent.ModelRouter
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.cap.web.WEB
import com.wangzan101.mika.core.learn.knowledge.ChannelFacts
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.learn.replay.RouteMatcher
import com.wangzan101.mika.core.run.RunInput
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.tool.HandBack
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.core.tool.HandoverActivity
import com.wangzan101.mika.takeover.HandoverActivityCounter
import com.wangzan101.mika.takeover.Takeover
import com.wangzan101.mika.takeover.TakeoverPort
import com.wangzan101.mika.takeover.stoppedAt
import com.wangzan101.mika.task.TaskRun.Companion.TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Run assembly: the Agent loop and takeover
/**
 * Gate before each step's action (shared by the main task and the sub-tasks it spawns): assistant disconnected, moved away, and lock-screen cycle are only checked when this step uses the phone.
 * [surface] is the screen this step is on (the main task and sub-tasks each look at their own dispatcher).
 */
internal fun TaskRun.stepGate(ph: RunPhone, taskGate: TaskGate, surface: () -> String?): suspend ((com.wangzan101.mika.core.agent.TaskState?) -> Unit) -> Unit = { w ->
    // Record that the task is about to touch the screen: only apps that appear on the Claire screen afterwards count as opened by the task (see AndroidScreen.openedByUser)
    phone?.screen?.agentActAt = android.os.SystemClock.uptimeMillis()
    if (ph.phoneScreen.acquired && surface() != WEB) phone?.screen?.let { phoneRuntime.awaitUserPick(it, taskGate, w) }
    // A lock-screen cycle happened while waiting at the gate: actions prepared for the old screen are voided, and the execution entry is replaced with an explanation of the result fed back to the model
    if (taskGate.pass({ ph.phoneScreen.acquired && surface() != WEB }, w))
        throw com.wangzan101.mika.core.safety.gate.ScreenRecoveryRequired()
}

internal suspend fun TaskRun.assembleAgent(a: RunAssembly, m: RunModels, ph: RunPhone, taskGate: TaskGate, mem: RunMemory, rec: RunRecord, pr: RunPrompt, web: LazyWebPort?, t: RunTools, priorTurns: List<Turn>): AgentLoop {
    var runRecords by a::runRecords
    var dispatcher by a::dispatcher
    var mcpEvents by a::mcpEvents
    var liveFeed by a::liveFeed
    val model = m.model
    val light = m.light
    val decision = m.decision
    val routedLight = m.routedLight
    val lightFallbacks = m.lightFallbacks
    val knowledge = m.knowledge
    val phoneScreen = ph.phoneScreen
    val apps = mem.apps
    val speed = mem.speed
    val switches = mem.switches
    val memory = mem.memory
    val profileSnapshot = mem.profileSnapshot
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val trace = rec.trace
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    val promptHook = t.promptHook
    val tools = t.tools

    //The index of the small application at the beginning (design draft §10.2): All the sources where the user is present are listed, and the Run data source only lists its own one; the conversation to which the small application is bound is followed by its business card.
    //Timing and condition checks are not provided (the loop of the subtask is created separately in RunToolStage, and it is not provided); if it cannot be read out, it is treated as if there is none, and the task is not blocked.
    val miniAppIndex = if (com.wangzan101.mika.miniapp.MiniApps.indexWanted(provenance.origin, runSpec.miniappScope, conditionCheck)) {
        withContext(Dispatchers.IO) {
            runCatching { com.wangzan101.mika.miniapp.MiniApps.get(service).index(goal, conversationId, runSpec.miniappScope) }
                .onFailure { MikaLog.w(TAG, "could not build the mini app index", it) }.getOrNull()
        }
    } else null

    // The main model's fallbacks come from the snapshot taken at start; changing settings mid-run only affects the next task.
    val chainModels = m.mainFallbacks
    val agent = AgentLoop(
        model, tools,
        basePrompt,
        promptTransform = { promptHook.transform(it) },
        gate = stepGate(ph, taskGate) { dispatcher?.surface }, knowledge = knowledge, screenMaps = memoryRuntime.screenMaps(), sink = sink, trace = trace, installedApps = { apps },
        appKinds = com.wangzan101.mika.cap.phone.SystemAppKinds(service),
        // Facts used to pick a channel: which apps are installed, which websites are logged in inside Claire, whether there is a built-in browser (not given when the owner isn't speaking)
        channelFacts = if (guest) null else suspend {
            val registry = WebSites.registry(service)
            ChannelFacts(
                installed = apps.map { it.first }.toSet(),
                loggedInSites = withContext(Dispatchers.IO) { registry.list().filter { it.loggedInByUser }.map { it.host }.toSet() },
                webAvailable = web != null,
                challengedSites = withContext(Dispatchers.IO) { registry.challengedSites() },
            )
        },
        maxSteps = env.evalHooks.maxSteps ?: runSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
        inputTimeoutMs = TaskService.INPUT_TIMEOUT_MS,
        // Ask / autonomous: in ask mode, payment, calls, uninstall and clearing ask first (confirmation gate and request_confirmation); in autonomous mode these don't ask either.
        // Switching from ask to autonomous mid-run stops asking from the next step; when it started autonomous, switching to ask applies to the next task
        confirmations = t.runApproval.gate(),
        approvals = t.runApproval,
        autonomous = t.runApproval.startedAutonomous,
        deskNote = brief,
        deskWords = withContext(Dispatchers.IO) {
            val store = com.wangzan101.mika.chat.ConversationStore.shared(service)
            store.deskParent(conversationId)?.let { parent ->
                store.turns(parent).filterNot(com.wangzan101.mika.core.agent.NoticeTurn::isNotice).map { it.userText }
            }.orEmpty()
        },
        miniapps = miniAppIndex,
        confirmTimeoutMs = TaskService.CONFIRM_TIMEOUT_MS,
        selfPackage = service.packageName,
        flags = speed,
        // Only takes effect when the light model can call tools and is not the same config or the same model group as the main model
        modelFallbacks = chainModels,
        router = routedLight?.let { ModelRouter(model, it, fallbacks = lightFallbacks) },
        // Task stage planning uses the light model (stages are only for UI tasks on the phone); falls back to the main model when not configured
        stagePlanner = light,
        // Route selection is an auxiliary judgement: use the light model, or the main model when none is configured
        routes = RouteMatcher(light ?: model, routeStore, knowledge, decision) { detail ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "jev_route", detail))
        },
        skills = catalog,
        memory = memory,
        interaction = service.interaction(conversationId, askPeer().also { askThread = it?.threadId }, key),
        profileSnapshot = profileSnapshot,
        streamReplies = true,
        stages = chipStages.takeIf { Build.VERSION.SDK_INT >= 36 && provenance.origin == RunOrigin.Ui },
        userScreens = userScreens,
        // Same website, contacting others repeatedly in an app, submitting: only where the user chose a slower operation pace, wait a random interval; "fast" doesn't wait extra
        outwardPacing = ph.pace.outwardPacing(),
        personaLabel = personaLabel,
    )
    loop = agent
    liveFeed = agent.events.subscribe(liveEvents)
    mcpExternalId?.let { mcpEvents = (service.application as MikaApp).remoteTasks.attach(it, agent.events) }
    // Wrap-up and learning are one-off calls outside the main loop: each carries its own fallback chain and retries
    kit = LearnKit(switches, memory, utterances, tools, agent, catalog, knowledge,
        RetryingChatModel(listOf(model) + m.mainFallbacks), light?.let { RetryingChatModel(listOf(it) + lightFallbacks) },
        runRecords, priorTurns)
    return agent
}

internal suspend fun TaskRun.assembleTakeover(a: RunAssembly, agent: AgentLoop, ph: RunPhone, t: RunTools) {
    var webStack by a::webStack
    val side = a.side
    val tools = t.tools
    suspend fun <T> io(fallback: T, call: () -> T): T =
        withContext(Dispatchers.IO) { runCatching(call).getOrDefault(fallback) }
    // Accessibility events on the main screen are subscribed only during takeover: with no subscriber, the service does not copy events
    var counter: HandoverActivityCounter? = null
    var counting: Job? = null
    val handover = Takeover(object : TakeoverPort {
        override suspend fun agentTopTask() = phone?.let { p -> p.display.current?.let { d -> io(-1) { p.shell.topTaskId(d.displayId) } } } ?: -1
        override suspend fun targetTask() = phone?.screen?.target?.value?.taskId ?: -1
        override fun targetPackage() = phone?.screen?.target?.value?.packageName
        override suspend fun packageOf(taskId: Int) = phone?.let { p -> io(null) { p.shell.packageOfTask(taskId) } }
        override suspend fun displayOf(taskId: Int) = phone?.let { p -> io(-1) { p.shell.displayOfTask(taskId) } } ?: -1
        override suspend fun moveToMain(taskId: Int) = moveTask(taskId, Display.DEFAULT_DISPLAY)
        override suspend fun moveBack(taskId: Int) = moveBackToAgent(taskId)
        override suspend fun restoreTarget() = moveBackTarget(ph, fromMainOnly = true)
        override fun setSound(packageName: String, on: Boolean) {
            val p = phone ?: return
            // If the handed-over app is the target app, use the copy the target belongs to; anything else uses the primary copy
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (on) {
                if (!p.audio.release(packageName, user)) MikaLog.w(TAG, "could not restore sound of $packageName for takeover")
            } else {
                p.audio.opened(packageName, user)
            }
        }
        override fun unmute(packageName: String) {
            val p = phone ?: return
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (!p.audio.unmute(packageName, user)) MikaLog.w(TAG, "could not restore sound of $packageName from pip takeover")
        }
        override fun muteAgain(packageName: String) {
            val p = phone ?: return
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (!p.audio.muteAgain(packageName, user)) MikaLog.w(TAG, "could not mute again $packageName from pip takeover")
        }
        override fun watchInput(packageName: String) {
            counting?.cancel()
            val c = HandoverActivityCounter(packageName).also { counter = it }
            // Subscribe immediately: the first interaction that follows must not be missed
            val a11y = phone?.a11y ?: return
            counting = side.launch(start = CoroutineStart.UNDISPATCHED) {
                a11y.eventsFor(Display.DEFAULT_DISPLAY).collect { e ->
                    c.onEvent(Display.DEFAULT_DISPLAY, e.packageName, e.eventType, e.className, e.eventTime, e.windowId to e.source?.hashCode())
                }
            }
        }
        override suspend fun handoverActivity(): HandoverActivity? {
            val c = counter ?: return null
            val pm = service.packageManager
            val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(c.packageName, 0)).toString() }.getOrNull()
            return HandoverActivity(c.inputCount, stoppedAt(phone?.a11y?.let { phoneRuntime.mainWindowTitle(it, c.packageName) }, label, c.lastActivity))
        }
        override fun stopWatching() {
            counting?.cancel()
            counting = null
            counter = null
        }
        override suspend fun resume(result: HandBack) { inbox.send(RunInput.HandBack(result)) }
        override fun cancel() { inbox.cancel() }

        // Web UI: bring the current tab (the same page) to the takeover UI on the main screen; for the phone UI return null and fall back to moving the task
        override suspend fun showWeb(reason: String, key: Int): Boolean? {
            // If no web page was ever opened, it cannot be on the web UI
            val w = webStack ?: return null
            if (tools.surface != WEB) return null
            val message = takeoverMessage(runState._state.value)
            return withContext(Dispatchers.Main) {
                w.showForTakeover(reason, message, key, webTakeoverActions(service, key, this@assembleTakeover.key)) { takeover?.waitKey }
            }
        }

        override suspend fun returnWeb(loggedIn: Boolean): HandoverActivity? =
            webStack?.let { w -> withContext(Dispatchers.Main) { w.returnFromTakeover(loggedIn) } }
    }, side, queue = service.takeoverQueue, remind = { service.refreshNotifications(this@assembleTakeover) })
    takeover = handover
    handoverRef = handover

    side.launch {
        agent.state.collect {
            if (it == TaskState.Idle) return@collect
            if (it is TaskState.Running && it.preview != null && (gate?.movedAwayPending == true || gate?.userOnPagePending == true || manualControl.state.value != com.wangzan101.mika.core.run.ManualControl.State.Automatic)) return@collect
            val previous = runState._state.value as? TaskState.Running
            if (it is TaskState.Running && previous != null && previous.preview != it.preview &&
                previous.copy(preview = it.preview) == it) {
                // Text deltas only refresh the chat; notifications, takeover and device wake-up do not need to re-run for every token.
                synchronized(runState.publishLock) { if (!runState.ended) runState.setState(it) }
                return@collect
            }
            handover.onState(it)
            publish(it)
            env.evalHooks.answerFor(it)?.let { answer -> agent.answerInput(answer) }
            env.evalHooks.decisionFor(it)?.let { approved -> agent.answerConfirmation(approved) }
        }
    }
    // When other tasks enter or leave the takeover queue, this task's takeover notification must be updated too (now first in line, or with one more behind it)
    side.launch { service.takeoverQueue.changes.collect { service.refreshNotifications(this@assembleTakeover) } }
    side.launch {
        combine(handover.stage, handover.problem) { stage, _ -> stage }.collect {
            runState._takeoverStage.value = it
            service.refreshNotifications(this@assembleTakeover)
        }
    }
}

/**
 * Where questions to the owner (dialing, consent to reset/clear) are sent: channel tasks ask that conversation; scheduled tasks ask the conversation where the plan was created, and if none, ask the owner's bound channel
 * (the most recently used one); null if neither exists, or for on-phone tasks (ask on the phone; a scheduled task can't reach anyone at this time).
 */
internal fun TaskRun.askPeer(): com.wangzan101.mika.core.run.ChannelPeer? = channelPeer ?: if (provenance.origin == RunOrigin.Trigger) {
    val app = service.application as MikaApp
    runCatching { app.channels.ownerTargets(com.wangzan101.mika.channel.ChannelActivity.lastActive(app)).firstOrNull() }.getOrNull()
} else null

/** Web takeover UI buttons → task service actions, carrying this wait's key and the task key (when multiple tasks run at once, only affects this one). */
private fun webTakeoverActions(context: Context, waitKey: Int, runKey: String?): (WebHandover.Action) -> Unit = { action ->
    when (action) {
        WebHandover.Action.HandBack -> TaskService.handBack(context, waitKey, runKey)
        WebHandover.Action.FinishedMyself -> TaskService.finishedMyself(context, waitKey, runKey)
        WebHandover.Action.Cancel -> TaskService.cancel(context, runKey)
        WebHandover.Action.PutAside -> TaskService.putAside(context, waitKey, runKey)
    }
}
