package com.wangzan101.mika.task

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.core.agent.SystemPrompt
import com.wangzan101.mika.core.prompt.PersonaPrompt
import com.wangzan101.mika.core.run.record.Redactor
import com.wangzan101.mika.core.learn.memory.UserUtterances
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.learn.knowledge.KnowledgeStore
import com.wangzan101.mika.core.learn.knowledge.GuideCatalog
import com.wangzan101.mika.core.run.record.RunSink
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.MemorySwitches
import kotlinx.coroutines.CancellationException
import androidx.webkit.WebViewCompat
import com.wangzan101.mika.cap.web.LazyWebPort
import com.wangzan101.mika.cap.web.WebStack
import com.wangzan101.mika.cap.web.KeptOrigin
import com.wangzan101.mika.cap.web.WebTab
import com.wangzan101.mika.browser.PageLoans
import com.wangzan101.mika.browser.UserBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.mika.core.assembly.legacyNames
import com.wangzan101.mika.core.cap.web.WEB
import com.wangzan101.mika.task.TaskRun.Companion.WEB_FRAME_MS
import com.wangzan101.mika.task.TaskRun.Companion.TAG

// Run assembly: model, run record, memory and knowledge, web, prompt
internal suspend fun TaskRun.assembleModels(snapshot: TaskModelSnapshot): RunModels? {
    val model = snapshot.main ?: return null
    // Asked by the user on a page in the browser: that page is lent to this task as the current web tab (see PageLoans); it can only be lent if the page is still open at start
    val pageLoan = if (provenance.origin == RunOrigin.Ui) withContext(Dispatchers.Main) { UserBrowser.existing()?.claim(conversationId, key) } else null
    val light = snapshot.light
    val decision = env.decisionModel(service)
    // Splitting the same model into two instances is neither cheaper nor faster; forbidding it for batch/teardown tools only adds reassignment and step-by-step operations.
    // This only skips the step-by-step split; light roles are still usable for auxiliary calls such as intent classification, titles and teardown.
    val routedLight = light?.takeIf { snapshot.routeLightSeparately }
    val vision = snapshot.vision
    val visionFallbacks = snapshot.visionFallbacks
    val lightFallbacks = snapshot.lightFallbacks

    val (knowledge, skills) = withContext(Dispatchers.IO) {
        // Not the owner speaking: only use the knowledge bundled with the app; learned notes are not provided
        if (guest) return@withContext KnowledgeStore(KnowledgeStore.loadBundled()) to GuideCatalog.loadBundled()
        // In self-learned app knowledge, tool names written before the rename are replaced with the current ones
        val learnedNotes = legacyNames().let { legacy -> memoryRuntime.appKnowledge().notes().mapValues { it.value.copy(text = legacy.rewrite(it.value.text)) } }
        KnowledgeStore(KnowledgeStore.loadBundled(), learnedNotes) to GuideCatalog.loadBundled()
    }
    return RunModels(model, pageLoan, light, decision, routedLight, vision, visionFallbacks, lightFallbacks,
        snapshot.mainFallbacks, knowledge, skills)
}

internal suspend fun TaskRun.assembleRecord(a: RunAssembly): RunRecord {
    var record by a::record
    var runRecords by a::runRecords
    val resources = a.resources
    val traces = a.traces
    val traceTicket = a.traceTicket
    // If the record can't be opened, don't record; the task still runs
    val sink: RunSink = withContext(Dispatchers.IO) {
        runCatching {
            val runs = (service.application as com.wangzan101.mika.MikaApp).runRecords.also { runRecords = it }
            runs.open(goal).also { opened ->
                record = opened
                runState._runId.value = opened.runId
                service.rememberRecord(this@assembleRecord, opened.runId)
                mcpExternalId?.let { ext ->
                    (service.application as? com.wangzan101.mika.MikaApp)?.remoteTasks?.rememberRun(ext, opened.runId)
                }
            }
        }.onFailure { MikaLog.w(TAG, "run record unavailable, running without it", it) }.getOrNull()
    } ?: RunSink.NONE
    val trace = record?.takeIf { traceTicket != null }?.let { run ->
        resources.acquire(Dispatchers.IO, traces.store::finish) { traces.start(traceTicket, run.runId) }
    }
    return RunRecord(sink, trace)
}

