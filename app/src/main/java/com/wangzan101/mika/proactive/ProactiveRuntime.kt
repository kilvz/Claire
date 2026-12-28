package com.wangzan101.mika.proactive

import com.wangzan101.mika.diag.MikaLog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.format.DateUtils
import android.util.Log
import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.usage.ProactiveBudget
import com.wangzan101.mika.core.proactive.CatchUp
import com.wangzan101.mika.device.MainScreen
import com.wangzan101.mika.core.proactive.GrantResult
import com.wangzan101.mika.core.proactive.ListenerGrant
import com.wangzan101.mika.core.proactive.LiveUpdates
import com.wangzan101.mika.core.proactive.NoticeDedup
import com.wangzan101.mika.core.proactive.NoticeFilter
import com.wangzan101.mika.core.proactive.NoticeHints
import com.wangzan101.mika.core.proactive.NoticeInbox
import com.wangzan101.mika.core.proactive.NoticeRecord
import com.wangzan101.mika.core.proactive.NoticeShapes
import com.wangzan101.mika.core.proactive.NoticeView
import com.wangzan101.mika.core.proactive.NoticeSource
import com.wangzan101.mika.core.proactive.NoticeTalk
import com.wangzan101.mika.core.proactive.TriageConsent
import com.wangzan101.mika.core.proactive.TriageTarget
import com.wangzan101.mika.core.device.shell.ShellCommandRunner
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.backup.PlainData
import com.wangzan101.mika.settings.KeystoreKeyCipher
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The proactive capability (entry on the settings home page, off by default): reads the notifications of the Apps the user selected, filters
 * and deduplicates them, and puts them into an in-memory inbox. Once the user has confirmed which provider and which model notification text may
 * be sent to (a lightweight one, not the main model): [TriageRunner] judges each App's batches as ignore, note or worth a reminder, with results
 * kept in memory only; [LearnRunner] distills topics, contacts and message digests at each level from them, encrypted on this device. Before
 * that confirmation, or when the provider and model actually used differ from the confirmed ones, nothing is sent.
 *
 * Do not read while the screen is off or locked: when locked, record the time and ask the system to unbind the listener; after unlocking, ask the system to rebind, and on connection catch up on what was posted while locked and is still in the notification shade.
 * When a rebind was requested but the listener did not connect (the system itself failed to bind it, so the request had no effect), make the system register it again, see [ListenerReconnect].
 * Lock state is watched by [ProactiveLockWatch]: broadcasts only mean "look again", and the state is read from the system each time; nothing is scheduled while the screen is off, so the phone does not wake for this feature.
 * All handling runs on one serial coroutine; system callbacks only post work to it.
 */
