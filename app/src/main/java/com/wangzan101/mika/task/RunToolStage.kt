package com.wangzan101.mika.task

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.core.screen.uistate.IdleScroll
import com.wangzan101.mika.core.screen.uistate.PlacePace
import kotlin.random.Random
import com.wangzan101.mika.settings.ui.StatusCopy
import com.wangzan101.mika.cap.sandbox.GrantedFolderFiles
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.phone.setup.RootShell
import com.wangzan101.mika.cap.root.RootCommands
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.channel.AndroidChannelOwnerPort
import com.wangzan101.mika.core.run.ChildAgentRunner
import com.wangzan101.mika.core.screen.vision.VisionService
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.media.BitmapImageOps
import com.wangzan101.mika.cap.web.LazyWebPort
import com.wangzan101.mika.cap.web.WebStack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.assembly.pagePacing
import com.wangzan101.mika.core.cap.web.WEB

private const val DEVICE_FILES_CAPABILITY = "device_files"

/** Same condition as core TaskTools.phoneFiles: only the owner's main task gets device files; subtasks, group chats, MCP and read-only runs don't get them. */
internal fun allowsDeviceFiles(runSpec: RunSpec): Boolean {
    val capabilities = runSpec.capabilities
    return runSpec.provenance.ownerTask && runSpec.provenance.origin != RunOrigin.Child &&
        !runSpec.readOnly &&
        (capabilities == null || DEVICE_FILES_CAPABILITY in capabilities)
}

internal fun allowsFolderGrants(status: SandboxStatus, runSpec: RunSpec) =
    status !is SandboxStatus.Unsupported && allowsDeviceFiles(runSpec)