internal suspend fun TaskRun.assembleMemory(m: RunModels, ph: RunPhone): RunMemory {
    val skills = m.skills
    val phoneScreen = ph.phoneScreen
    // Which apps are installed: read once per task, treated as none if it can't be read; used as reference material
    val apps = try { phoneScreen.listApps() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    val speed = FeatureFlags.get(service).speedFlags()
    // Memory and personal skills: one shared copy per process; memory is always used, only evaluation and guests turn it off per run
    val switches = MemorySwitches().let { sw ->
        sw.copy(learnSkills = env.evalHooks.learnSkills ?: sw.learnSkills, autoRemember = env.evalHooks.rememberMemory ?: sw.autoRemember)
    }.let { sw ->
        // Not the owner speaking: same as the memory master switch being off (no retrieval, no injection, no extraction, no memory tools), and no skill learning or task summaries either
        if (guest) sw.copy(useMemory = false, autoRemember = false, learnSkills = false, rememberTasks = false) else sw
    }
    val memory = if (switches.useMemory) withContext(Dispatchers.IO) { memoryRuntime.store() } else null
    val taskMemory = if (switches.taskMemoryEnabled) withContext(Dispatchers.IO) { memoryRuntime.taskMemory() } else null
    val profileSnapshot = if (switches.useMemory) withContext(Dispatchers.IO) {
        runCatching { memoryRuntime.profile().snapshot() }.onFailure { MikaLog.w(TAG, "profile unavailable", it) }.getOrDefault(emptyList())
    } else emptyList()
    // What the user said this time: citations for memory and for skills written down at the user's request are checked against it (in memory only, cleared when the task starts)
    val utterances = UserUtterances()
    // Personal skills distilled before the rename: old tool names inside are swapped for the current ones at load time
    // Plugin skills use a snapshot taken at task start: enabling/disabling plugins mid-task only takes effect on the next task
    val catalog = if (guest) skills else GuideCatalog.withPersonal(
        skills, memoryRuntime.skills(), legacyNames()::rewrite,
        plugins = (service.application as MikaApp).plugins.skillsSnapshot(),
    )
    return RunMemory(apps, speed, switches, memory, taskMemory, profileSnapshot, utterances, catalog)
}

internal suspend fun TaskRun.assembleWeb(a: RunAssembly, ph: RunPhone): LazyWebPort? {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    val metrics = ph.metrics
    // Built-in browser: each task's own background web surface, tab pool and script engine, created only when a URL is first opened (tasks that only use the phone never create it);
    // web tools are not offered when the system has no WebView
    val webInstalled = runCatching { WebViewCompat.getCurrentWebViewPackage(service) != null }.getOrDefault(false)
    val web = if (!webInstalled) null else LazyWebPort {
        val stack = resources.acquire(Dispatchers.Main, WebStack::close) { WebStack.create(
                service, key, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
                assetLoaders = env.evalHooks.webAssetLoaders,
                // Downloads and uploads go through the workspace resolved for the current task: just a folder in the app's private directory, not requiring the sandbox to be installed
                workspace = SandboxDirs(service).let { d -> WebStack.Workspace(d.workspace(workspaceKey), d.gate, d.tree) },
            ) }
        webStack = stack
        // The page the model marked with web_keep_open stays in the background when the task ends, recorded under this turn (shown under that turn in the conversation, with a note when it's closed later)
        stack.keepOrigin = { KeptOrigin(conversationId, runState._runId.value, goal) }
        side.launch {
            // On the web surface, picture-in-picture shows what the web surface is displaying; clear the previous surface's frames when switching; see WebPreview for the display rules
            var last: String? = null
            while (true) {
                delay(WEB_FRAME_MS)
                val surface = dispatcher?.surface
                if (surface == WEB) runState._phoneFrames.value = null
                if (surface != last) {
                    runState._frames.value = null
                    last = surface
                }
                // When the current tab is the borrowed page it's right in front of the user, so no frames are shown, same as during handover
                val show = WebPreview.of(onWeb = surface == WEB, hasTab = stack.hasVisibleTab, handedOver = stack.handedOver || stack.onBorrowedTab)
                when (show) {
                    WebPreview.Frames -> withContext(Dispatchers.IO) { stack.host.latestFrame() }?.let { runState._frames.value = it }
                    WebPreview.Hidden, WebPreview.NoPage -> runState._frames.value = null
                    WebPreview.Off -> Unit
                }
                runState._webOpen.value = show.open
            }
        }
        stack.screen
    }
    return web
}

internal suspend fun TaskRun.lendPage(a: RunAssembly, m: RunModels, ph: RunPhone, web: LazyWebPort?) {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val pageLoan = m.pageLoan
    val phoneScreen = ph.phoneScreen
    // Borrowed page: build the whole web stack up front and borrow it in as the current tab; pause when the user touches it (not counted while operating on the phone screen at that moment)
    if (pageLoan != null && web != null && web.prepare()) webStack?.let { stack ->
        withContext(Dispatchers.Main) {
            stack.borrowedTouches = { pageLoan.touches }
            UserBrowser.existing()?.loans?.bind(pageLoan, object : PageLoans.Borrower<WebTab> {
                override fun take(tab: WebTab) = stack.borrow(tab)
                override fun giveBack(tab: WebTab) = stack.giveBack(tab)
                override fun swap(prev: WebTab, next: WebTab) = stack.swapBorrowed(prev, next)
                override fun adopt(tab: WebTab) = stack.adopt(tab)
                override fun touched() {
                    if (stack.onBorrowedTab && !(phoneScreen.acquired && dispatcher?.surface != WEB)) phoneRuntime.userOnPage()
                }
            })
        }
    }
}

internal suspend fun TaskRun.assemblePrompt(a: RunAssembly, priorTurns: List<Turn>): RunPrompt {
    // Screens the user sent in this conversation (stored with the conversation in the workspace)
    val userScreens = (service.application as MikaApp).userScreens.source(conversationId)
    // The persona is the active one selected in settings and is the same for every conversation; condition checks are internal read-only JSON checks and don't inherit a persona.
    // Evals that swap the model provider don't carry it either (same as the fallback chain): whatever persona is selected on this device must not change eval results.
    // Bindings previously stored in the file beside the conversation are no longer read.
    val persona = if (conditionCheck ||
        env.modelFactory !== TaskEnvironment.defaultModelFactory) null
    else (service.application as MikaApp).personas.active()
    // The nickname is the assistant's self-designation (Claire by default): both the identity sentence and the fixed header of the persona layer use it.
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    // The persona is appended after identity, guidelines and general rules; subtasks and the main task use the same one.
    // When all options are at their defaults and the body is empty, there is no layer to append.
    val personaLayer = persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) }
    val appLang = AppLanguage.current(service)
    val promptWithPersona = SystemPrompt.withPersona(SystemPrompt.identity(assistant), personaLayer)
    // Group turn: tell the model this is a group chat and whether the speaker is the user themself
    val groupPeer = channelPeer?.takeIf { it.group != null }
    val withGroup = groupPeer?.let { peer ->
        val owner = (service.application as MikaApp).channels.runtimeFor(peer.channelId)?.isOwnerSender(peer) == true
        SystemPrompt.inGroup(promptWithPersona, owner, peer.peerId)
    } ?: promptWithPersona
    val basePrompt = SystemPrompt.withLanguage(withGroup, appLang.tag)
    // The persona was used this turn: a persona layer was composed, or only the nickname changed; if neither, record nothing
    val personaLabel = if (persona != null && (personaLayer != null || assistant != PersonaPrompt.DEFAULT_NICKNAME)) {
        Redactor.text("${persona.name} · v${persona.revision}")
    } else null
    val runSpec = RunSpec(RunId(key), goal, conversationId,
        priorTurns,
        provenance, if (conditionCheck) setOf("web", "sandbox") else null, readOnly = conditionCheck,
        preauthorizedCallNumber = preauthorizedCallNumber,
        //The condition check is read-only, does not install small applications, and is limited to the writing time only.
        miniappScope = miniappScope.takeIf { !conditionCheck }, miniappFeed = miniappFeed.takeIf { !conditionCheck },
        guest = guest, replay = !env.evalHooks.skipReplay)
    return RunPrompt(userScreens, basePrompt, personaLabel, runSpec)
}
