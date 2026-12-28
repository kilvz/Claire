package com.wangzan101.mika

import com.wangzan101.mika.diag.MikaLog
import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import com.wangzan101.mika.R
import com.wangzan101.mika.voice.ondevice.OnDeviceEngines
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.RuntimePreparer
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxOwner
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.cap.sandbox.SkillsSync
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.cap.web.SiteRegistry
import com.wangzan101.mika.cap.web.WebOwner
import com.wangzan101.mika.cap.web.cdp.WebDevtools
import com.wangzan101.mika.capsule.AppForeground
import com.wangzan101.mika.capsule.CapsuleController
import com.wangzan101.mika.chat.ConversationDeleter
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ProjectDeleter
import com.wangzan101.mika.chat.ProjectEnvStore
import com.wangzan101.mika.chat.ProjectStore
import com.wangzan101.mika.chat.SharedDraftStore
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.chat.chatViewModel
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
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.record.DetailedTraces
import com.wangzan101.mika.record.RunRecordStore
import com.wangzan101.mika.knowledge.FileRouteStore
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.proactiveTarget
import com.wangzan101.mika.settings.proactiveTargeted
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
import com.wangzan101.mika.chat.ui.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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

    /** Run records (`files/runs/`): one per process; the running set and directory size cache both live on it. */
    val runRecords: RunRecordStore by lazy { RunRecordStore(this) }

    val remoteTasks by lazy { RemoteTaskHub(this) }


    /** Call feature: the settings page owns the switch and credentials; CallRuntime hosts local state and real-time voice, and AndroidPhoneCallPort is the tool entry point given to the model. */
    private val callRuntime = lazy { com.wangzan101.mika.calls.CallRuntime(this) }
    val calls by callRuntime
    val callPort by lazy { com.wangzan101.mika.calls.AndroidPhoneCallPort(calls) }

    /** App-side implementation of mobile phone data tools (text messages, call logs, contacts, calendar, health, settings...).*/
    val phoneData by lazy {
        val phone = com.wangzan101.mika.cap.phone.PhoneServices.of(this)
        com.wangzan101.mika.cap.phonedata.AndroidPhoneData(this, { phone.shellManager.commandRunner }, { phone.hub.shell.value })
    }

    /** Web console reads conversations and running tasks; it is read-only and does not participate in task execution.*/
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

    /** Discord channel: Bot Token, Gateway listener and channel adapter; tasks are still performed by TaskService.*/
    val discord by lazy { com.wangzan101.mika.discord.DiscordRuntime(this) }

    /** Slack channel: Bot/App Token, Socket Mode listening and channel adapter; tasks are still executed by TaskService.*/
    val slack by lazy { com.wangzan101.mika.slack.SlackRuntime(this) }

    /**
     * Remote channel registry: finding a channel by id, asking whether it can be unlocked, starting it at launch and stopping it on close all go through here.
   * Add a line here for the new channel (plus one line each for the settings page entry, the service in the list, and the encrypted file in the backup list))。
     */
    val channels by lazy {
        com.wangzan101.mika.channel.RemoteChannels(listOf(
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.wechat.WechatChannel.ID) { wechat },
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.telegram.TelegramChannel.ID) { telegram },
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.discord.DiscordChannel.ID) { discord },
            com.wangzan101.mika.channel.RemoteChannel(com.wangzan101.mika.slack.SlackChannel.ID) { slack },
        ))
    }

    /** Locally authorized home screen wake/unlock; computer connection and unattended scheduled tasks share the same deterministic process.*/
    val deviceAccess by lazy { com.wangzan101.mika.device.AndroidDeviceAccess(this) { phone.hub.shell.value } }

    /**
     * Computer connection (MCP): switch, access token (encrypted and stored like the providers' keys), listener. The LAN
     * kind is off by default;
     * the USB kind is turned on by the computer via adb and lasts only until this shutdown (the boot id is the same as
     * what `settings get global boot_count` reads in the shell).
     */
    val mcp by lazy {
        val settingsDir = java.io.File(filesDir, "settings")
        val settings = com.wangzan101.mika.settings.McpSettings(settingsDir, com.wangzan101.mika.settings.KeystoreKeyCipher("mika-mcp-token"),
            migrateTaskOwner = { remoteTasks.migrateOwner(it, com.wangzan101.mika.core.remote.RemoteOwnership.NETWORK) })
        val history = com.wangzan101.mika.task.PhoneHistory(conversations, runRecords, detailedTraces.store,
            live = { remoteTasks.list(100) })
        com.wangzan101.mika.mcp.McpRuntime(this, settings,
            com.wangzan101.mika.settings.McpUsbSettings(settingsDir,
                bootId = { android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.BOOT_COUNT) ?: "null" },
                infoFile = { getExternalFilesDir(null)?.let { java.io.File(it, com.wangzan101.mika.core.mcp.McpUsb.INFO_FILE) } },
                migrateTaskOwner = { remoteTasks.migrateOwner(it, com.wangzan101.mika.core.remote.RemoteOwnership.USB) }),
            remoteTasks, deviceAccess,
            com.wangzan101.mika.settings.RelaySettings(settingsDir, com.wangzan101.mika.settings.KeystoreKeyCipher("mika-remote-relay")),
            history, callPort, remoteCompanion,
            com.wangzan101.mika.settings.RelayOAuthStore(settingsDir, com.wangzan101.mika.settings.KeystoreKeyCipher("mika-remote-oauth")))
    }
    val childRuns by lazy { FileChildRunStore(java.io.File(filesDir, "children-v3.json")) }
    /** Ask / autonomous (autonomous by default); "Autonomous mode" under "While working" on the phone changes it via [approvalControl]. */
    val approvals: com.wangzan101.mika.settings.ApprovalStore by lazy { com.wangzan101.mika.settings.ApprovalStore(java.io.File(filesDir, "approvals.json")) }
    /** The global ask / autonomous setting plus each task's own. */
    val approvalControl: com.wangzan101.mika.settings.ApprovalControl by lazy { com.wangzan101.mika.settings.ApprovalControl(approvals) }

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
        ProviderStore.create(this, usage, "Claire/${BuildConfig.VERSION_NAME}",
            proactiveUsage = usage::proactiveTokensToday,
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
    val voice: com.wangzan101.mika.voice.VoiceInput by lazy { com.wangzan101.mika.voice.VoiceInput(this, speech) }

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
    // When trimming the delivery ledger, keep receipts that unfinished runs' cleanup still needs to look up (see RunRecovery.receiptsToKeep)
    val outbox: Outbox by lazy {
        Outbox(FileOutboxStore(java.io.File(filesDir, "outbox-v3.json"), kept = { RunRecovery.receiptsToKeep(runStore.all()) }))
    }

    /** Persistent queue for the next task in the same conversation: both user-commanded queuing and steering fallback live here, shared by the task service and the UI. */
    val followUpQueue: com.wangzan101.mika.task.FollowUpQueue by lazy {
        com.wangzan101.mika.task.FollowUpQueue(
            com.wangzan101.mika.task.FileFollowUpQueueStore(java.io.File(filesDir, "followups-v1.json")),
        )
    }

    /** Cleanup of unfinished runs (mark interrupted, redeliver, notify): done only once per process, called from both App startup and task service startup. */
    val runRecovery: RunRecovery by lazy {
        val app = this
        val local = LocalChannel { _, delivery ->
            TaskService.ensureChannels(app)
            TaskService.notifyDelivery(app, delivery, TaskService.nextResultId())
        }
        val labels = com.wangzan101.mika.ui.ToolLabels()
        RunRecovery(runStore, outbox, { id -> if (id == LocalChannel.ID) local else channels.channelFor(id) }, object : TriggerOutcomes {
            override fun interrupted(key: String, reason: String) = TriggerRuntime.interrupted(app, key, reason)
            override fun delivered(key: String) = TriggerRuntime.delivered(app, key)
            override fun actionFailed(key: String, reason: String) = TriggerRuntime.actionFailed(app, key, reason)
        }, conversations, scope, records = runRecords.reader(), label = labels::label,
            appLabel = { com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, it) },
            languageTag = { com.wangzan101.mika.i18n.AppLanguage.resolved(app).tag },
            // "Needs you" notifications sent while a task waited for the user in the previous process: the task is gone, so clear them too
            clearStaleNotices = { TaskService.clearStaleAttention(app) })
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

    /** Project-level environment variables (encrypted): All commands run in the project workspace are included.*/
    val projectEnv: ProjectEnvStore by lazy {
        ProjectEnvStore(
            java.io.File(filesDir, ProjectEnvStore.DIRECTORY),
            com.wangzan101.mika.settings.KeystoreKeyCipher(ProjectEnvStore.KEY_ALIAS),
        )
    }

    /** Sandbox workspace [wire] comes with environment variables: the project workspace is for the project, but the dialogue's own workspace does not.*/
    fun workspaceEnv(wire: String): Map<String, String> =
        (WorkspaceKey.parse(wire) as? WorkspaceKey.Project)?.let { projectEnv.get(it.id) }.orEmpty()

    /** Parser of conversation numbers into workspaces (does not rely on [chat] to avoid lazy loops).*/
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

    /** One front desk turn (reply queue, original-text check, saving the turn): shared by the chat page and external entry points (other AIs); one conversation has only one reply queue. */
    val deskTurns: com.wangzan101.mika.frontdesk.DeskTurns by lazy {
        val app = this
        com.wangzan101.mika.frontdesk.DeskTurns(
            conversations,
            { id, words -> desks.executor(id, words) },
            { id, first -> com.wangzan101.mika.frontdesk.titleDeskConversation(app, id, first) },
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            kotlinx.coroutines.Dispatchers.IO,
        )
    }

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
            onDeleted = { id ->
                com.wangzan101.mika.task.DeviceImportStore.get(app).removeConversation(id)
            },
        )
    }

    /** Screens sent by the user (stored in each conversation's workspace). */
    val userScreens: com.wangzan101.mika.chat.UserScreenFiles by lazy { com.wangzan101.mika.chat.UserScreenFiles(this) }

    /** App access (which apps are disabled): one per process, shared by the settings page and all tasks. */
    val appAccess: com.wangzan101.mika.settings.AppAccessStore by lazy {
        com.wangzan101.mika.settings.AppAccessStore(java.io.File(filesDir, "app-access.json"))
    }

    // To be written in front of [proactive]: the delegate is taken in the order of declaration during construction
    private val proactiveLazy = lazy {
        com.wangzan101.mika.proactive.ProactiveRuntime.create(this,
            { com.wangzan101.mika.proactive.AppGate.of(appAccess.current()) },
            appAccess.state.map { com.wangzan101.mika.proactive.AppGate.of(it) }.distinctUntilChanged(),
            com.wangzan101.mika.proactive.TriageHooks(
            target = { providers.proactiveTarget() }, model = { call -> providers.proactiveTargeted(call) },
            tokensToday = { usage.proactiveTokensToday() }, callsToday = { usage.proactiveCallsToday() },
            usageVersion = { usage.version }, busy = taskState.busy,
        ),
            // When the notification data source of the small application is turned on, the monitoring should always be connected (the active function is turned off and the screen is locked as well).
            keepBound = { com.wangzan101.mika.miniapp.NoticeFeedListener.keepBound(this) },
        ) { phone.shellManager.commandRunner }
    }

    /** Active capabilities: notification whitelisting, listening and native inbox.*/
    val proactive by proactiveLazy

    /** [proactive] Has it been built? The notification listener does not build the notification data source when the active capability is turned off and has not yet been built.*/
    val proactiveCreated: Boolean get() = proactiveLazy.isInitialized()

    /** Recommended tasks on the home page. When the file does not exist yet, the interface will initialize it once with the built-in example of the current language.*/
    val recommendedTasks: com.wangzan101.mika.settings.RecommendedTaskStore by lazy {
        com.wangzan101.mika.settings.RecommendedTaskStore(java.io.File(filesDir, com.wangzan101.mika.settings.RecommendedTaskStore.FILE))
    }

    /** The queue and display status of each Run follow the App process, and the same copy will continue to be used when the Service is rebuilt.*/
    val taskState: TaskCenterState by lazy {
        TaskCenterState(getSystemService(android.app.ActivityManager::class.java).isLowRamDevice)
    }

    /** Whether Claire's own UI is visible right now. */
    val foreground = AppForeground()

    /** In-process UI requests for its own operations (opening one of Claire's pages/files); sent by the task service, handled by MainActivity. */
    val selfUi = com.wangzan101.mika.self.SelfUi()

    /** Update mirrors: the user can add, delete, edit and reorder them; both the update check and the download follow them, with the official GitHub always as a fallback. */
    /** Client version reported in the Skydive handshake; when the official address can't be reached, use the same mirrors as the update check. */
    val skydiveVersions: com.wangzan101.mika.core.cap.phone.skydive.SkydiveClientVersions by lazy {
        val prefs = getSharedPreferences("skydive_client", MODE_PRIVATE)
        val official = com.wangzan101.mika.core.cap.phone.skydive.SkydiveProtocol.CLIENT_VERSION_URL
        com.wangzan101.mika.core.cap.phone.skydive.SkydiveClientVersions(
            ProviderStore.shortHttp,
            urls = { (listOf(official) + com.wangzan101.mika.about.UpdateMirrors.candidates(official, updateMirrors.snapshot())).distinct() },
            load = { prefs.getString("version", null) },
            save = { prefs.edit().putString("version", it).apply() },
        )
    }
    val updateMirrors: com.wangzan101.mika.about.UpdateMirrorStore by lazy {
        com.wangzan101.mika.about.UpdateMirrorStore(java.io.File(filesDir, com.wangzan101.mika.about.UpdateMirrorStore.FILE))
    }

    /** Update check: the new version found follows the process, so the sidebar, settings home and about page red dots all see the same copy. */
    val updates: com.wangzan101.mika.about.UpdateChecker by lazy {
        com.wangzan101.mika.about.UpdateChecker(java.io.File(filesDir, "update-v1.json"), BuildConfig.VERSION_NAME,
            mirrorSettings = updateMirrors::snapshot,
            deviceAbis = com.wangzan101.mika.device.DeviceProfiles.identity.abis)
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

    /** Audio, video, read-aloud and video covers the chat page keeps on this device. */
    val chatMedia by lazy { com.wangzan101.mika.media.ChatMedia(this) }

    /** Manual demonstration. Built in onCreate; accessibility events before that are not collected. */
    lateinit var teach: TeachRuntime
        private set
    val teachReady: Boolean get() = ::teach.isInitialized

    /** The conversation page's state follows the process: close and reopen the UI and the steps of a running task are still there. See [chatViewModel] for wiring. */
    val chat: ChatViewModel by lazy { chatViewModel(this) }

    /**
     * Releases on-device recognition models (hundreds of MB) when system memory is tight, loading them again on next use. The UI just going to the background (UI_HIDDEN) does not count:
     * voice input in the floating capsule may still be using them.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            OnDeviceEngines.shared.release()
            com.wangzan101.mika.cap.phone.a11y.PhoneOcr.arabicScript?.release()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Cold start measurement: time of each step on the main thread, recorded into diagnostics when done (see StartupTimer)
        val t = com.wangzan101.mika.diag.StartupTimer()
        // Install it first: subsequent startup errors are also recorded; by the way, make a note of the last exit (ANR, native crash, low memory) recorded by the system, and count whether there are consecutive crashes.
        t.step("log init") { MikaLog.init(filesDir) }
        t.step("crash guard") { com.wangzan101.mika.diag.CrashGuard.install(this) }
        // Images sent to the model are always converted to JPEG: any path that doesn't pass an encoder uses this one too (see ModelImage.installed)
        com.wangzan101.mika.core.screen.vision.ModelImage.installed = com.wangzan101.mika.media.BitmapImageOps
        com.wangzan101.mika.cap.phone.a11y.PhoneOcr.arabicScript = com.wangzan101.mika.cap.phone.a11y.ArabicScriptOcr(this)
        // The ring log is posted regularly (if there is no new one, it will not be written)
        scope.launch(Dispatchers.IO) {
            while (true) {
                kotlinx.coroutines.delay(LOG_FLUSH_MS)
                MikaLog.flush()
            }
        }
        // One-time migrations (registry in Migrations), in table order: first the old voice settings move into the voice directory, before anything that uses the directory is initialised; on failure keep using the old path;
        // then non-secret data previously stored encrypted (workflows, memory, persona...) is rewritten as plain text so it travels with system backup when switching phones, before these stores are read or written
        for (m in Migrations.at(Migrations.Stage.Startup)) t.step(m.name) { runCatching { m.run!!(this) } }
        // Clean up what the last process left behind, one-time tidying: each runs in the background, one failure doesn't affect the others (list in StartupChores)
        runStartupChores(scope, startupChores())
        // Outside-the-UI text (notifications, services, floating capsule) follows the app language.
        t.step("app language") { AppLanguage.applyDefaultLocale(this) }
        UiText.source = ResourceTexts { AppLanguage.resources(this) }
        // The task failure and stop reasons of core are obtained according to the failure code and the copywriting in the current language is obtained.
        com.wangzan101.mika.core.agent.FailureTexts.localized = { com.wangzan101.mika.task.failureText(it) }
        // Reasons why auxiliary model calls (titling, outcome judging, summarising...) fail are logged
        com.wangzan101.mika.core.model.RoleCall.log = { MikaLog.w("MikaRole", it) }
        // Failures caught inside core and not rethrown (disk writes, channel delivery, ...) are logged
        com.wangzan101.mika.core.workspace.FailureLog.sink = { MikaLog.w("MikaFail", it) }
        com.wangzan101.mika.i18n.ClockFormat.uses24Hour = { android.text.format.DateFormat.is24HourFormat(this) }
        t.step("teach recover") {
            teach = TeachRuntime(this, taskState)
            teach.recover()
        }
        registerActivityLifecycleCallbacks(foreground)
        val flags = t.step("feature flags") { FeatureFlags.get(this) }
        // Settings › Network proxy: Claire's own connections use it from the very first request; SOCKS proxy username/password is supplied via the process-wide authenticator
        t.step("net proxy") {
            com.wangzan101.mika.settings.NetProxyStore.get(this)
            com.wangzan101.mika.core.net.NetProxy.shared.installSocksAuth()
        }
        // Built-in browser: only set the proxy on WebView if one is configured (reading settings needs decryption, so do it in the background; if no proxy is set, don't load WebView for this)
        scope.launch(Dispatchers.IO) { runCatching { com.wangzan101.mika.cap.web.WebProxy.apply(this@MikaApp) } }
        // Device profiles spawn getprop to read system properties: read them in the background first so the main thread (mic button, recognition compatibility path, etc.) doesn't have to wait
        scope.launch(Dispatchers.IO) { com.wangzan101.mika.device.DeviceProfiles.current }
        t.step("capsule") { capsule.start() }
        // The real implementation of the built-in assistant, and start watching the assistant (after the Claire process starts, a still-alive assistant hands over its Binder by itself)
        t.step("shell manager") { phone.shellManager.start() }
        // Fill in the capabilities that are on by default as soon as the connection is available
        t.step("phone recovery") { phone.recovery.start() }
        // Every time the built-in assistant connects, grant all phone data permissions at once
        scope.launch(Dispatchers.IO) {
            com.wangzan101.mika.cap.phonedata.PhoneDataAutoGrant.watch(phone.shellControl.status) { phoneData.grantAll() }
        }
        // Tell the built-in assistant whether to pull it up after Claire is killed (only when the capsule is always shown or a task is running)
        t.step("restore wish") {
            com.wangzan101.mika.cap.phone.setup.RestoreWishSync(
                phone.hub, flags.capsuleModeChanges().map { it == com.wangzan101.mika.capsule.CapsuleMode.Always }, taskState.busy, phone.recoverySettings.consent,
                phone.recovery.accessibility,
            ).start()
        }
        // Changes left behind by the previous abnormal exit (App muted) are restored here
        scope.launch { taskRecovery.recover() }
        // The operation that was not completed when the last process was killed: mark it as interrupted now and notify it, and wait until the task is served.
        t.step("run recovery") { runRecovery.recover() }.let { if (it.isNotEmpty()) MikaLog.w("MikaTask", "${it.size} runs interrupted by process restart") }
        // Resume listening for channels the user has bound and enabled
        // Continuous crashes in a short period of time: do not automatically pull up channels and active abilities first (they are often the link that is pulled up and then crash); make up for it when the user opens Claire by hand (see [resumeSkippedAutoStart])
        if (com.wangzan101.mika.diag.CrashGuard.crashLoop) skippedAutoStart = true
        else {
            t.step("channels") { channels.ensureRunning() }
            if (flags.proactive()) t.step("proactive") { proactive.start() }
        }
        // When a mini app's notification data source is on, enable the listener and ask the system to bind it (regardless of proactive abilities)
        scope.launch(Dispatchers.IO) { com.wangzan101.mika.miniapp.NoticeFeedListener.sync(this@MikaApp) }
        // Sync the device time zone first, then schedule alarms
        scope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@MikaApp); TriggerRuntime.rearm(this@MikaApp) } }
        // A "Connect via USB" script that runs on the computer; by the way, it clears the USB connection information left behind by the last boot.
        scope.launch(Dispatchers.IO) { runCatching { mcp.writeUsbScript() }.onFailure { MikaLog.w("MikaMcp", "cannot write USB script", it) } }
        // If the runtime environment is not ready (first launch, after a Claire upgrade), prepare it in the background: no network access, invisible to the user
        t.step("runtime preparer") { RuntimePreparer.ensure(this) }
        // The imported skill files are synchronized into the sandbox together with the packaged scripts.
        SkillsSync.imported = { memory.skills().importedFiles() }
        // When the sandbox is ready (ready at startup, or just installed), check the skill directory: the scripts brought by the App update will be available immediately.
        scope.launch {
            SandboxState.get(this@MikaApp).status.first { it is SandboxStatus.Ready }
            val state = SandboxState.get(this@MikaApp)
            runCatching { SkillsSync.sync(SandboxDirs(this@MikaApp)) { state.status.value is SandboxStatus.Ready } }
        }
        val sinceProcessStart = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
        com.wangzan101.mika.diag.StartupReport.last = t.finish(sinceProcessStart).also { android.util.Log.i("MikaStartup", it.summary()) }
    }

    /** One-time legacy voice migration; builds the read-only snapshot without initializing [calls]. */
    internal fun migrateLegacyVoice() {
        val environment = com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(this)
        val app = this
        val source = object : com.wangzan101.mika.voice.model.LegacyVoiceSnapshotSource {
            override fun readSnapshot() = read(strict = true)
            override fun readForProjection() = read(strict = false)

            private fun read(strict: Boolean): com.wangzan101.mika.voice.model.LegacyVoiceSnapshot {
                val profileStore = com.wangzan101.mika.calls.CallVoiceProfileStore.create(app)
                val activeProfileId = com.wangzan101.mika.calls.CallSettings.create(app).state.value.activeVoiceProfileId
                return com.wangzan101.mika.voice.model.LegacyVoiceSnapshot(
                    speech = speech.legacySnapshot(strict),
                    tts = voiceSettings.legacySnapshot(),
                    realtime = profileStore.legacySnapshot(activeProfileId, strict),
                )
            }
        }
        environment.migrateLegacy(source)
        // When migration didn't complete the settings page still edits the old settings: when the old dictation or read-aloud choice changes, the projection in the catalog is recomputed (old call profiles are notified by CallRuntime itself)
        if (!environment.catalog.state.value.legacyMigrationComplete) {
            scope.launch {
                kotlinx.coroutines.flow.merge(
                    speech.choice.drop(1).map { },
                    voiceSettings.state.map { it.choice }.distinctUntilChanged().drop(1).map { },
                ).collect { runCatching { environment.projectLegacy() } }
            }
        }
    }

    /** This time when the process was started, it was automatically pulled up due to continuous crashes; the user opened Claire manually and used [resumeSkippedAutoStart] to make up for it.*/
    @Volatile private var skippedAutoStart = false

    /** The user opened Claire himself: the automatic pull-up due to continuous crashes during startup is now fixed (the channel and computer connection are fixed by the interface itself).*/
    fun resumeSkippedAutoStart() {
        if (!skippedAutoStart) return
        skippedAutoStart = false
        val flags = FeatureFlags.get(this)
        if (flags.proactive()) proactive.start()
    }
}

/** How often the circular log is dropped.*/
private const val LOG_FLUSH_MS = 5 * 60_000L