// Run assembly: tool dispatcher
internal suspend fun TaskRun.assembleTools(a: RunAssembly, m: RunModels, ph: RunPhone, mem: RunMemory, rec: RunRecord, pr: RunPrompt, web: LazyWebPort?): RunTools {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    val model = m.model
    val vision = m.vision
    val visionFallbacks = m.visionFallbacks
    val appAccess = ph.appAccess
    val metrics = ph.metrics
    val pace = ph.pace
    val accessedPhone = ph.accessedPhone
    val speed = mem.speed
    val memory = mem.memory
    val taskMemory = mem.taskMemory
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    // External MCP servers are only connected for the main task; subtasks/condition checks/evals don't connect them, to avoid bypassing the parent task's approvals and hurting eval reproducibility
    if (!conditionCheck && !guest) {
        // Connected ones belong to resources right away: they are closed when the scope is torn down (including cancellation, failure and being stopped mid-connect), releasing the stdio server processes and sandbox leases with them
        mcpConnections = (service.application as MikaApp).mcpServers.connectionsFor(
            resources,
            com.wangzan101.mika.mcp.ConversationMcpResultStore(SandboxDirs(service), workspaceKey),
            workspaceKey.wire,
        )
        // Servers that failed to connect or didn't connect before the overall deadline only get a one-line note on the task card, without interrupting the task; details are in the health status on the settings page
        mcpConnections?.failures?.takeIf { it.isNotEmpty() }?.let { failures ->
            val store = (service.application as MikaApp).mcpServers
            val names = store.servers.value.associate { it.id to it.name }
            (runState._state.value as? TaskState.Running)?.let {
                publish(it.copy(note = tr(R.string.mcp_servers_run_failed, failures.joinToString(", ") { f -> names[f.first] ?: f.first })))
            }
        }
    }
    // Which capabilities each origin gets is looked up in OriginCapabilities; below only this run's conditions are layered on
    val allowed = OriginCapabilities.of(provenance)
    // Ask / autonomous: tasks handed over from the computer, or whose conversation has a notification notice (text written by someone else), ask first regardless of the switch;
    // When eval supplies auto-answered confirmations, it is testing the confirmation gate, so run in ask mode too
    val evalAsks = env.evalHooks.autoDecideConfirmation != null
    val runApproval = (service.application as MikaApp).approvalControl.start(alwaysAsk = allowed.alwaysAsk || noticeTainted || evalAsks)
        .also { a.approval = it }
    // Plugins: environment variables, tool specs and the prompt hook share the same script entry point
    val pluginRunner = com.wangzan101.mika.plugin.PluginScriptRunner(
        envProvider = { com.wangzan101.mika.settings.EnvVarStore.get(service).all() })
    val pluginTools = (service.application as MikaApp).plugins.toolSpecs()
    val promptHook = com.wangzan101.mika.plugin.PluginPromptHook(
        (service.application as MikaApp).plugins, pluginRunner, { model.name },
        { com.wangzan101.mika.settings.EnvVarStore.get(service).all() })
    //Mini application (Design Draft §10.1): Install it without checking the conditions; save it, write it in and draw a card in the dialog (run::addMiniApp).
    //The subtask also takes this share: its RunSpec is read-only, leaving only miniapp_open and miniapp_query, and the scope follows the parent task. If you can't get it, just pretend it's not there and don't block the mission.
    val miniApps = runCatching {
        val apps = com.wangzan101.mika.miniapp.MiniApps
        if (apps.toolsWanted(conditionCheck)) apps.get(service).taskPort(this::addMiniApp) else null
    }.onFailure { MikaLog.w(TaskRun.TAG, "mini apps unavailable for this task", it) }.getOrNull()
    val searchSettings = com.wangzan101.mika.settings.WebSearchSettings.get(service)
    // The vision model is shared by the main task and subagents: subagents can see images too, and images sent to the model use the same encoding
    val visionService = vision?.let {
        VisionService(it, BitmapImageOps, fallbacks = visionFallbacks, onModelSwitch = { from, to, _ ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "vision_fallback", "${from.name} -> ${to.name}"))
        })
    }
    // Subagents (spawn_agent): given to the owner's own tasks (on-device, private channel, scheduled) and to tasks handed over from the computer (MCP); subtasks use the same confirmations as the main task, and payments via MCP still ask first.
    // Subtasks can tap, swipe and fill like the main task: when only one is dispatched at a time they share the main task's phone screen (the main task is waiting on it), and parallel ones each open a web tab
    val childRunner = if (allowed.childAgents && web != null) ChildAgentRunner(
        create = { childSpec, childResources ->
            val childWeb = if (childSpec.parallelChild) {
                WebStack.childPort(service, childSpec.id.value, metrics.widthPixels, metrics.heightPixels,
                    metrics.densityDpi, childResources, env.evalHooks.webAssetLoaders)
            } else web
            val childTools = toolDispatcher(accessedPhone, model.capabilities.vision,
                web = childWeb, webPacing = { pace.pagePacing() }, webPlacePace = { PlacePace.of(catalog.sitePace(it)) },
                webIdleScroll = { IdleScroll(Random.Default) },
                appPacing = { pace.appPacing() }, appTempo = { pace.of(it).tempo }, appCapped = { pace.capped(it) }, appIdleScroll = { IdleScroll(Random.Default) },
                vision = visionService, imageOps = BitmapImageOps,
                sandbox = sandbox, workspace = { workspaceKey.wire }, runSpec = childSpec,
                conversationId = conversationId, inlineScreen = true,
                stableRefs = true, deepLinks = speed.deepLinks,
                adaptiveVision = true,
                //Subagents can also search and read web pages without opening a browser: no need to return to the browser when searching for information in parallel.
                webSearch = searchSettings.service(), webFetch = searchSettings.fetch(),
                miniapps = miniApps)
            childTools.manualControl = manualControl
            AgentLoop(model, childTools, basePrompt, maxSteps = childSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
                // Subtasks follow ask/autonomous; under ask they go through the gate too, and any step that spends money is never performed in a subtask
                confirmations = runApproval.gate(), approvals = runApproval, autonomous = runApproval.startedAutonomous,
                promptTransform = { promptHook.transform(it) },
                // Subtasks also operate the phone (one at a time, see SpawnAgent): same per-step gate as the main task, and they don't touch Claire's own UI
                gate = gate?.let { g -> stepGate(ph, g) { childTools.surface } } ?: {}, selfPackage = service.packageName,
                flags = speed, outwardPacing = pace.outwardPacing(), personaLabel = personaLabel)
        },
        store = (service.application as MikaApp).childRuns,
        ownerAlive = { job?.isActive == true },
    ).also { children = it } else null
    // Self port: only for on-device UI main tasks; subtasks, condition checks, scheduled tasks, channels and MCP don't get it.
    // Read-only state tools are always provided; operating tools wait until the user enables "allow Claire to operate its own UI".
    val selfPort = if (allowed.selfPort && !conditionCheck) {
        (service.application as? MikaApp)?.let { app -> com.wangzan101.mika.self.AndroidSelfPort(app, conversationId, key) }
    } else null
    val deviceImports = if (allowed.deviceImports && !runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val folders = if (allowsFolderGrants(sandbox.status(), runSpec)) sandbox.folderFiles as? GrantedFolderFiles else null
    //Copy the files found in the photo album into the workspace: the same permission as reading media can also be used for scheduled and channel tasks
    val mediaImports = deviceImports ?: if (!runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val tools = toolDispatcher(accessedPhone, model.capabilities.vision, catalog, recordFrames = true,
        vision = visionService,
        phoneData = (service.application as MikaApp).phoneData.takeIf { !conditionCheck },
        mediaImporter = mediaImports?.takeIf { !conditionCheck }?.let { imports ->
            val phoneData = (service.application as MikaApp).phoneData
            com.wangzan101.mika.core.cap.phonedata.MediaImporter { id, workspace ->
                val (uri, name) = phoneData.mediaSource(id)
                imports.fromMedia(uri.toString(), name, workspace) {
                    service.contentResolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(id)
                }
            }
        },
        phoneCalls = (service.application as MikaApp).callPort.takeIf {
            !conditionCheck && (service.application as MikaApp).calls.settings.state.value.enabled
        },
        // settings_list and settings_set are always provided; only the few reversible preferences listed by SelfConfigImpl can be changed
        selfConfig = com.wangzan101.mika.settings.SelfConfigImpl(FeatureFlags.get(service)),
        stableRefs = true, inlineScreen = true,
        adaptiveVision = true,
        deepLinks = speed.deepLinks, memory = memory, profile = if (memory != null) memoryRuntime.profile() else null,
        taskMemory = taskMemory,
        utterances = utterances, conversationId = conversationId,
        web = web,
        // Browsing one site page by page: when a slower pacing level is chosen, top up the dwell before turning the page; "Fast" only waits for the page to load
        webPacing = { pace.pagePacing() },
        // While dwelling, scroll the page gently a few times like a human
        webIdleScroll = { IdleScroll(Random.Default) },
        // Operating inside apps step by step: pause between actions, pause longer in apps that throttle browsing speed, with a cap on the number of screens
        // (global tier + per-app overrides in settings)
        appPacing = { pace.appPacing() },
        appTempo = { pace.of(it).tempo },
        appCapped = { pace.capped(it) },
        appIdleScroll = { IdleScroll(Random.Default) },
        // Uploads only accept regular files inside the current workspace (same path rules as the sandbox); the skills directory and anything outside the workspace are out of bounds
        workspacePath = web?.let { { p: String -> sandbox.uploadCheck(workspaceKey, p) } },
        // Conversations in the same project share p:<projectId>; the rest are isolated per conversation
        sandbox = sandbox, workspace = { workspaceKey.wire },
        deviceFiles = deviceImports?.takeIf { allowsDeviceFiles(runSpec) }?.let { imports ->
            AndroidDeviceFiles(phoneServices.hub, com.wangzan101.mika.settings.DeviceDirectoryStore.get(service), imports, folders)
        },
        audio = audioPort,
        image = imagePort,
        // Saving to the album is requested by the user in the conversation, no extra confirmation; the count is fixed internally
        imageSaveEnabled = true,
        imageAskBeforeSave = false,
        imageMaxPerTask = com.wangzan101.mika.settings.ImageSettingsState.MAX_PER_TASK,
        video = videoPort,
        videoGeneration = videoGenerationPort,
        // Duration, aspect ratio and resolution are passed by the model each time per the user's words; these are only fallbacks when unspecified
        videoMaxPerTask = com.wangzan101.mika.settings.VideoSettingsState.MAX_PER_TASK,
        videoDurationSec = com.wangzan101.mika.settings.VideoSettingsState.DEFAULT_DURATION_SEC,
        videoAspect = com.wangzan101.mika.settings.VideoSettingsState.DEFAULT_ASPECT,
        videoResolution = com.wangzan101.mika.settings.VideoSettingsState.DEFAULT_RESOLUTION,
        transcribeProvider = ::transcribePort,
        // Saving audio works like saving images: save when the user asks in the conversation, no extra confirmation
        audioSaveEnabled = true,
        audioAskBeforeSave = false,
        audioSpeakTool = audioSettings.state.value.speakTool,
        onSandboxCommand = { phoneRuntime.sandboxNote(StatusCopy.sandboxCommand(it, phoneRuntime.sandboxOnline())) },
        onSandboxProgress = { phoneRuntime.sandboxNote(StatusCopy.sandboxProgress(it, phoneRuntime.sandboxOnline())) },
        onSandboxPreparing = { phoneRuntime.sandboxNote(StatusCopy.RUNTIME_PREPARING) },
        onSandboxScript = { phoneRuntime.sandboxNote(StatusCopy.sandboxScript(phoneRuntime.sandboxOnline())) },
        imageOps = BitmapImageOps, runSpec = runSpec,
        userScreens = userScreens,
        // Scheduled plans: can be created on the phone and in message channels; ones created in a channel record the channel and send the result back there when due
        scheduleTrigger = when {
            !allowed.schedule -> null
            provenance.origin != RunOrigin.Channel -> { trigger -> TriggerRuntime.schedule(service, trigger) }
            else -> channelPeer?.let { peer -> { trigger -> TriggerRuntime.schedule(service, trigger.copy(channelPeer = peer)) } }
        },
        scheduleAdmin = if (allowed.scheduleAdmin) LocalScheduleAdmin(service) else null,
        childHost = childRunner,
        // Personal skills written down or rewritten at the user's request (stored in the same place as the self-learned ones, immediately visible in settings)
        personalSkills = memoryRuntime.skills(),
        //Users import other people's skills when giving links in conversations (to be confirmed)
        skillFetch = com.wangzan101.mika.skills.SkillSources.fetch,
        //The running records of previous rounds of this conversation (read-only; history_read only recognizes the rounds of this conversation in runSpec)
        runRecords = (service.application as MikaApp).runRecords.reader(),
        // Raw notifications from the last two days and stored daily, weekly and monthly summaries (accumulated by the proactive feature): for the owner's own tasks; not touched when the proactive feature is off
        notices = if (allowed.notices && !conditionCheck && FeatureFlags.get(service).proactive()) {
            (service.application as MikaApp).proactive.noticeSource()
        } else null,
        // Owner result push: when the owner has bound a channel, give it to the owner's own tasks; whether to send is decided by the model per the user's words; binding snapshot, recheck and same-text idempotency all live on the sender side
        channelOwner = if (allowed.channelOwner && !conditionCheck) {
            AndroidChannelOwnerPort(service.application as MikaApp, key).takeIf { it.channels().isNotEmpty() }
        } else null,
        mcpServers = mcpEndpoints(),
        //Universal search is only provided when explicitly configured and enabled by the user; otherwise search with the browser continues.
        webSearch = searchSettings.service(),
        //Read the webpage without opening the browser: always give (get it directly); when Ollama is selected for web search, first get it through Ollama
        webFetch = searchSettings.fetch(),
        //On a rooted phone, the user has turned on "Allow Claire to execute root commands" before registering the root tool (subtasks and condition checks are not allowed)
        root = phoneServices.shellManager.root.takeIf { !conditionCheck && it.commandsAllowed() }
            ?.let { r -> RootCommands(RootShell::su, r::commandsAllowed) { a -> if (a == null) r.suGone() else r.commandsDenied(a) } },
        // View/operate Claire itself: if there is a self port (phone UI main task), provide both
        self = selfPort,
        selfOperate = selfPort,
        pluginTools = pluginTools, pluginScriptRunner = pluginRunner,
        pluginArgsDir = java.io.File(service.cacheDir, "plugin-args"),
        miniapps = miniApps,
        // Only provided when ChatGPT Skydive is logged in in settings and this phone can do WebRTC (not for condition checks or subtasks)
        skydive = skydivePort(conditionCheck || provenance.origin == RunOrigin.Child))
    dispatcher = tools
    tools.manualControl = manualControl
    manualTargetNow = target@{
        if (stopPressed || job?.isActive != true || takeover?.handedOver == true) return@target null
        val frame = runState._frames.value ?: return@target null
        if (dispatcher?.surface == WEB) {
            val stack = webStack ?: return@target null
            val tab = stack.pool.current(key) ?: return@target null
            if (!runState._webOpen.value || stack.handedOver || stack.onBorrowedTab) return@target null
            TaskRun.ManualTarget(stack.screen, "web:${tab.id}", frame.width, frame.height, stack.host.width, stack.host.height)
        } else {
            val p = phone ?: return@target null
            val display = p.display.current ?: return@target null
            if (runState._webOpen.value || !a.previewAllowed()) return@target null
            TaskRun.ManualTarget(accessedPhone, "phone:${display.displayId}", frame.width, frame.height, display.width, display.height)
        }
    }
    side.launch { manualControl.state.collect { loop?.state?.value?.let(::publish) } }
    return RunTools(runApproval, promptHook, tools)
}

/** Skydive entry for this task: only available when logged in and the phone supports it. */
private fun TaskRun.skydivePort(excluded: Boolean): com.wangzan101.mika.core.cap.phone.skydive.SkydivePort? {
    if (excluded) return null
    val store = com.wangzan101.mika.settings.SkydiveAccountStore.get(service)
    if (store.account.value == null || !com.wangzan101.mika.cap.phone.skydive.AndroidSkydivePort.supported(service)) return null
    return com.wangzan101.mika.cap.phone.skydive.AndroidSkydivePort(
        service, com.wangzan101.mika.settings.ProviderStore.shortHttp,
        display = { phone?.display?.current },
        credentials = { fresh -> store.tokens.get(fresh) },
    )
}