class ProactiveRuntime(
    context: Context,
    private val flags: FeatureFlags,
    val allowed: NoticeAllowStore,
    /** 「应用访问」此刻的样子(见 [AppGate])。 */
    private val access: () -> AppGate,
    /** 「应用访问」变了就发一次(收集时先给现在的):禁用之后,已经收下的一并去掉。 */
    private val accessChanges: Flow<AppGate>,
    /** The shell command channel used by "grant via the Claire assistant"; obtained only when the user taps the button, and phone capabilities are not touched while the feature is off. */
    private val shellRunner: () -> ShellCommandRunner,
    /** The model, usage and "a task is running" state the decision pass needs; untouched while the decision pass is off. */
    private val triageHooks: TriageHooks,
    /**
     *Elsewhere (the notification data source of the small application) should be monitored and connected at this moment: when true, the system is not required to unbind here (the function is turned off and the screen is locked).,
     *Just continue not to read - do not collect when closed, skip when locked, and collect after unlocking. See [com.wangzan101.mika.miniapp.NoticeFeedListener]。
     */
    private val keepBound: () -> Boolean = { false },
) {
    private val app = context.applicationContext
    private val prefs = ProactivePrefs(app.getSharedPreferences(ProactivePrefs.FILE, Context.MODE_PRIVATE))
    // Apps chosen "do not read" last time whose list file could not be written: apply them first, then do the rest (no step below reads the list before that)
    init { AllowEdits.replay(allowed, prefs) }
    private val mainScreen = MainScreen(app)
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val component = ComponentName(app, NoticeListenerService::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val lock = ProactiveLockWatch({ ProactiveLockWatch.Reading(mainScreen.on, keyguard.isKeyguardLocked) }, scope)

    val inbox = NoticeInbox()
    private val dedup: NoticeDedup = NoticeDedup.decode(prefs.dedup)
    /** Status displays that Apps repost over and over (navigation prompts and the like) are recognized and not captured; in memory only. */
    private val live = LiveUpdates()
    private val policy = ProactiveLockPolicy(prefs.lastLockedAtMs)

    private val _enabled = MutableStateFlow(false)
    /** 总开关(在这个版本上能用、并且开着)。判定和归纳都只看它。 */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** 开着就发给模型页里选好的那一家那个模型(有轻量模型用轻量模型),不另外问;关着什么都不发。 */
    private fun consentNow(): TriageConsent? = if (_enabled.value) triageHooks.target()?.let(TriageConsent::of) else null
    /** Shared by the decision pass and learning: only one proactive background request at a time. */
    private val requests = RequestSlot()
    private val triage = TriageRunner(
        inbox, triageHooks,
        on = { _enabled.value },
        consent = ::consentNow,
        budgetLimit = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
        language = ::triageLanguage,
        log = { Log.i(TAG, it) },
        slot = requests,
    )
    val triageState = triage.state

    private val _appsAuto = MutableStateFlow(prefs.appsAuto)
    /** 「读取这些 App」是打开时自动选的、用户还没改过。 */
    val appsAuto: StateFlow<Boolean> = _appsAuto.asStateFlow()
    private val learn = LearnRunner(
        triageHooks,
        on = { _enabled.value },
        consent = ::consentNow,
        budgetLimit = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
        language = ::triageLanguage,
        eligible = { pkg -> BlockedApps.learnEligible(pkg, allowed.current(), access().blocked) },
        slot = requests,
        store = TopicPoolFile(app.filesDir, PlainData.codec(TopicPoolFile.KEY_ALIAS)),
        // 任务里一直可以问通知:原文加密存在本机,最多两天
        journalStore = NoticeJournalFile(app.filesDir, KeystoreKeyCipher(NoticeJournalFile.KEY_ALIAS)),
        digestStore = DigestFile(app.filesDir, PlainData.codec(DigestFile.KEY_ALIAS)),
        appLabel = { com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, it) },
        contactStore = ContactPoolFile(app.filesDir, PlainData.codec(ContactPoolFile.KEY_ALIAS)),
        purges = prefs,
        log = { Log.i(TAG, it) },
    )
    val learnState = learn.state
    val learnContacts = learn.contacts

    @Volatile private var service: NoticeListenerService? = null

    /**Existing notifications in the notification bar (used by phone_data_read kind=notifications); null when the listening service is not connected.*/
    fun activeNotifications(): Array<StatusBarNotification>? = service?.let { runCatching { it.activeNotifications }.getOrNull() }
    private val connected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = connected.asStateFlow()

    init {
        //When the active capability is turned off, the notification data source may already have the listener connected. The runtime was built later (when the active capability is turned on):
        //Accept the connected ones as they are - nothing will be done for the already connected monitors and rebind requests, and there will be no more connected callbacks.
        NoticeListenerService.current?.let {
            service = it
            connected.value = true
        }
    }

    /** 在跑(功能开着)时才有的看守:锁屏广播与状态收集。 */
    private var watching: Job? = null
    private var receiver: BroadcastReceiver? = null
    /**If the main screen of other display groups is turned off when they are awake, there is no SCREEN_OFF: See the status changes of the main screen to make up for it.*/
    private var unwatchMain: (() -> Unit)? = null
    /**Please wait for the unconnected one after rebinding (see [reconnectLater]).*/
    private var reconnecting: Job? = null

    /** The master switch: the entry is on the settings home page, visible and switchable in every build. */
    private fun wanted(): Boolean = flags.proactive()

    /** 功能开着时,进程起来时调一次(MikaApp 只在开关开着时调)。 */
    fun start() {
        val on = wanted()
        _enabled.value = on
        if (on) enableComponent()
        if (on) scope.launch { begin() }
    }

    /**
     * 导入备份后关闭 Mika 时调([com.wangzan101.mika.MikaRestart]):停下看守并请系统解绑,开关和白名单都不动。
     */
    fun pause() {
        scope.launch {
            end()
            unbind()
        }
    }

    /**
     * 设置页的总开关:唯一改开关的入口。打开就用模型页里选好的模型(没配模型时先开着收,不发任何东西)。
     * 关掉时读过的都不留:通知原文、内存里没处理完的,和归纳出的话题、联系人、各级归纳一起删。
     */
    fun setEnabled(on: Boolean) {
        flags.setProactive(on)
        prefs.clearOldConsent()
        if (on) preselectApps()
        _enabled.value = on
        scope.launch {
            if (on) {
                // Nothing that was already piling up in the shade before it was turned on is captured
                prefs.enabledAtMs = System.currentTimeMillis()
                enableComponent()
                begin()
            } else {
                // Turning it off only asks the system to unbind; the component is not disabled: on a real device (Android 16) disabling the
                // component revokes notification access, and turning it on again would require the user to grant it anew. After unbinding the
                // system sends no more notifications; if the process restarts and the system rebinds, [onConnected] unbinds again.
                end()
                unbind()
                inbox.clear()
                triage.clear()
                learn.clear()
                learn.clearAll()
                dedup.clear()
                live.clear()
                prefs.clearDedup()
            }
        }
    }

    /**
     * Whether Claire has notification access in the system settings. It asks the notification service itself rather than reading the
     * `enabled_notification_listeners` setting: on a real device that setting keeps the old value after the access has been revoked.
     */
    fun authorized(): Boolean = runCatching {
        app.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
    }.getOrDefault(false)

    private val granting = Mutex()

    /**
     * Called after the user taps "grant via the Claire assistant" on the proactive page and confirms: grants the listener notification access
     * through the built-in assistant (or a paired connection) with shell identity. It is only triggered by user action, never called
     * automatically in the background, and it runs to completion even if the user leaves the page (a successful grant needs a rebind). Only one
     * runs at a time (later ones queue; if access is already granted by the time they run, they count as success). Once it takes effect, the
     * system is asked to rebind along the unlock path, with no need to leave the page. The log records only the result category and truncated
     * command output, never notification content.
     */
    suspend fun grantViaHelper(): GrantResult = execScope.async { granting.withLock { grantLocked() } }.await()

    private suspend fun grantLocked(): GrantResult {
        val command = ListenerGrant.command(component.packageName, component.className)
        val r = ListenerGrant.run(
            command,
            // Calls through the command channel block and ignore cancellation: run them on a separate coroutine so a timeout only abandons the wait without having to wait for them to return
            exec = { cmd -> execScope.async { shellRunner().exec(cmd) }.await() },
            authorized = ::authorized,
            ensureEnabled = ::enableComponent,
            onGranted = { scope.launch { if (watching != null && !connected.value) run(listOf(ProactiveLockPolicy.Action.Rebind)) } },
        )
        when (r) {
            is GrantResult.Refused -> Log.i(TAG, "helper grant refused: ${r.output}")
            else -> Log.i(TAG, "helper grant: ${r.javaClass.simpleName}")
        }
        return r
    }

    private val execScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---- Decision pass ----

    /** The provider and model the decision pass will actually use; null when no model is configured. Only fetched by this page while the proactive capability is on. */
    fun triageTarget(): TriageTarget? = triageHooks.target()

    /**
     * 用户在页面上勾选、取消勾选一个 App:选了的读它的通知,也从它归纳。取消时它已收的事件、存着的原文、
     * 各级归纳里依据过它的句子一并去掉——总开关关着时也照做。改过之后名单不再自动选。
     *
     * 返回名单存下来没有。没存下来(存储满了之类)时:要加进名单的不加,存着的东西都不动;
     * 「不读」照样生效、该删的照删(这是用户要的,不看文件写没写成),并记下来重启后补做。页面据此提示再试一次。
     */
    fun setAppReading(packageName: String, read: Boolean): Boolean {
        prefs.appsEdited = true
        prefs.appsAuto = false
        _appsAuto.value = false
        val saved = AllowEdits.set(allowed, prefs, packageName, read)
        if (!saved && read) return false
        scope.launch { if (!read) learn.forgetApps(setOf(packageName)) else learn.poke() }
        return saved
    }

    /** 打开主动能力时:用户从没改过名单、名单还是空的,进入自动选,先选上默认短信 App(见 [AppAutoPick])。 */
    private fun preselectApps() {
        val sms = runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(app) }.getOrNull()
        val picked = AppAutoPick.onEnable(prefs.appsEdited, allowed.current(), sms) ?: return
        prefs.appsAuto = true
        _appsAuto.value = true
        picked.forEach { allowed.setAllowed(it, true) }
    }

    /** 名单还是自动选的时候:这条通知是消息,就把它的 App 加进名单(见 [AppAutoPick])。 */
    private fun autoPick(sbn: StatusBarNotification, pkg: String) {
        if (!_appsAuto.value || pkg in allowed.current()) return
        if (AppAutoPick.adds(true, pkg, allowed.current(), NoticeMapper.isMessage(sbn))) allowed.setAllowed(pkg, true)
    }

    /**
     * 任务读这两天通知用的来源(notices_read 工具)。主动能力没开:null,工具就不出现。读的时候再按那一刻的开关和选了的 App 过滤一遍(任务跑着的时候用户可能改了设置)。
     */
    fun noticeSource(): NoticeSource? {
        if (!(_enabled.value && FeatureFlags.get(app).proactive())) return null
        return object : NoticeSource {
            override val zone: java.time.ZoneId get() = java.time.ZoneId.systemDefault()
            override fun appLabel(packageName: String) = com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, packageName)
            // Waited too long, the stored copy cannot be read, or it was turned off while the task runs: null, and the tool reports a read failure (not "nothing was received")
            override suspend fun read(fromMs: Long, toMs: Long): NoticeView? =
                kotlinx.coroutines.withTimeoutOrNull(NOTICES_WAIT_MS) {
                    scope.async { learn.notices(fromMs, toMs) }.await()
                }
            override suspend fun digests(level: com.wangzan101.mika.core.proactive.DigestLevel): com.wangzan101.mika.core.proactive.DigestsView? =
                kotlinx.coroutines.withTimeoutOrNull(NOTICES_WAIT_MS) {
                    scope.async { learn.digests(level) }.await()
                }
        }
    }

    fun retryTriage() {
        scope.launch { triage.retryFailed() }
    }

    /** Tokens used and requests made by the proactive capability today. */
    fun triageUsage(): Pair<Long, Long> = triageHooks.tokensToday() to triageHooks.callsToday()

    fun usageVersion(): StateFlow<Long> = triageHooks.usageVersion()

    /** 理由用界面的语言写。 */
    private fun triageLanguage(): String {
        val tag = runCatching { AppLanguage.current(app).tag }.getOrNull()
        val locale = tag?.let(java.util.Locale::forLanguageTag) ?: app.resources.configuration.locales[0]
        return classifierLanguage(locale)
    }

    // ---- Callbacks forwarded from the service ----

    internal fun onConnected(s: NoticeListenerService) = scope.launch {
        service = s
        connected.value = true
        if (watching == null) {
            // 功能关着,或没在看守:不读,请系统解绑
            unbind()
            return@launch
        }
        run(policy.connected(readLocked(), System.currentTimeMillis()))
    }

    internal fun onDisconnected(s: NoticeListenerService) = scope.launch {
        if (service === s) {
            service = null
            connected.value = false
        }
    }

    internal fun onPosted(sbn: StatusBarNotification) = scope.launch {
        if (watching == null) return@launch
        if (readLocked()) {
            run(policy.ignoredWhileLocked(sbn.postTime, connected.value))
            return@launch
        }
        ingest(sbn)
    }

    internal fun onSeen(key: String, reason: Int) = scope.launch {
        hintBoard.dismissed(key)
        inbox.remove(key)
        learn.removed(key, reason)
        // The user dealt with this one: the next one under the same key starts counting from scratch and is not taken as "the same one reposting" (see [LiveUpdates.ended])
        live.ended(key)
    }

    // ---- Internals ----

    private fun begin() {
        if (watching != null) return
        val r = object : BroadcastReceiver() {
            // Broadcasts arrive on the main thread: hand them to the serial coroutine to read, so they never race with polling and [readLocked]
            override fun onReceive(context: Context, intent: Intent) {
                scope.launch { lock.refresh() }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(r, filter)
        }
        receiver = r
        unwatchMain = mainScreen.watch { scope.launch { lock.refresh() } }
        lock.start()
        var handled = lock.locked.value
        run(policy.start(handled, connected.value))
        watching = scope.launch {
            // Only act on values different from the last: changes that happen after watching starts but before collection begins are not missed either
            launch { lock.locked.collect { locked ->
                if (locked == handled) return@collect
                handled = locked
                run(if (locked) policy.locked(System.currentTimeMillis(), connected.value) else policy.unlocked(connected.value))
            } }
            // For an App that was unchecked, its captured records are removed too
            launch {
                allowed.state.collect { set ->
                    inbox.removePackages { it in set }
                    // The decision batch in flight for an unchecked App is cancelled too (the same as disabling it under "App access")
                    triage.dropApps { it in set }
                    learn.poke()
                }
            }
            // 在「应用访问」里禁用了的 App,它已收的记录、待判定、待归纳的一并去掉,在发的请求取消
            launch { accessChanges.collect { gate -> BlockedApps.accessChanged(gate, inbox, triage, learn) } }
            // The decision pass runs only while watching; it shares the same lock state as the watch
            launch { triage.watch(lock.locked) { readLocked() } }
            launch { learn.watch(lock.locked) { readLocked() } }
        }
    }

    private fun end() {
        reconnecting?.cancel()
        reconnecting = null
        watching?.cancel()
        watching = null
        lock.stop()
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
        unwatchMain?.invoke()
        unwatchMain = null
    }

    private fun readLocked(): Boolean {
        lock.refresh()
        return lock.locked.value
    }

    private fun run(actions: List<ProactiveLockPolicy.Action>) {
        for (a in actions) when (a) {
            is ProactiveLockPolicy.Action.PersistLockedAt -> prefs.lastLockedAtMs = a.atMs
            ProactiveLockPolicy.Action.Unbind -> unbind()
            ProactiveLockPolicy.Action.Rebind -> {
                runCatching { NotificationListenerService.requestRebind(component) }
                    .onFailure { Log.i(TAG, "rebind refused: ${it.javaClass.simpleName}") }
                reconnectLater()
            }
            ProactiveLockPolicy.Action.CatchUp -> catchUp()
        }
    }

    /**
     * Look again a moment after a rebind request: if it still has not connected, the system most likely failed to bind it itself (see [ListenerReconnect]), so the request had no effect,
     * so switch to unbinding by component name and then rebinding. Each rebind request gets this one retry; if it still fails, wait for the next unlock or for Claire to be opened.
     */
    private fun reconnectLater() {
        reconnecting?.cancel()
        reconnecting = scope.launch {
            delay(ListenerReconnect.WAIT_MS)
            val step = ListenerReconnect.next(watching != null, readLocked(), connected.value, authorized(), Build.VERSION.SDK_INT)
            // The second condition is the same as in [ListenerReconnect.next]; it is repeated here only so the compile-time version check can see it
            if (step != ListenerReconnect.Step.Reregister || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@launch
            runCatching {
                NotificationListenerService.requestUnbind(component)
                NotificationListenerService.requestRebind(component)
            }.onSuccess { Log.i(TAG, "listener not bound after rebind, asked the system to register it again") }
                .onFailure { Log.i(TAG, "re-register refused: ${it.javaClass.simpleName}") }
        }
    }

    /**
     *After the unbinding request is sent, the system will no longer send callbacks, and the disconnection callback may arrive late: the request is sent as if it has been disconnected.,
     *In order to prevent the unlocking during this period from being regarded as "still connected" and not rebinding.。
     *If you want to monitor the connection ([keepBound]) elsewhere, do not unbind: If it is still connected, keep [connected] as it is. When unlocked, press "Still Connected" to directly collect it.。
     */
    private fun unbind() {
        if (runCatching(keepBound).getOrDefault(false)) return
        val s = service ?: return
        if (s.unbindQuietly()) {
            service = null
            connected.value = false
        }
    }

    private fun catchUp() {
        // The listener is not connected, or the shade cannot be read: this attempt caught up nothing and it is still owed (retried on the next unlock, connect or new notification)
        val s = service ?: return
        val active = s.activeOrNull() ?: return Unit.also { Log.i(TAG, "catch-up read failed, still owed") }
        // The shade was read: reconcile it with the inbox first — the listener was unbound during the locked spell, so notifications that were
        // dealt with, withdrawn or timed out had no callback; without reconciling they would linger in the inbox and in the reminder count, and
        // opening it would write a reminder that has long been gone. Reconcile against every key in the shade (not just the Apps we read from);
        // what is dropped this way does not count as the user's "open" or "dismiss" and is not recorded for learning
        // opening it would write a reminder that has long been gone. Reconcile against every key in the shade (not just the Apps we read from);
        try {
            val dropped = inbox.retainKeys(active.mapNotNullTo(HashSet()) { it.key })
            if (dropped > 0) Log.i(TAG, "catch-up dropped $dropped records no longer in the shade")
            val records = active.mapNotNull { sbn -> gatedRecord(sbn) }
            // Leave a few seconds of slack before the lock time: callbacks queued before the unbind and dropped by the system are still caught up, and duplicates are stopped by dedup
            CatchUp.select(records, prefs.enabledAtMs, policy.lockedAtMs - CATCH_UP_SLACK_MS).forEach(::admit)
        } finally {
            // What is owed is "read the shade once": once it was read, it counts as repaid. An error capturing one entry must not keep it owed forever (retrying on every notification and always getting stuck on the same entry)
            policy.caughtUp()
        }
    }

    /** [sbn] arrived while unlocked (the caller has already checked the lock state). */
    private fun ingest(sbn: StatusBarNotification) {
        try {
            val r = gatedRecord(sbn) ?: return
            // Notifications arriving in real time also respect "nothing from before it was turned on" (the system occasionally reposts old notifications)
            if (r.postedAtMs > prefs.enabledAtMs) admit(r)
        } finally {
            // The last catch-up failed to read and is still owed: retry now that a notification arrived and the listener is connected (capture the new one first; duplicates are stopped by dedup)
            if (policy.catchUpOwed) run(policy.retry(locked = false, connected = connected.value))
        }
    }

    /** The package-name gate comes before reading notification content: anything not on the whitelist (or Claire itself, or disabled by App access) is not even read. */
    private fun gatedRecord(sbn: StatusBarNotification): NoticeRecord? {
        val pkg = sbn.packageName ?: return null
        autoPick(sbn, pkg)
        if (!BlockedApps.readable(pkg, allowed.current(), access())) return null
        return NoticeMapper.read(sbn)?.copy(importance = service?.importanceOf(sbn.key))?.toRecord()
    }

    private fun admit(raw: NoticeRecord) {
        inbox.noteReceived()
        // After cleaning, split the conversation, the speaker and the utterance according to each App's convention (QQ, WeChat; see [NoticeShapes]); the split form is used from here on
        val r = NoticeShapes.apply(NoticeFilter.sanitize(raw))
        if (!BlockedApps.admits(r, allowed.current(), access())) return
        // Status displays reposted over and over by an App (navigation prompts and the like) are not captured; when one is first recognized, the entries captured before it are removed too (see [LiveUpdates])
        when (live.observe(r)) {
            LiveUpdates.Verdict.Normal -> {}
            LiveUpdates.Verdict.Live -> return
            LiveUpdates.Verdict.BecameLive -> {
                // Log only which App and whether it is silent, never the content
                Log.i(TAG, "status display, not taken: ${r.packageName} silent=${r.silent}")
                hintBoard.withdraw(r.key)
                inbox.remove(r.key)
                learn.dropLive(r.key, r.packageName, r.postedAtMs - LiveUpdates.WINDOW_MS)
                return
            }
        }
        val admitted = dedup.admit(r) ?: return
        prefs.dedup = dedup.encode()
        inbox.add(r)
        // Learning gets the messages seen for the first time this round (from messaging-style notifications), not just the notification text
        learn.capture(r, admitted.newMessages)
    }

    /**
     *The listening component in the list is disabled by default (for those who have not used this function, Mika is not in the system "Notification Rights" list); it is enabled when the function is turned on for the first time.,
     *It will not be deactivated afterwards (deactivation will allow the system to take back usage rights, see [setEnabled]). Shared with the notification data source of the applet [ListenerComponent]。
     */
    private fun enableComponent() = ListenerComponent.enable(app)

    // ---- Worth a reminder (see [NoticeHints]): in memory only, the capsule shows just the count; only on opening is it written as one message from Claire in a chat (see [NoticeTalks]) ----

    private val hintBoard = NoticeHints()
    /** The few entries judged worth a reminder and still in the inbox, and how many are unseen. */
    val hints: StateFlow<NoticeHints.State> = hintBoard.state

    private val talks = NoticeTalks(com.wangzan101.mika.chat.ConversationStore.shared(app), prefs)

    /**
     * The user opened a reminder (the number on the floating window, or the row on the proactive page): the unseen entries are written as one
     * message from Claire, put into today's reminder chat, that chat is made the current one, and those entries are marked as seen (see
     * [NoticeTalks.open]). Returns the id of that chat; null when there is nothing to open or it cannot be written. Does not call the model.
     */
    suspend fun openHintTalk(): String? {
        val now = System.currentTimeMillis()
        return try {
            talks.open(hintBoard, now) { fresh ->
                NoticeTalk.compose(fresh.map { talkItem(it, now) }, talkCopy())?.let {
                    NoticeTalks.Draft(
                        it.text, tr(R.string.notice_talk_title, DateUtils.formatDateTime(app, now, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR)),
                        shown = it.shown,
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            MikaLog.w(TAG, "could not open the notice talk: ${e.javaClass.simpleName}")
            null
        }
    }

    /** The App name is read from the system by package name (not from the text in the notification); a time on the same day is written as hour and minute only. */
    private fun talkItem(h: com.wangzan101.mika.core.proactive.NoticeHint, now: Long) = NoticeTalk.Item(
        app = com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, h.packageName),
        time = DateUtils.formatSameDayTime(h.postedAtMs, now, java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).toString(),
        title = h.title, text = h.text, reason = h.reason,
    )

    private fun talkCopy() = NoticeTalk.Copy(
        intro = { tr(R.string.notice_talk_intro, it) },
        reason = { tr(R.string.notice_hint_reason, it) },
        more = { tr(R.string.notice_talk_more, it) },
        outro = tr(R.string.notice_talk_outro),
    )

    init {
        // Reconcile only when the inbox, the decision marks or the master switch changes; no timing
        scope.launch {
            combine(inbox.state, triage.state, _enabled) { box, t, on -> Triple(box.records, t.marks, on) }
                .collect { (records, marks, on) -> hintBoard.sync(records, marks, on) }
        }
    }

    companion object {
        /** How long reading notifications for a task waits at most (file reads and decryption happen on the proactive coroutine). */
        private const val NOTICES_WAIT_MS = 5_000L

        private const val TAG = "MikaProactive"
        private const val CATCH_UP_SLACK_MS = 5_000L

        fun create(
            context: Context, access: () -> AppGate, accessChanges: Flow<AppGate>, triage: TriageHooks,
            keepBound: () -> Boolean,
            shellRunner: () -> ShellCommandRunner,
        ) = ProactiveRuntime(
            context, FeatureFlags.get(context),
            NoticeAllowStore(File(context.applicationContext.filesDir, "proactive-allow.json")), access, accessChanges, shellRunner, triage,
            keepBound,
        )
    }
}

/**
 * 让模型用界面的语言写理由:中文按文字体系分,和资源目录(values-zh / values-b+zh+Hant)一致;
 * 没写文字体系时台湾、香港、澳门按繁体。其他语言不看地区(如 en-HK 仍是英文)。
 */
internal fun classifierLanguage(locale: java.util.Locale): String = when {
    locale.language == "zh" && (locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))) ->
        "Traditional Chinese"
    locale.language == "zh" -> "Simplified Chinese"
    else -> locale.getDisplayLanguage(java.util.Locale.ENGLISH)
}
