package com.wangzan101.mika

import com.wangzan101.mika.diag.MikaLog
import android.app.Application
import android.content.ComponentCallbacks2
import android.net.Uri
import android.util.Log
import com.wangzan101.mika.R
import com.wangzan101.mika.voice.ondevice.OnDeviceEngines
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.AttachmentLimits
import com.wangzan101.mika.cap.sandbox.Attachments
import com.wangzan101.mika.cap.sandbox.RuntimePreparer
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxOwner
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.cap.sandbox.ShareExporter
import com.wangzan101.mika.cap.sandbox.SkillsSync
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.cap.web.SiteRegistry
import com.wangzan101.mika.cap.web.WebFiles
import com.wangzan101.mika.cap.web.WebOwner
import com.wangzan101.mika.cap.web.cdp.WebDevtools
import com.wangzan101.mika.capsule.AppForeground
import com.wangzan101.mika.capsule.CapsuleController
import com.wangzan101.mika.chat.AndroidBranchWorkspace
import com.wangzan101.mika.chat.AutoArchive
import com.wangzan101.mika.chat.ConversationDeleter
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat
import com.wangzan101.mika.chat.ProjectDeleter
import com.wangzan101.mika.chat.ProjectEnvStore
import com.wangzan101.mika.chat.ProjectStore
import com.wangzan101.mika.chat.SharedDraftStore
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.frontdesk.DeskRegistry
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.run.Outbox
import com.wangzan101.mika.core.run.RunStore
import com.wangzan101.mika.core.model.usage.UsageLedger
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.workspace.SandboxTree
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.ResourceTexts
import com.wangzan101.mika.i18n.UiText
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.memory.AppLearningActions
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.record.DetailedTraces
import com.wangzan101.mika.knowledge.FileRouteStore
import com.wangzan101.mika.settings.ApprovalControl
import com.wangzan101.mika.settings.ApprovalStore
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.proactiveTarget
import com.wangzan101.mika.settings.proactiveTargeted
import com.wangzan101.mika.settings.ttsModel
import com.wangzan101.mika.task.FileChildRunStore
import com.wangzan101.mika.task.FileOutboxStore
import com.wangzan101.mika.task.FileRunStateStore
import com.wangzan101.mika.task.LocalChannel
import com.wangzan101.mika.task.RemoteTaskHub
import com.wangzan101.mika.task.ResourceScheduler
import com.wangzan101.mika.task.RunRecovery
import com.wangzan101.mika.task.TaskCenterState
import com.wangzan101.mika.task.TaskEnvironment
import com.wangzan101.mika.task.TaskRecovery
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.task.TriggerOutcomes
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.teach.TeachRuntime
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.chat.ui.ChatViewModel
import com.wangzan101.mika.chat.ui.TaskActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * App container: services shared across the process are each created once here and handed to the Android entry points
 * (UI, services, broadcasts, providers) through their respective Owner interfaces,
 * while the rest of the code receives them via constructor parameters. The assistant process (HelperMain,
 * ShellService) does not have this object and uses none of the services here.
 */
class MikaApp : Application(), WebOwner, SandboxOwner, TaskEnvironment.Owner, PhoneServices.Owner,
    MemoryRuntime.Owner, ProviderStore.Owner, FileRouteStore.Owner, TaskRecovery.Owner,
    com.wangzan101.mika.settings.VoiceSettings.Owner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** A scope that outlives pages: cleanup that must finish after a page is destroyed (such as writing back a call transcript) goes here. */
    val appScope: CoroutineScope get() = scope

    /** Phone capability services: the built-in assistant, the shared shell connection, pairing, and the "go to settings" prompt. */
    override val phone: PhoneServices by lazy { PhoneServices(this) }

    /** DevTools session entry point for web tabs: one per process; when it cannot connect, it connects via the built-in assistant. */
    override val webDevtools: WebDevtools by lazy { WebDevtools(phone.hub::openDevtoolsSocket) }

    /** Upper bound on the total number of tabs shared by the tab pools of all tasks. */
    val resources = ResourceScheduler()
    val detailedTraces by lazy { DetailedTraces(this) }

    val remoteTasks by lazy { RemoteTaskHub(this) }
    internal fun workflowInterrupted(attemptId: String) {
        scope.launch(Dispatchers.IO) { workflows.complete(attemptId, false, "", "interrupted") }
    }
    /** The user paused Claire just as this step reached the task service: record a failure, leave the flow awaiting confirmation, and let the user decide after resuming. */
    internal fun workflowPaused(attemptId: String) {
        scope.launch(Dispatchers.IO) { workflows.complete(attemptId, false, "", com.wangzan101.mika.core.run.PauseFlag.REASON) }
    }
    val workflows by lazy {
        com.wangzan101.mika.workflow.WorkflowRuntime(
            com.wangzan101.mika.workflow.WorkflowStore(
                java.io.File(filesDir, com.wangzan101.mika.workflow.WorkflowStore.FILE),
                com.wangzan101.mika.settings.KeystoreKeyCipher("mika-workflows"),
            ),
            com.wangzan101.mika.settings.MikaPause.get(this),
        ) { dispatch -> TaskService.startWorkflow(this, dispatch.attemptId) }
    }


    /** Call feature: the settings page owns the switch and credentials; CallRuntime hosts local state and real-time voice, and AndroidPhoneCallPort is the tool entry point given to the model. */
    private val callRuntime = lazy { com.wangzan101.mika.calls.CallRuntime(this) }
    val calls by callRuntime
    internal val runningCalls get() = if (callRuntime.isInitialized()) calls else null
    val callPort by lazy { com.wangzan101.mika.calls.AndroidPhoneCallPort(calls) }

    /** 手机数据工具(短信、通话记录、联系人、日历、健康、设置……)的 App 侧实现。 */
    val phoneData by lazy {
        val phone = com.wangzan101.mika.cap.phone.PhoneServices.of(this)
        com.wangzan101.mika.cap.phonedata.AndroidPhoneData(this, { phone.shellManager.commandRunner }, { phone.hub.shell.value })
    }

    /** Web 控制台读的对话与运行中任务;只读,不参与任务执行。 */
    val remoteCompanion by lazy {
        com.wangzan101.mika.chat.RemoteConversationReader(conversations) { taskState.runs.value }
    }

    /** WeChat channel: credentials, listener and channel adapter are one per process; tasks are still executed by TaskService. */
    val wechat by lazy {
        com.wangzan101.mika.wechat.WechatRuntime(this,
            com.wangzan101.mika.wechat.WechatStore(java.io.File(filesDir, "wechat"),
                com.wangzan101.mika.settings.KeystoreKeyCipher("mika-wechat-account")))
    }

    /** Telegram Bot channel: encrypted token, long-polling monitor, and Channel adapter. */
    val telegram by lazy {
        com.wangzan101.mika.telegram.TelegramRuntime(this,
            com.wangzan101.mika.telegram.TelegramStore(java.io.File(filesDir, "telegram"),
                com.wangzan101.mika.settings.KeystoreKeyCipher("mika-telegram-account")))
    }

    /** Discord 渠道：Bot Token、Gateway 监听与渠道适配器；任务仍由 TaskService 执行。 */
    val discord by lazy { com.wangzan101.mika.discord.DiscordRuntime(this) }

    /** Slack 渠道：Bot/App Token、Socket Mode 监听与渠道适配器；任务仍由 TaskService 执行。 */
    val slack by lazy { com.wangzan101.mika.slack.SlackRuntime(this) }

    /**
     * 远程渠道登记表:按 id 找渠道、问能否解锁、启动时拉起、完全退出时停下都走这里。
     * 新增渠道在这里加一行(再加设置页入口、清单里的服务、备份列表里的加密文件各一行)。
     */
    val channels by lazy {
        com.wangzan101.mika.channel.RemoteChannels(listOf(
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.wechat.WechatChannel.ID) { wechat },
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.telegram.TelegramChannel.ID) { telegram },
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.discord.DiscordChannel.ID) { discord },
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.slack.SlackChannel.ID) { slack },
        ))
    }

    /** 本机授权的主屏唤醒/解锁；电脑连接和无人值守定时任务共用同一条确定性流程。 */
    val deviceAccess by lazy { com.wangzan101.mika.device.AndroidDeviceAccess(this) { phone.hub.shell.value } }

    /**
     * Computer connection (MCP): switch, access token (encrypted and stored like the providers' keys), listener. The LAN
     * kind is off by default;
     * the USB kind is turned on by the computer via adb and lasts only until this shutdown (the boot id is the same as
     * what `settings get global boot_count` reads in the shell).
     */
    val mcp by lazy {
        val settingsDir = java.io.File(filesDir, "settings")
        val settings = com.wangzan101.mika.settings.McpSettings(settingsDir, com.wangzan101.mika.settings.KeystoreKeyCipher("mika-mcp-token"))
        val history = com.wangzan101.mika.task.PhoneHistory(conversations, com.wangzan101.mika.record.RunStore(this), detailedTraces.store,
            allowed = { settings.historyEnabled.value }, live = { remoteTasks.list(100) })
        com.wangzan101.mika.mcp.McpRuntime(this, settings,
            com.wangzan101.mika.settings.McpUsbSettings(settingsDir,
                bootId = { android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.BOOT_COUNT) ?: "null" },
                infoFile = { getExternalFilesDir(null)?.let { java.io.File(it, com.wangzan101.mika.core.mcp.McpUsb.INFO_FILE) } },
                migrateTaskOwner = remoteTasks::migrateUsbOwner),
            remoteTasks, deviceAccess,
            com.wangzan101.mika.settings.RelaySettings(settingsDir, com.wangzan101.mika.settings.KeystoreKeyCipher("mika-remote-relay")),
            history, callPort, remoteCompanion)
    }
    val childRuns by lazy { FileChildRunStore(java.io.File(filesDir, "children-v3.json")) }

    /** Settings for external MCP servers (separate from the inbound settings of "Connect computer"). */
    val mcpServers by lazy {
        com.wangzan101.mika.settings.McpServerStore(
            java.io.File(filesDir, "settings"),
            com.wangzan101.mika.settings.KeystoreKeyCipher("mika-mcp-servers"),
            stdio = com.wangzan101.mika.core.cap.mcp.McpStdioLauncher { workspace, argv, environment ->
                val process = AndroidSandbox(this, SandboxState.get(this)).openProcess(workspace, argv, null, environment)
                object : com.wangzan101.mika.core.cap.mcp.McpStdioProcess {
                    override val stdin get() = process.stdin
                    override val stdout get() = process.stdout
                    override val stderr get() = process.stderr
                    override fun close() = process.close()
                }
            },
            catalog = com.wangzan101.mika.settings.McpCatalogAssets.load(this),
            packageProvisioner = com.wangzan101.mika.mcp.McpPackageManager(AndroidSandbox(this, SandboxState.get(this))),
        )
    }
    /** Installed plugins: zip installation, enable/disable and read-only skills; at the start of a task the skill catalog gets a fixed snapshot. */
    val plugins by lazy {
        com.wangzan101.mika.plugin.PluginRegistry(filesDir, scope,
            log = { msg, e -> MikaLog.w("MikaPlugin", msg, e) })
    }

    /** Personas: named custom prompt layers, stored in the settings directory; not encrypted and containing no keys. */
    val personas by lazy { com.wangzan101.mika.settings.PersonaStore(java.io.File(filesDir, "settings")) }
    override val tabBudget get() = resources.tabBudget

    /** The page left running in the background after a task ends; when it is closed, the reason is recorded on the turn of the source conversation (the conversation page shows "background web page closed" under that turn). */
    override val pageKeeper: com.wangzan101.mika.cap.web.PageKeeper by lazy {
        com.wangzan101.mika.cap.web.PageKeeper(this, tabBudget).also { k ->
            k.onClosed = { p, reason ->
                p.runId?.let { runId ->
                    scope.launch(Dispatchers.IO) {
                        runCatching { conversations.updateTurn(p.conversationId, runId) { it.copy(keptPageClosed = reason.wire) } }
                            .onFailure { MikaLog.w("MikaApp", "could not note the kept page closing", it) }
                    }
                }
            }
        }
    }

    /** Memory, personal skills, switches and result card hints. */
    override val memory: MemoryRuntime by lazy { MemoryRuntime(this) }

    /** Local token usage ledger: every call of every model built through the model configuration is recorded here. */
    val usage: UsageLedger by lazy { UsageLedger(java.io.File(filesDir, "usage-v1.json")) }

    /** Model configuration and keys; every model built is wrapped with metering that records into [usage]. */
    override val providers: ProviderStore by lazy {
        ProviderStore.create(this, usage, "Claire/${BuildConfig.VERSION_NAME}", usage::providerTokensToday,
            proactiveUsage = usage::proactiveTokensToday, proactiveLimit = { FeatureFlags.get(this).proactiveDailyTokenBudget() },
            proactiveCalls = usage::proactiveCallsToday,
            externalConfigReferences = {
                conversations.referencedModelConfigIds() +
                    com.wangzan101.mika.voice.model.VoiceModelEnvironment.referencedThinkConfigIds(this)
            },
        ).also { store ->
            voiceSettings.reconcileTtsChoice(store)
            scope.launch(Dispatchers.Main.immediate) {
                store.providers.collect { voiceSettings.reconcileTtsChoice(store) }
            }
        }
    }

    /** Speech-to-text choice: one per process, so a change on the settings page is immediately visible to the input field (two instances cannot see each other's set). */
    val speech: com.wangzan101.mika.voice.SpeechSettings by lazy { com.wangzan101.mika.voice.SpeechSettings.get(this) }

    /** Entry point for voice input, shared by the input field and the floating capsule. */
    val voice: com.wangzan101.mika.voice.VoiceInput by lazy { com.wangzan101.mika.voice.VoiceInput(this, speech, providers) }

    /** Sign in with ChatGPT: runs in the App's scope, keeping the process alive with a foreground service during that time (see [com.wangzan101.mika.settings.ChatGptSignIns]). */
    val chatGptSignIn by lazy {
        com.wangzan101.mika.settings.ChatGptSignIns(scope,
            keepAlive = { com.wangzan101.mika.settings.ChatGptSignInService.start(this) },
            log = { msg, e -> MikaLog.w("MikaChatGpt", msg, e) })
    }

    /** Learned routes. */
    override val routes: FileRouteStore by lazy { FileRouteStore.create(this) }

    /** Recovery of system changes left behind by an abnormal exit; running tasks are registered here. */
    override val taskRecovery: TaskRecovery by lazy { TaskRecovery(this, phone.sharedShell) }

    /** Run ledger and delivery ledger: one per process, shared by the task service and startup recovery (the same file must not have two instances). */
    val runStore: RunStore by lazy { FileRunStateStore(java.io.File(filesDir, "runs-v3.json")) }
    val outbox: Outbox by lazy { Outbox(FileOutboxStore(java.io.File(filesDir, "outbox-v3.json"))) }

    /** Persistent queue for the next task in the same conversation: both user-commanded queuing and steering fallback live here, shared by the task service and the UI. */
    val followUpQueue: com.wangzan101.mika.task.FollowUpQueue by lazy {
        com.wangzan101.mika.task.FollowUpQueue(
            com.wangzan101.mika.task.FileFollowUpQueueStore(java.io.File(filesDir, "followups-v1.json")),
        )
    }

    /** Cleanup of unfinished runs (mark interrupted, redeliver, notify): done only once per process, called from both App startup and task service startup. */
    val runRecovery: RunRecovery by lazy {
        val app = this
        fun localChannel(scheduled: Boolean) = LocalChannel { _, delivery ->
            TaskService.ensureChannels(app)
            TaskService.notifyDelivery(app, delivery, TaskService.nextResultId(), scheduled)
        }
        val local = localChannel(scheduled = false)
        val labels = com.wangzan101.mika.ui.ToolLabels(com.wangzan101.mika.core.assembly.knownTools())
        RunRecovery(runStore, outbox, { id -> if (id == LocalChannel.ID) local else channels.channelFor(id) }, object : TriggerOutcomes {
            override fun interrupted(key: String, reason: String) = TriggerRuntime.interrupted(app, key, reason)
            override fun delivered(key: String) = TriggerRuntime.delivered(app, key)
            override fun actionFailed(key: String, reason: String) = TriggerRuntime.actionFailed(app, key, reason)
        }, conversations, scope, records = com.wangzan101.mika.record.RunStore(app).reader(), label = labels::label,
            appLabel = { com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, it) },
            languageTag = { com.wangzan101.mika.i18n.AppLanguage.resolved(app).tag },
            scheduledLocalChannel = localChannel(scheduled = true))
    }

    /** Site registry (websites logged into, etc.): shared by the settings page and the tab pools. */
    override val webSites: SiteRegistry by lazy { SiteRegistry(java.io.File(filesDir, "web")) }

    /** Tree lock for `files/sandbox/`: installation, reset, commands, downloads and attachments all write under its permit. */
    override val sandboxTree = SandboxTree()

    /** Model source the task gets from the App, evaluation hooks, and the screen-frame switch. */
    override val tasks = TaskEnvironment()

    /** Sandbox state: updated by the install service, and the settings page and the Agent see the same copy. */
    override val sandboxState: SandboxState by lazy { SandboxState(this) }

    /** Conversation records: one per process, shared by the task service, the chat UI and the result card's buttons. */
    val conversations: ConversationStore by lazy { ConversationStore(this) }

    /**
     * Unanswered questions from a call: the question is written into its conversation, the owner answers in the
     * conversation or from the notification, and the first answer wins.
     * Writing to the conversation goes on a dedicated IO line so questions and answers land in order.
     */
    val ownerQuestions: com.wangzan101.mika.calls.OwnerQuestions by lazy {
        val io = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
        com.wangzan101.mika.calls.OwnerQuestions(
            write = { id, turn -> scope.launch(io) { runCatching { conversations.append(id, turn) } } },
            askedLine = { question, notified ->
                tr(R.string.calls_owner_ask_line, question) + if (notified) "" else "\n" + tr(R.string.calls_owner_ask_notify_off)
            },
            answeredLine = { tr(R.string.calls_owner_ask_answered) },
            withdrawnLine = { tr(R.string.calls_owner_ask_withdrawn) },
        )
    }

    /** Project definitions: one per process. */
    val projects: ProjectStore by lazy { ProjectStore(this) }

    /** 项目级环境变量(加密):项目工作区里跑的命令都带上。 */
    val projectEnv: ProjectEnvStore by lazy {
        ProjectEnvStore(
            java.io.File(filesDir, ProjectEnvStore.DIRECTORY),
            com.wangzan101.mika.settings.KeystoreKeyCipher(ProjectEnvStore.KEY_ALIAS),
        )
    }

    /** 沙箱工作区 [wire] 自带的环境变量:项目工作区给项目的,对话自己的工作区没有。 */
    fun workspaceEnv(wire: String): Map<String, String> =
        (WorkspaceKey.parse(wire) as? WorkspaceKey.Project)?.let { projectEnv.get(it.id) }.orEmpty()

    /** 对话编号到工作区的解析器(不依赖 [chat] 避免循环 lazy)。 */
    val workspaceResolver: WorkspaceResolver by lazy { WorkspaceResolver(conversations, projects) }

    /** Drafts from system share that have not been sent yet, and their private attachment copies. */
    val sharedDrafts: SharedDraftStore by lazy { SharedDraftStore(java.io.File(filesDir, "shared-drafts")) }

    /** Terminals opened by the user (per workspace): entered only from the UI, never handed to any task, and no run record is written. */
    val terminals: com.wangzan101.mika.terminal.TerminalHub by lazy {
        com.wangzan101.mika.terminal.TerminalHub(this, conversations, projects)
    }

    /** Deletes a project: stops the current tasks of its conversations, deletes the project's conversations and the project definition, and clears the shared workspace `p-<id>`. */
    val projectDeleter: ProjectDeleter by lazy {
        val app = this
        ProjectDeleter(
            projects, conversations, taskState.activeConversations,
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteProjectWorkspace = { pid -> SandboxDirs(app).deleteWorkspace(WorkspaceKey.Project(pid)) },
            forgetRemoteTasks = { id ->
                if (com.wangzan101.mika.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            onDeleted = { pid, ids ->
                val imports = com.wangzan101.mika.task.DeviceImportStore.get(app)
                imports.removeWorkspace(WorkspaceKey.Project(pid).wire)
                ids.forEach(imports::removeConversation)
                projectEnv.delete(pid)
            },
        )
    }

    private val deskRegistry = lazy { DeskRegistry(this) }

    /** One resident front desk per conversation: chat page, voice call and other entry points get the same front desk, its tool executor and background from here. */
    val desks: DeskRegistry by deskRegistry

    /**
     * Asked by the task service: when run runKey ends with end, is a front desk following this run and about to speak
     * the ending (see [DeskRegistry.reportsEnding]); if so the task no longer posts its own "task complete". Does not
     * create a front desk just to answer when none has been created yet.
     */
    val deskReportsEnding: (runKey: String, end: TaskState) -> Boolean =
        { runKey, end -> deskRegistry.isInitialized() && desks.reportsEnding(runKey, end) }

    /** Delete a conversation (long-press in the sidebar): stop its current task and delete the workspace (conversations in the same project keep the shared workspace), keeping scheduled jobs. */
    val conversationDeleter: ConversationDeleter by lazy {
        val app = this
        ConversationDeleter(
            conversations, taskState.activeConversations,
            forgetRemoteTasks = { id ->
                if (com.wangzan101.mika.core.remote.RemoteTaskService.isConversation(id)) remoteTasks.forget(id)
            },
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteWorkspace = { id ->
                // The workspace holds attachments, screens sent by the user and files written by tasks; commands in the sandbox can reach it,
                // so delete with mutual exclusion against commands, imports and resets
                SandboxDirs(app).deleteWorkspace(WorkspaceKey.Conversation(id))
            },
            isSharedWorkspace = { id -> workspaceResolver.isShared(id) },
            onDeleted = { id -> com.wangzan101.mika.task.DeviceImportStore.get(app).removeConversation(id) },
        )
    }

    /** Screens sent by the user (stored in each conversation's workspace). */
    val userScreens: com.wangzan101.mika.chat.UserScreenFiles by lazy { com.wangzan101.mika.chat.UserScreenFiles(this) }

    /** Global ask / autonomous: one per process, shared by the settings page and all tasks. */
    val approvals: ApprovalStore by lazy { ApprovalStore(java.io.File(filesDir, "approvals.json")) }

    val appAccess: com.wangzan101.mika.settings.AppAccessStore by lazy {
        com.wangzan101.mika.settings.AppAccessStore(java.io.File(filesDir, "app-access.json"))
    }

    // 要写在 [proactive] 前面:委托在构造时按声明顺序取
    private val proactiveLazy = lazy {
        com.wangzan101.mika.proactive.ProactiveRuntime.create(this,
            { com.wangzan101.mika.proactive.AppGate.of(appAccess.current()) },
            appAccess.state.map { com.wangzan101.mika.proactive.AppGate.of(it) }.distinctUntilChanged(),
            com.wangzan101.mika.proactive.TriageHooks(
            target = { providers.proactiveTarget() }, model = { call -> providers.proactiveTargeted(call) },
            tokensToday = { usage.proactiveTokensToday() }, callsToday = { usage.proactiveCallsToday() },
            usageVersion = { usage.version }, busy = taskState.busy,
        ),
            // 小应用的通知数据来源开着时监听要一直连着(主动能力关着、锁屏时也是)
            keepBound = { com.wangzan101.mika.miniapp.NoticeFeedListener.keepBound(this) },
        ) { phone.shellManager.commandRunner }
    }

    /** 主动能力:通知白名单、监听与本机收件箱。 */
    val proactive by proactiveLazy

    /** [proactive] 建过没有。通知监听在主动能力关着、又还没建过时不为通知数据来源把它建起来。 */
    val proactiveCreated: Boolean get() = proactiveLazy.isInitialized()

    /** 首页推荐任务。文件还不存在时,由界面用当前语言的内置示例初始化一次。 */
    val recommendedTasks: com.wangzan101.mika.settings.RecommendedTaskStore by lazy {
        com.wangzan101.mika.settings.RecommendedTaskStore(java.io.File(filesDir, com.wangzan101.mika.settings.RecommendedTaskStore.FILE))
    }

    val savedChecklists by lazy {
        com.wangzan101.mika.chat.SavedChecklistStore(
            java.io.File(filesDir, com.wangzan101.mika.chat.SavedChecklistStore.FILE),
            com.wangzan101.mika.settings.KeystoreKeyCipher("mika-saved-checklists"),
        )
    }

    /** The global ask / autonomous setting and each task's own copy; the "autonomous mode" in developer options is changed through this. */
    val approvalControl: ApprovalControl by lazy { ApprovalControl(approvals) }

    /** 各 Run 的队列与展示状态跟 App 进程走，Service 重建时继续使用同一份。 */
    val taskState: TaskCenterState by lazy {
        TaskCenterState(getSystemService(android.app.ActivityManager::class.java).isLowRamDevice)
    }

    /** The long-lived personal main conversation and its independent tasks, held by the process. */
    val personal by lazy { com.wangzan101.mika.personal.PersonalRuntime(this) }

    /** Whether Claire's own UI is visible right now. */
    val foreground = AppForeground()

    /** In-process UI requests for its own operations (opening one of Claire's pages/files); sent by the task service, handled by MainActivity. */
    val selfUi = com.wangzan101.mika.self.SelfUi()

    /** Update mirrors: the user can add, delete, edit and reorder them; both the update check and the download follow them, with the official GitHub always as a fallback. */
    val updateMirrors: com.wangzan101.mika.about.UpdateMirrorStore by lazy {
        com.wangzan101.mika.about.UpdateMirrorStore(java.io.File(filesDir, com.wangzan101.mika.about.UpdateMirrorStore.FILE))
    }

    /** Update check: the new version found follows the process, so the sidebar, settings home and about page red dots all see the same copy. */
    val updates: com.wangzan101.mika.about.UpdateChecker by lazy {
        com.wangzan101.mika.about.UpdateChecker(java.io.File(filesDir, "update-v1.json"), BuildConfig.VERSION_NAME,
            mirrorSettings = updateMirrors::snapshot,
            deviceAbis = android.os.Build.SUPPORTED_ABIS.toList())
    }

    internal val apkUpdater by lazy {
        com.wangzan101.mika.about.ApkUpdater(this, mirrorSettings = updateMirrors::snapshot)
    }
    internal val automaticUpdates by lazy { com.wangzan101.mika.about.AutomaticUpdates(this, apkUpdater) }

    /** The floating capsule above other apps. */
    val capsule: CapsuleController by lazy { CapsuleController(this, taskState, foreground, resources.takeoverQueue) }

    /** Claire's own read-aloud player: one per process, shared by "read aloud" in chat and the test on the settings page. */
    val voicePlayer by lazy { com.wangzan101.mika.voice.VoicePlayer(this) }
    override val voiceSettings by lazy {
        com.wangzan101.mika.settings.VoiceSettings(getSharedPreferences(FeatureFlags.PREFS, MODE_PRIVATE))
    }

    /** Plays a piece of audio in the workspace (a generation result); does nothing if it cannot be read. */
    private suspend fun playWorkspaceAudio(conversationId: String, path: String) {
        val prefix = com.wangzan101.mika.core.workspace.SandboxPaths.WORKSPACE + "/"
        if (!path.startsWith(prefix)) return
        val rel = path.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return
        val dirs = com.wangzan101.mika.cap.sandbox.SandboxDirs(this)
        val key = workspaceResolver.resolve(conversationId)
        val bytes = dirs.tree.shared {
            dirs.gate.openRead(dirs.workspace(key), rel).use { g ->
                if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
            }
        } ?: return
        val mime = android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith("audio/") } ?: "audio/wav"
        voicePlayer.play(bytes, mime)
    }

    /** Synthesizes a sentence and plays it on the device; skipped when turned off or unconfigured, and failures are left to the chat page to display. */
    internal suspend fun speak(
        text: String,
        synthesize: suspend (String) -> Unit = { words ->
            val voiceModels = com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(this)
            if (voiceModels.tts.migrated) {
                com.wangzan101.mika.media.readAloudMigrated(
                    words,
                    voiceSettings,
                    this,
                    voiceModels.tts,
                    play = { model, requests, streaming -> voicePlayer.playRequests(model, requests, streaming) },
                )
            } else {
                com.wangzan101.mika.media.readAloud(
                    words,
                    voiceSettings,
                    model = { choice, caps -> ProviderStore.get(this).ttsModel(choice, caps) },
                    play = { model, requests, streaming -> voicePlayer.playRequests(model, requests, streaming) },
                )
            }
        },
    ) = synthesize(text)

    /**
     * Opens a workspace video in the system player: it is copied into a cache relay area through the gate before being handed over, so the workspace itself is never exposed.
     * The relay area keeps only the latest copy (the previous one is deleted when another is played); the rest is cleared at startup.
     */
    private suspend fun playWorkspaceVideo(conversationId: String, path: String) {
        val dirs = com.wangzan101.mika.cap.sandbox.SandboxDirs(this)
        val root = java.io.File(cacheDir, VIDEO_PLAY_DIR)
        val staging = com.wangzan101.mika.cap.web.UploadStaging(
            root,
            dirs.gate,
            maxFileBytes = com.wangzan101.mika.media.AndroidVideoPort.MAX_BYTES,
            maxTotalBytes = com.wangzan101.mika.media.AndroidVideoPort.MAX_BYTES,
        )
        val staged = dirs.tree.shared {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                root.listFiles()?.forEach { it.deleteRecursively() }
                staging.stage(dirs.workspace(workspaceResolver.resolve(conversationId)), listOf(path))
            }
        }
        val file = (staged as? com.wangzan101.mika.cap.web.UploadStaging.Result.Ok)?.staged?.files?.firstOrNull() ?: return
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.videoplay", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }

    /** Takes the first frame of a workspace video as the chat card cover (decoded directly on the gate handle without copying the video); null when it cannot be read. */
    private suspend fun videoPoster(conversationId: String, path: String): android.graphics.Bitmap? =
        com.wangzan101.mika.media.AndroidVideoPort(this, conversationId).poster(path, maxSide = 320)

    /** Manual demonstration. Built in onCreate; accessibility events before that are not collected. */
    lateinit var teach: TeachRuntime
        private set
    val teachReady: Boolean get() = ::teach.isInitialized

    /** The conversation page's state follows the process: after closing and reopening the UI, the steps of a running task are still there. */
    val chat: ChatViewModel by lazy {
        val app = this
        ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            taskState.state,
            taskState.takeoverStage,
            object : TaskActions {
                override fun start(goal: String, conversationId: String) = TaskService.start(app, goal, conversationId)
                override fun steer(conversationId: String, messageId: String, text: String) = TaskService.start(app, text, conversationId, messageId)
                override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean) =
                    TaskService.enqueueFollowUp(app, conversationId, messageId, text, startIfIdle = startIfIdle)
                override fun cancelFollowUp(conversationId: String, messageId: String): Boolean =
                    app.followUpQueue.cancel(messageId) != null
                override fun drainFollowUps(conversationId: String) = TaskService.drainFollowUps(app, conversationId)
                override fun withdrawSteer(conversationId: String, messageId: String) = taskState.run(conversationId)?.withdrawSteer(messageId) ?: false
                override fun cancel() = TaskService.cancel(app)
                override fun resume() = TaskService.resume(app)
                override fun takeOver() = TaskService.takeOver(app)
                override fun handBack() = TaskService.handBack(app)
                override fun finishedMyself() = TaskService.finishedMyself(app)
                override fun skip() = TaskService.skip(app)
                override fun answer(text: String) = TaskService.answer(app, text)
                override fun approve(key: Int) = TaskService.approve(app, key)
                override fun decline(key: Int) = TaskService.decline(app, key)
                override fun show(conversationId: String) = taskState.show(conversationId)

                // Switch to that conversation's task id at the moment of the press: afterwards, if the conversation is
                // switched or that task is replaced, the action still does not land on another task
                private fun key(conversationId: String) = taskState.run(conversationId)?.key
                override fun cancelIn(conversationId: String) { key(conversationId)?.let { TaskService.cancel(app, it) } }
                override fun resumeIn(conversationId: String) { key(conversationId)?.let { TaskService.resume(app, it) } }
                override fun takeOverIn(conversationId: String) { key(conversationId)?.let { TaskService.takeOver(app, runKey = it) } }
                override fun handBackIn(conversationId: String) { key(conversationId)?.let { TaskService.handBack(app, runKey = it) } }
                override fun finishedMyselfIn(conversationId: String) { key(conversationId)?.let { TaskService.finishedMyself(app, runKey = it) } }
                override fun skipIn(conversationId: String) { key(conversationId)?.let { TaskService.skip(app, runKey = it) } }
                override fun answerIn(conversationId: String, text: String) { key(conversationId)?.let { TaskService.answer(app, text, it) } }
                override fun approveIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.approve(app, key, it) } }
                override fun declineIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.decline(app, key, it) } }
                override fun togglePipSoundIn(conversationId: String) { taskState.run(conversationId)?.togglePipSound() }
            },
            conversations,
            mainModels = com.wangzan101.mika.chat.ui.ProviderMainModelCatalog(providers),
            // While a call waits for the owner to reply, the next line in this conversation is the reply
            ownerAnswer = { id, text -> ownerQuestions.answerIn(id, text) },
            followUps = followUpQueue.changes,
            appLabel = { ConfirmationNotifier.appLabel(app, it) },
            // An app was opened on the virtual screen, or the built-in browser is in use: only then does picture-in-picture
            // have anything to show (an empty screen that was merely created does not count)
            screenOpen = tasks.previewOpen
                .stateIn(scope, SharingStarted.Eagerly, tasks.agentAppShown.value || tasks.webScreenOpen.value),
            endedRunId = taskState.endedRunId,
            // Take the task belonging to that conversation, not the one the service exposes (during parallel runs that is
            // another task, the one being displayed)
            liveRunId = { taskState.run(it)?.runId?.value },
            endedRunIds = taskState.endedRunIds,
            shownTask = taskState.shownTask,
            activeConversations = taskState.activeConversations,
            // 给人看的那句(见 TaskRun.shownGoal):数据来源的 Run 显示它的名字,条件检查显示条件原文,别的显示 goal
            runGoal = { taskState.run(it)?.shownGoal },
            runState = { taskState.run(it)?.state },
            runStage = { taskState.run(it)?.takeoverStage },
            runNotes = memory.notes,
            learning = AppLearningActions(app, memory),
            memoryItems = memory.items(),
            // Attachments go into the conversation's workspace and do not need the runtime environment ready: offer the
            // attachment button whenever the device supports it
            sandboxReady = SandboxState.get(app).status.map { it !is SandboxStatus.Unsupported }
                .stateIn(scope, SharingStarted.Eagerly, SandboxState.get(app).status.value !is SandboxStatus.Unsupported),
            sharedFiles = taskState.sharedFiles,
            generatedAudios = taskState.audios,
            generatedVideos = taskState.videos,
            generatedMiniApps = taskState.miniapps,
            playAudio = { id, path -> playWorkspaceAudio(id, path) },
            generatedPhotos = taskState.photos,
            playVideo = { id, path -> playWorkspaceVideo(id, path) },
            videoPosterLoader = { id, path -> videoPoster(id, path) },
            activities = taskState.activities,
            steers = taskState.steers,
            summarizing = taskState.summarizing,
            importAttachments = { id, uris ->
                val sandbox = AndroidSandbox(app, SandboxState.get(app))
                val dirs = SandboxDirs(app)
                val key = workspaceResolver.resolve(id)
                val flags = FeatureFlags.get(app)
                Attachments.importInto(app, uris.map(Uri::parse), dirs.workspace(key), dirs.gate, dirs.tree,
                    freeBytes = sandbox::freeBytes, workspaceBytes = { sandbox.workspaceBytes(key) },
                    limits = AttachmentLimits(flags.attachmentMaxBytes(), flags.workspaceMaxBytes()))
            },
            describeAttachments = { uris -> AttachFiles.describe(app, uris) },
            deletionImpact = conversationDeleter::impact,
            removeConversation = { id -> followUpQueue.dropConversation(id); conversationDeleter.delete(id) },
            keptPage = pageKeeper.page,
            closeKept = { pageKeeper.close(com.wangzan101.mika.core.cap.web.KeptPageClose.User) },
            branchWorkspace = AndroidBranchWorkspace(app),
            // Append the "branch" suffix in the current UI language after the title; if the source title is too long,
            // shorten it first and keep the suffix
            branchTitle = { base -> ChatCopy.branchTitle(base, tr(R.string.chat_branch_title_suffix)) },
            sharedDrafts = sharedDrafts,
            sharedDraftUri = { attachment ->
                sharedDrafts.attachmentFile(attachment.fileName)?.let { file ->
                    androidx.core.content.FileProvider.getUriForFile(
                        app, com.wangzan101.mika.chat.AttachFilesProvider.authority(app.packageName), file, attachment.name,
                    ).toString()
                }.orEmpty()
            },
            paused = com.wangzan101.mika.settings.MikaPause.get(app)::paused,
            onPausedBlocked = {
                android.widget.Toast.makeText(app, tr(R.string.pause_blocked_task), android.widget.Toast.LENGTH_LONG).show()
            },
            teaching = { teach.blocksTasks() },
            onTeachingBlocked = {
                android.widget.Toast.makeText(app, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
            },
            voiceReady = voiceSettings.state.map { it.enabled && it.choice != null }
                .stateIn(scope, SharingStarted.Eagerly, voiceSettings.state.value.enabled && voiceSettings.state.value.choice != null),
            autoRead = voiceSettings.state.map { it.enabled && it.autoRead }
                .stateIn(scope, SharingStarted.Eagerly, voiceSettings.state.value.let { it.enabled && it.autoRead }),
            voicePlayback = voicePlayer.state,
            speakText = { text -> speak(text) },
            stopVoice = { voicePlayer.stop() },
            voiceFailed = voicePlayer::fail,
            projectStore = projects,
            projectDeletionImpact = projectDeleter::impact,
            removeProject = { pid ->
                projectDeleter.memberConversationIds(pid).forEach(followUpQueue::dropConversation)
                projectDeleter.delete(pid)
            },
            workspaceResolver = workspaceResolver,
            // Chat goes through the front desk: shares this conversation's front desk and ledger with calls; null when no thinking model is configured, and sending will guide the user to settings
            desk = com.wangzan101.mika.chat.ui.DeskChatDeps(
                desk = { id -> desks.desk(id) },
                executor = { id, words -> desks.executor(id, words) },
                brain = { id, mainOverride ->
                    com.wangzan101.mika.frontdesk.deskModel(app,
                        com.wangzan101.mika.core.model.ModelSession.of(id), mainOverride,
                        conversations.runReasoningEffort(id))?.let { model ->
                        com.wangzan101.mika.core.frontdesk.LlmBrain(
                            model,
                            com.wangzan101.mika.core.frontdesk.DeskPrompt.user(
                                spoken = false, persona = com.wangzan101.mika.frontdesk.deskPersona(app),
                                toolIndex = com.wangzan101.mika.core.assembly.DeskToolIndex.text,
                            ),
                            com.wangzan101.mika.core.frontdesk.DeskTools.specs(com.wangzan101.mika.core.frontdesk.DeskToolSet.User)
                                .map(com.wangzan101.mika.core.frontdesk.LlmBrain::toolSpec),
                            background = desks.background(id),
                            log = { MikaLog.w("MikaDesk", it) },
                        )
                    }
                },
                // New conversations taken by the front desk do not get a title from the task side, so generate one here from the first sentence; light model first, main model as fallback, usage recorded on this conversation
                title = { id, first ->
                    kotlinx.coroutines.withContext(conversations.meter(id)) {
                        com.wangzan101.mika.chat.ConversationTitler.ensure(conversations, id, first, {
                            val session = com.wangzan101.mika.core.model.ModelSession.of(id)
                            val models = tasks.modelSnapshot(session = session, context = this@MikaApp,
                                mainOverride = conversations.settings(id).main)
                            listOfNotNull(models.light, models.main)
                        }, language = AppLanguage.resolved(this@MikaApp).tag)
                    }
                },
            ),
        )
    }

    /**
     * Releases on-device recognition models (hundreds of MB) when system memory is tight, loading them again on next use. The UI just going to the background (UI_HIDDEN) does not count:
     * voice input in the floating capsule may still be using them.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            OnDeviceEngines.shared.release()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // 最先装上:之后的启动工作出错也有记录;顺带补记系统记下的上次退出(ANR、native 崩溃、低内存),数一下是不是连着崩
        MikaLog.init(filesDir)
        com.wangzan101.mika.diag.CrashGuard.install(this)
        // 环形日志定期落盘(没有新的就不写)
        scope.launch(Dispatchers.IO) {
            while (true) {
                kotlinx.coroutines.delay(LOG_FLUSH_MS)
                MikaLog.flush()
            }
        }
        // One-time legacy voice migration before any migrated consumer is initialized; a failure retains legacy behavior.
        runCatching { migrateLegacyVoice() }
        // Temporary files left behind when the process exited during copying or binding shared drafts last time; at most one valid draft is kept in the directory.
        runCatching { sharedDrafts.cleanup() }
        scope.launch(Dispatchers.IO) {
            runCatching { updateMirrors.ensureLoaded() }
            runCatching { com.wangzan101.mika.task.AndroidDeviceFiles.cleanupStaging(SandboxDirs(this@MikaApp)) }
                .onFailure { MikaLog.w("MikaImport", "Could not clean device import staging", it) }
            // 离线语音包:上次没下完的 staging、旧版本、清单里已没有的包
            runCatching {
                // Same store and manifest as the voice catalog (see VoiceModelEnvironment)
                val voice = com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(this@MikaApp)
                val packs = voice.voicePacks
                if (packs != null) {
                    val catalog = voice.voicePackCatalog!!()
                    packs.cleanup(catalog)
                    // Killed last time between commit and writing the voice catalog: files are installed but no model is listed, so add it
                    com.wangzan101.mika.voice.ondevice.VoicePackInstaller.restoreInstalled(catalog, packs, voice.catalog) { entry ->
                        voice.voicePackBackends?.find(entry.backend)
                            ?.let { it.supports(entry.family) && it.abiSupported() } == true
                    }
                }
            }.onFailure { MikaLog.w("MikaVoice", "Could not clean voice packs", it) }
        }
        // Outside-the-UI text (notifications, services, floating capsule) follows the app language.
        AppLanguage.applyDefaultLocale(this)
        // Prompts sent to the model are always English, whatever the UI language.
        UiText.source = ResourceTexts { AppLanguage.resources(this) }
        // core 的任务失败、停止原因按失败码取当前语言的文案
        com.wangzan101.mika.core.agent.FailureTexts.localized = { com.wangzan101.mika.task.failureText(it) }
        com.wangzan101.mika.i18n.ClockFormat.uses24Hour = { android.text.format.DateFormat.is24HourFormat(this) }
        teach = TeachRuntime(this, taskState)
        teach.recover()
        registerActivityLifecycleCallbacks(foreground)
        val flags = FeatureFlags.get(this)
        // The user tapped "Quit completely": the process may be pulled back up by the accessibility service. The capsule
        // is still wired up (the switch counts as off after quitting, see CapsuleController),
        // but runtime environment preparation and cleanup of unfinished runs are skipped for now, so no notification
        // pops up right after quitting; they are made up next time the user opens Claire (see [resumeAfterQuit]).
        val quit = flags.quitRequested()
        // Settings › Network proxy: Claire's own connections follow it from the very first request; the SOCKS proxy's
        // username and password are supplied through the process-wide authenticator
        com.wangzan101.mika.settings.NetProxyStore.get(this)
        com.wangzan101.mika.core.net.NetProxy.shared.installSocksAuth()
        // Built-in browser: set it on the WebView only when a proxy is configured (reading settings requires decryption,
        // so do it in the background; WebView is not loaded just for this when no proxy is set)
        scope.launch(Dispatchers.IO) { runCatching { com.wangzan101.mika.cap.web.WebProxy.apply(this@MikaApp) } }
        capsule.start()
        // The real implementation of the built-in assistant, and start watching the assistant (once the Claire process
        // is up, a still-alive assistant hands over the Binder by itself)
        phone.shellManager.start()
        // Fill in the capabilities that are on by default as soon as the connection is available
        phone.recovery.start()
        // Tell the built-in assistant whether to bring Claire back after it is killed (needed only when the capsule is
        // always shown or a task is running; never during a quit)
        com.wangzan101.mika.cap.phone.setup.RestoreWishSync(
            phone.hub, flags.capsuleModeChanges(), taskState.busy, phone.recoverySettings.consent,
            phone.recovery.accessibility,
            // Fully quit or paused Claire: never let the assistant bring Claire back up
            kotlinx.coroutines.flow.combine(flags.quitChanges(), com.wangzan101.mika.settings.MikaPause.get(this).state) { q, p -> q || p },
        ).start()
        // Changes left behind by the previous abnormal exit (App muted) are restored here
        scope.launch { taskRecovery.recover() }
        // 上次进程被杀时没结束的运行:现在就标为中断并告知,不等任务服务起来
        if (!quit) runRecovery.recover().let { if (it.isNotEmpty()) MikaLog.w("MikaTask", "${it.size} runs interrupted by process restart") }
        // 用户已绑定并打开微信渠道时恢复监听；完全退出期间由各运行入口统一拒绝补起
        // 短时间里连着崩:先不自动拉起渠道和主动能力(它们常是被拉起后又崩的那一环);用户亲手打开 Mika 时再补上(见 [resumeSkippedAutoStart])
        if (com.wangzan101.mika.diag.CrashGuard.crashLoop) skippedAutoStart = true
        else {
            channels.ensureRunning()
            if (flags.proactive()) proactive.start(paused = quit)
        }
        // 小应用的通知数据来源开着时启用监听、请系统绑上(不看主动能力);退出期间不绑,重新打开时再对一遍
        if (!quit) scope.launch(Dispatchers.IO) { com.wangzan101.mika.miniapp.NoticeFeedListener.sync(this@MikaApp) }
        // 先对一下设备时区;退出期间不排闹钟,重新打开时再补排
        if (!quit) scope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@MikaApp); TriggerRuntime.rearm(this@MikaApp) } }
        // Auto archive: move conversations with no new messages for too long into the archive (runs only when enabled in settings); during a quit, catch up next time Claire is opened
        if (!quit) autoArchiveNow()
        // 给电脑跑的「经 USB 连接」脚本;顺带清掉上次开机留下的 USB 连接信息
        scope.launch(Dispatchers.IO) { runCatching { mcp.writeUsbScript() }.onFailure { MikaLog.w("MikaMcp", "cannot write USB script", it) } }
        // 上次导出写到一半被杀留下的空壳条目
        scope.launch { runCatching { ShareExporter(this@MikaApp).cleanPending() } }
        // Empty shell entries left by the previous music library save that was killed halfway
        scope.launch { runCatching { com.wangzan101.mika.cap.audio.AudioExporter(this@MikaApp).cleanPending() } }
        scope.launch { runCatching { com.wangzan101.mika.media.AudioShareExporter(this@MikaApp).cleanPending() } }
        // Empty shell entries left by the previous album save that was killed halfway
        scope.launch { runCatching { com.wangzan101.mika.cap.image.ImageExporter(this@MikaApp).cleanPending() } }
        // Empty entries left when a shared image or video copy was killed midway last time
        scope.launch { runCatching { com.wangzan101.mika.media.ShareFileExporter(this@MikaApp).cleanPending() } }
        // Empty entries left when a video-library save was killed midway last time
        scope.launch { runCatching { com.wangzan101.mika.media.VideoExporter(this@MikaApp).cleanPending() } }
        // Web upload copies left by a previous process
        scope.launch { runCatching { WebFiles.clearStale(this@MikaApp, SandboxDirs(this@MikaApp).gate) } }
        // Video playback copies left by a previous process
        scope.launch(Dispatchers.IO) { runCatching { java.io.File(cacheDir, VIDEO_PLAY_DIR).deleteRecursively() } }
        // Generated videos left half-downloaded by a previous process
        scope.launch(Dispatchers.IO) { runCatching { java.io.File(cacheDir, com.wangzan101.mika.media.AndroidVideoGenerationPort.CACHE_DIR).deleteRecursively() } }
        // 上次通话中进程被杀留下的录音临时文件(两路原始音频未加密)
        scope.launch(Dispatchers.IO) { runCatching { com.wangzan101.mika.calls.CallRecordings.cleanupTemp(java.io.File(filesDir, "call-recordings")) } }
        // 更新已经装上后,关于页下好的安装包
        scope.launch(Dispatchers.IO) { runCatching { apkUpdater.dropInstalled() } }
        // If the runtime environment is not ready (first launch, after a Claire upgrade), prepare it in the background: no network access, invisible to the user
        if (!quit) RuntimePreparer.ensure(this)
        // 导入的技能的文件跟打包的脚本一起同步进沙箱
        SkillsSync.imported = { memory.skills().importedFiles() }
        // 沙箱就绪(启动时已就绪,或刚装好)就把技能目录核对一次:App 更新带来的脚本马上能用
        scope.launch {
            SandboxState.get(this@MikaApp).status.first { it is SandboxStatus.Ready }
            val state = SandboxState.get(this@MikaApp)
            runCatching { SkillsSync.sync(SandboxDirs(this@MikaApp)) { state.status.value is SandboxStatus.Ready } }
        }
    }

    /**
     * Moves conversations with no new messages for too long into the archive according to settings: runs once at
     * startup, and again when the number of days is changed in settings.
     * Conversations currently running a task and the conversation the user is viewing are left alone; once a new turn
     * is written afterwards, the archiving is cancelled automatically.
     */
    fun autoArchiveNow() {
        val days = FeatureFlags.get(this).autoArchiveDays()
        if (days <= 0) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                AutoArchive.run(
                    conversations, days,
                    running = taskState.activeConversations.value,
                    currentId = (conversations.currentChat() as? CurrentChat.Open)?.id,
                    isRunning = { it in taskState.activeConversations.value },
                )
            }.onFailure { MikaLog.w("MikaChat", "could not auto archive conversations", it) }
        }
    }

    /** One-time legacy voice migration; builds the read-only snapshot without initializing [calls]. */
    private fun migrateLegacyVoice() {
        val environment = com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(this)
        val source = com.wangzan101.mika.voice.model.LegacyVoiceSnapshotSource {
            val profileStore = com.wangzan101.mika.calls.CallVoiceProfileStore.create(this)
            val activeProfileId = com.wangzan101.mika.calls.CallSettings.create(this).state.value.activeVoiceProfileId
            com.wangzan101.mika.voice.model.LegacyVoiceSnapshot(
                speech = speech.legacySnapshot(),
                tts = voiceSettings.legacySnapshot(),
                realtime = profileStore.legacySnapshot(activeProfileId),
            )
        }
        environment.migrateLegacy(source)
    }

    /** 这次进程起来时因为连着崩跳过了自动拉起;用户亲手打开 Mika 后由 [resumeSkippedAutoStart] 补上。 */
    @Volatile private var skippedAutoStart = false

    /** 用户亲手打开了 Mika:启动时因为连着崩跳过的自动拉起现在补上(渠道和电脑连接由界面自己补)。 */
    fun resumeSkippedAutoStart() {
        if (!skippedAutoStart) return
        skippedAutoStart = false
        val flags = FeatureFlags.get(this)
        if (flags.proactive()) proactive.start(paused = flags.quitRequested())
    }

    /** 用户重新打开 Mika:补上退出时略过的启动工作(见 [com.wangzan101.mika.MikaQuit])。 */
    fun resumeAfterQuit() {
        runRecovery.recover()
        RuntimePreparer.ensure(this)
        autoArchiveNow()
        mcp.ensureRunning()
        channels.ensureRunning()
        if (FeatureFlags.get(this).proactive()) proactive.start(paused = false)
        scope.launch(Dispatchers.IO) { com.wangzan101.mika.miniapp.NoticeFeedListener.sync(this@MikaApp) }
        scope.launch(Dispatchers.IO) {
            runCatching {
                TriggerRuntime.syncTimeZone(this@MikaApp)
                TriggerRuntime.rearm(this@MikaApp)
            }.onFailure { MikaLog.w("MikaTrigger", "could not restore schedules after quit", it) }
        }
    }
}

/** Playback copy directory for an opened chat video card (under cacheDir); matches res/xml/video_playback_files.xml. */
private const val VIDEO_PLAY_DIR = "videoplay"

/** 环形日志多久落一次盘。 */
private const val LOG_FLUSH_MS = 5 * 60_000L
