package com.wangzan101.mika.task

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.workspace.runCatchingLogged
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ownerNoticePeer
import com.wangzan101.mika.channel.pushToOwnerChannel
import com.wangzan101.mika.channel.sendOwnerNotice
import com.wangzan101.mika.core.run.DeliveryState
import com.wangzan101.mika.core.trigger.TriggerStore
import com.wangzan101.mika.settings.SystemPermissions
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.ui.MainActivity
import com.wangzan101.mika.core.trigger.Scheduled
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerEngine
import com.wangzan101.mika.core.trigger.ConditionOutcome
import com.wangzan101.mika.core.trigger.TriggerSnapshot
import com.wangzan101.mika.core.trigger.TriggerWindow
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.core.trigger.TriggerEdit
import com.wangzan101.mika.core.trigger.EditedSchedule
import com.wangzan101.mika.core.trigger.afterCheck
import com.wangzan101.mika.core.trigger.conditionCheckGoal
import com.wangzan101.mika.core.trigger.revertFire
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunPhase
import com.wangzan101.mika.core.run.StoredRun
import com.wangzan101.mika.core.run.neverStartedScheduled
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Fixed reminders only write to the conversation and delivery ledger; the id is used for dedup and receipt updates, with no task run record. */
internal const val REMINDER_RUN_PREFIX = "reminder:"
/** The explanation turns for scheduled task "failed to start" and "result pending confirmation" are likewise just ids written into the conversation, with no run record underneath. */
internal const val SCHEDULE_FAILED_RUN_PREFIX = "schedule-failed:"
internal const val SCHEDULE_UNCERTAIN_RUN_PREFIX = "schedule-uncertain:"

/** Thin wrapper around Android alarms; timing and de-duplication are decided by the persistent TriggerStore, and alarm broadcasts may arrive repeatedly. */
object TriggerRuntime {
    private var recovered = false
    /** Saves and arms alarms; when the system has not granted exact alarms (which may then fire late or not at all) it guides the user to enable them once, and the result faithfully reports whether the user was prompted. */
    @Synchronized fun schedule(context: Context, definition: TriggerDefinition): Scheduled {
        val store = store(context)
        store.upsert(definition)
        return armed(context, store, definition)
    }

    /** Save edit from the schedule page: config is replaced with the new one, run state stays in storage (see [com.wangzan101.mika.core.trigger.edited]). */
    @Synchronized fun edit(context: Context, id: String, edit: TriggerEdit): Scheduled {
        val store = store(context)
        return armed(context, store, checkNotNull(store.edit(id, edit)) { tr(R.string.trigger_deleted) })
    }

    private fun armed(context: Context, store: FileTriggerStore, definition: TriggerDefinition): Scheduled {
        engine(context, store).rearm(System.currentTimeMillis())
        val granted = canScheduleExactly(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // It only counts as prompted if the notification was really posted; if not, try again next time
        val notified = ExactAlarmGuide.shouldPrompt(granted, prefs.getBoolean(PROMPTED, false)) && promptExactAlarm(context)
        if (notified) prefs.edit().putBoolean(PROMPTED, true).apply()
        return Scheduled(granted, notified, reminderNotificationsBlocked =
            definition.reminderText != null && !reminderNotificationsOn(context))
    }

    /** Model edits are still limited to this conversation; they are re-checked and saved under the same lock, so a plan that was deleted or changed owner cannot be written back. */
    @Synchronized fun edit(context: Context, threadId: String, id: String,
        change: (TriggerDefinition) -> TriggerEdit): EditedSchedule? {
        val store = store(context)
        val current = store.get(id)?.takeIf { it.threadId == threadId } ?: return null
        val plan = store.edit(id, change(current)) ?: return null
        return EditedSchedule(plan, armed(context, store, plan))
    }

    /** The system's "Alarms & reminders" authorization page (Android 12 and up). */
    fun exactAlarmSettings(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** A schedule was created without the permission the first time: post a notification that opens the authorization page (the task runs in the background, so no page is opened directly). Returns whether the notification was posted. */
    private fun promptExactAlarm(context: Context): Boolean {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return false
        TaskService.ensureChannels(context)
        val open = PendingIntent.getActivity(context, PROMPTED.hashCode(), exactAlarmSettings(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return runCatching { notifications.notify(PROMPTED.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(ExactAlarmGuide.TITLE)
            .setContentText(ExactAlarmGuide.BODY).setStyle(Notification.BigTextStyle().bigText(ExactAlarmGuide.BODY))
            .setContentIntent(open).setAutoCancel(true).build()) }
            .onFailure { MikaLog.w("MikaTrigger", "exact alarm prompt failed", it) }.isSuccess
    }

    @Synchronized fun rearm(context: Context) {
        engine(context, store(context)).rearm(System.currentTimeMillis())
    }

    @Synchronized fun fire(context: Context) {
        engine(context, store(context)).fire(System.currentTimeMillis())
    }

    /** After the device time zone changes, plans that follow the old device zone's local time are recomputed for the new zone; those pinned explicitly to another zone are left alone. Without a baseline (first use) it only records the current zone. */
    @Synchronized fun syncTimeZone(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = ZoneId.systemDefault().id
        val previous = prefs.getString(KEY_DEVICE_ZONE, null)
        prefs.edit().putString(KEY_DEVICE_ZONE, current).apply()
        if (previous == null || previous == current) return
        engine(context, store(context)).rezone(System.currentTimeMillis(), previous, ZoneId.of(current))
    }

    @Synchronized fun delivered(context: Context, key: String) {
        val store = store(context)
        store.mark(key, TriggerWindowState.Delivered)
        store.retireDeliveredOneShots()
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun actionFailed(context: Context, key: String, reason: String) {
        val store = store(context)
        if (store.windows().none { it.key == key }) return
        if (store.mark(key, TriggerWindowState.Failed, reason.takeWhole(160))) finishQueuedRuns(context, key)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun interrupted(context: Context, key: String, reason: String) {
        val store = store(context)
        if (!store.mark(key, TriggerWindowState.Unknown, reason)) return
        store.windows().firstOrNull { it.key == key }?.let { window ->
            store.get(window.triggerId)?.let { trigger ->
                if (!hasSavedResult(context, key)) runCatching { reportUncertain(context, trigger, key) }
                    .onFailure { MikaLog.w("MikaTrigger", "could not report interrupted task", it) }
            }
        }
        engine(context, store).rearm(System.currentTimeMillis())
    }

    /** The service can stop after a result is persisted while outcome judging still runs in the app scope. */
    @Synchronized fun recoverAfterServiceStop(context: Context) {
        val store = store(context)
        recoverActive(context, store, "task service stopped before result confirmation")
        rearm(context)
    }

    @Synchronized fun checked(context: Context, key: String, goal: String, threadId: String, outcome: ConditionOutcome) {
        val store = store(context)
        val window = store.windows().firstOrNull { it.key == key && it.state == TriggerWindowState.Dispatched } ?: return
        if (outcome is ConditionOutcome.Error) {
            store.mark(window.key, TriggerWindowState.Failed, outcome.reason)
            return
        }
        outcome as ConditionOutcome.Checked
        val trigger = store.get(window.triggerId) ?: return
        val decision = trigger.afterCheck(outcome, System.currentTimeMillis(), slotMs = window.dueAtMs)
        store.upsert(decision.next)
        if (!decision.fire) {
            store.mark(window.key, TriggerWindowState.Skipped, decision.reason)
            return
        }
        store.mark(window.key, TriggerWindowState.ActionDispatched)
        try { startTrigger(context, trigger, key, checking = false, goal = goal, threadId = threadId) }
        catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e, before = trigger) }
    }

    @Synchronized fun list(context: Context): List<TriggerDefinition> = store(context).all()

    /** How many times this plan failed in a row before the window [key], see [com.wangzan101.mika.core.trigger.failureStreakBefore]. */
    @Synchronized fun failureStreakBefore(context: Context, key: String): Int = com.wangzan101.mika.core.trigger.failureStreakBefore(store(context).windows(), key)

    fun canScheduleExactly(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    @Synchronized fun snapshot(context: Context): TriggerSnapshot = store(context).let {
        TriggerSnapshot(it.all(), it.windows())
    }

    /** Pause or resume; returns false when it cannot be changed (no such plan, or re-enabling a one-off plan that has already run), see [TriggerEngine.setEnabled]. */
    @Synchronized fun setEnabled(context: Context, id: String, enabled: Boolean): Boolean =
        store(context).let { engine(context, it).setEnabled(id, enabled, System.currentTimeMillis()) }

    @Synchronized fun remove(context: Context, id: String) {
        val store = store(context)
        store.remove(id)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun reschedule(context: Context, id: String, nextAtMs: Long) {
        val store = store(context)
        store.reschedule(id, nextAtMs)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun runNow(context: Context, id: String) {
        val store = store(context)
        val trigger = store.get(id) ?: error(tr(R.string.trigger_deleted))
        val window = store.claimNow(id, System.currentTimeMillis()) ?: error(tr(R.string.trigger_busy))
        try {
            if (trigger.reminderText != null) deliverReminder(context, store, trigger, window.key)
            else startTrigger(context, trigger, window.key)
            store.mark(window.key, TriggerWindowState.Dispatched)
        } catch (e: Exception) {
            reportStartFailure(context, store, trigger, window.key, e)
            throw e
        } finally {
            engine(context, store).rearm(System.currentTimeMillis())
        }
    }

    private fun store(context: Context): FileTriggerStore {
        val store = FileTriggerStore(File(context.filesDir, "triggers-v3.json"))
        if (!recovered) {
            recoverActive(context, store, "process restarted before result was confirmed")
            recovered = true
        }
        return store
    }

    private fun recoverActive(context: Context, store: FileTriggerStore, reason: String) {
        val app = context.applicationContext as MikaApp
        val runs = app.runStore.all()
        val active = store.windows().filter { it.state in setOf(
            TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched,
        ) }
        val activeKeys = active.mapTo(mutableSetOf()) { it.key }
        // When the process exits after the window has recorded a terminal state, finish up queued records that had not ended yet.
        runs.filter { it.neverStartedScheduled && it.triggerWindowKey !in activeKeys }
            .forEach { run -> runCatchingLogged("run state write") { app.runStore.save(run.copy(phase = RunPhase.Ended)) } }
        active.forEach { window ->
            val trigger = store.get(window.triggerId)
            when {
                window.key in sendingReminders -> Unit // Stopping the task service does not affect reminders being delivered in the app scope
                trigger?.reminderText != null && window.state == TriggerWindowState.Dispatched -> {
                    // The previous process may already have sent it; do not resend via the currently bound channel.
                    store.mark(window.key, TriggerWindowState.Unknown)
                }
                trigger?.reminderText != null -> runCatching { deliverReminder(context, store, trigger, window.key) }
                    .onFailure { error -> store.mark(window.key, TriggerWindowState.Unknown, error::class.simpleName) }
                // This run is not registered yet (only a handoff record) or is still queued and never started: dispatch again, treating it as still queued; do not write "result pending confirmation" and do not prompt to verify
                trigger != null && neverStartedScheduledRun(runs, window.key) != null ->
                    restartQueued(context, store, trigger, window)
                else -> {
                    if (store.mark(window.key, TriggerWindowState.Unknown, reason)) finishQueuedRuns(context, window.key)
                    if (trigger != null && !hasSavedResult(context, window.key))
                        runCatching { reportUncertain(context, trigger, window.key) }
                            .onFailure { error -> MikaLog.w("MikaTrigger", "could not report recovered task", error) }
                }
            }
        }
    }

    /**
     * The task dispatched for this window never started (the task service had not registered it yet, or the process was reclaimed/restarted while it was queued, or the task service died while it was queued): dispatch again for the original window, treating it as still queued.
     * Re-dispatch leaves a handoff record first as usual ([startTrigger]), which replaces the old record; if it cannot be dispatched, report it as "failed to start" (window marked Failed),
     * do not write "result pending confirmation", and do not leave the window in progress (otherwise claimDue/claimNow would keep skipping this schedule).
     */
    private fun restartQueued(context: Context, store: FileTriggerStore, trigger: TriggerDefinition, window: TriggerWindow) {
        // For conditional schedules, the check phase dispatches a read-only check; the action after the check passes is recognized as ActionDispatched
        val checking = window.state != TriggerWindowState.ActionDispatched
        try {
            startTrigger(context, trigger, window.key, checking)
        } catch (error: Exception) {
            runCatching { reportStartFailure(context, store, trigger, window.key, error) }
                .onFailure { failure -> MikaLog.w("MikaTrigger", "could not report restart failure", failure) }
            return
        }
        // If it was already recorded (Claimed) before dispatch and this dispatch succeeded, mark it as dispatched like TriggerEngine.fire does
        if (window.state == TriggerWindowState.Claimed) runCatching { store.mark(window.key, TriggerWindowState.Dispatched) }
    }

    /**
     * Hand this occurrence of [key] to the task service per the schedule; when [checking], conditional schedules dispatch a read-only check first (for schedules without conditions both are the same).
     * Due time, run now, re-dispatch after restart and the action after a condition passes all go through here: first leave a handoff record in the run ledger ([triggerHandoff]), then send it to the task service,
     * so if the process is killed between dispatch and registration, recovery can tell this occurrence never started.
     */
    private fun startTrigger(context: Context, trigger: TriggerDefinition, key: String, checking: Boolean = true,
        goal: String = trigger.goal, threadId: String = trigger.threadId) {
        (context.applicationContext as MikaApp).runStore.save(
            triggerHandoff(key, threadId, goal, ConversationStore.shared(context).epoch(threadId)))
        TaskService.startTrigger(context, goal, threadId, key,
            if (checking) trigger.conditionCheckGoal(ZoneId.systemDefault()) else null,
            if (checking) trigger.conditionGoal else null,
            trigger.preauthorizedCallNumber, trigger.miniappId, trigger.miniappFeed, trigger.channelPeer)
    }

    private fun engine(context: Context, store: FileTriggerStore) = TriggerEngine(store,
        { at -> arm(context, at) }, isIdle = { !((context.applicationContext as MikaApp).taskState.busy.value) }) { trigger, window ->
            if (trigger.reminderText != null) deliverReminder(context, store, trigger, window.key)
            else try { startTrigger(context, trigger, window.key) }
                catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e); throw e }
        }

    private val sendingReminders = mutableSetOf<String>()

    private fun deliverReminder(context: Context, store: FileTriggerStore, trigger: TriggerDefinition, key: String) {
        val text = trigger.reminderText ?: return
        val app = context.applicationContext as MikaApp
        val conversations = ConversationStore.shared(context)
        val epoch = conversations.epoch(trigger.threadId)
        val posted = notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_reminder), text)
        if (posted) {
            recordReminder(store, conversations, trigger, key, epoch, DeliveryState.Delivered)
            pushToOwnerChannel(app, REMINDER_RUN_PREFIX + key, text, trigger.channelPeer)
            return
        }
        val peer = app.ownerNoticePeer(trigger.channelPeer)
        if (peer == null) {
            recordReminder(store, conversations, trigger, key, epoch, DeliveryState.Failed)
            return
        }
        // Only a channel can deliver it. The network request runs outside the lock; afterwards re-read from disk to keep edits and other schedules made in between.
        // Save the reminder before leaving the alarm broadcast so there is readable content even if the process is interrupted, but do not claim it was delivered.
        recordReminder(store, conversations, trigger, key, epoch, DeliveryState.Pending)
        sendingReminders.add(key)
        app.appScope.launch {
            val result = runCatching { app.channels.sendOwnerNotice(app.outbox, REMINDER_RUN_PREFIX + key, text, peer) }
                .onFailure { MikaLog.w("MikaTrigger", "reminder push to ${peer.channelId} failed", it) }
                .getOrDefault(DeliveryState.Uncertain)
            runCatching {
                synchronized(TriggerRuntime) {
                    sendingReminders.remove(key)
                    val current = store(app)
                    if (current.windows().any { it.key == key && it.state == TriggerWindowState.Dispatched }) {
                        recordReminder(current, conversations, trigger, key, epoch, result)
                        engine(app, current).rearm(System.currentTimeMillis())
                    }
                }
            }.onFailure { MikaLog.w("MikaTrigger", "could not record reminder delivery", it) }
        }
    }

    private fun reportStartFailure(context: Context, store: FileTriggerStore, trigger: TriggerDefinition,
        key: String, error: Exception, before: TriggerDefinition? = null) {
        val message = tr(R.string.trigger_not_started_body)
        MikaLog.w("MikaTrigger", "scheduled task could not start", error)
        if (store.mark(key, TriggerWindowState.Failed, tr(R.string.trigger_start_failed))) finishQueuedRuns(context, key)
        if (before != null) store.get(trigger.id)?.let { store.upsert(it.revertFire(before)) }
        val conversations = ConversationStore.shared(context)
        val runId = SCHEDULE_FAILED_RUN_PREFIX + key
        if (!conversations.hasRun(trigger.threadId, runId)) {
            val turn = Turn(trigger.goal, message, "failed", runId = runId)
            conversations.append(trigger.threadId, turn)
            if (trigger.miniappFeed == null) reportScheduled(conversations, trigger.threadId, turn)
        }
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_not_started), message)
    }

    private fun finishQueuedRuns(context: Context, key: String) {
        val runs = (context.applicationContext as MikaApp).runStore
        runs.all().filter { it.triggerWindowKey == key && it.neverStartedScheduled }.forEach { queued ->
            runCatching { runs.save(queued.copy(phase = RunPhase.Ended)) }
                .onFailure { error -> MikaLog.w("MikaTrigger", "could not close queued run", error) }
        }
    }

    private fun hasSavedResult(context: Context, key: String): Boolean =
        (context.applicationContext as MikaApp).runStore.all().any {
            it.triggerWindowKey == key && it.reply != null
        }

    private fun reportUncertain(context: Context, trigger: TriggerDefinition, key: String) {
        val message = tr(R.string.trigger_interrupted_body)
        val conversations = ConversationStore.shared(context)
        val runs = (context.applicationContext as MikaApp).runStore.all()
        writeUncertainTurn(runs, conversations, trigger.threadId, trigger.goal, message, key)
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_unconfirmed), message)
    }

    private fun notifyLocal(context: Context, threadId: String, key: String, title: String, text: String): Boolean = runCatching {
        val notifications = context.getSystemService(NotificationManager::class.java)
        TaskService.ensureChannels(context)
        if (!reminderNotificationsOn(context)) return false
        val open = PendingIntent.getActivity(context, key.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        notifications.notify(key.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build())
    }.onFailure { MikaLog.w("MikaTrigger", "reminder notification failed", it) }.isSuccess

    private fun arm(context: Context, atMs: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, TriggerAlarmReceiver::class.java).setAction(ACTION)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarms.cancel(pending)
        val at = atMs
        if (at != null) {
            if (canScheduleExactly(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    private const val ACTION = "com.wangzan101.mika.task.TRIGGER_ALARM"
    private const val PREFS = "triggers"
    private const val PROMPTED = "exact_alarm_prompted"
    private const val KEY_DEVICE_ZONE = "device_timezone"
}

/** The channel may not exist yet before the schedule is created. If an existing channel is disabled separately, the system also silently drops notifications. */
internal fun reminderNotificationsOn(context: Context): Boolean {
    if (!SystemPermissions.notificationsOn(context)) return false
    val manager = context.getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(TaskService.CHANNEL_RESULT) ?: return true
    return channel.importance != NotificationManager.IMPORTANCE_NONE &&
        channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } != true
}

internal fun recordReminder(
    store: TriggerStore, conversations: ConversationStore, trigger: TriggerDefinition, key: String, epoch: Long,
    result: DeliveryState,
) {
    val text = requireNotNull(trigger.reminderText)
    val state = when (result) {
        DeliveryState.Pending -> TriggerWindowState.Dispatched
        DeliveryState.Delivered -> TriggerWindowState.Delivered
        DeliveryState.Failed -> TriggerWindowState.Failed
        else -> TriggerWindowState.Unknown
    }
    val reason = when (state) {
        TriggerWindowState.Delivered -> null
        TriggerWindowState.Failed -> tr(R.string.reminder_not_delivered)
        else -> tr(R.string.trigger_unconfirmed)
    }
    val runId = REMINDER_RUN_PREFIX + key
    val status = when (state) {
        TriggerWindowState.Delivered -> "succeeded"
        TriggerWindowState.Failed -> "failed"
        else -> "unverified"
    }
    val outcome = reason?.let { "$it\n$text" } ?: text
    val existing = conversations.turns(trigger.threadId).firstOrNull { it.runId == runId }
    val turn = Turn(trigger.goal, outcome, status, runId = runId)
    if (existing == null) {
        if (conversations.append(trigger.threadId, turn, runEpoch = epoch)) reportScheduled(conversations, trigger.threadId, turn)
    } else if (existing.status == "unverified" && result != DeliveryState.Pending) {
        conversations.updateTurn(trigger.threadId, runId) { it.copy(outcome = outcome, status = status) }
        reportScheduled(conversations, trigger.threadId, turn)
    }
    store.mark(key, state, reason)
    if (state == TriggerWindowState.Delivered) store.retireDeliveredOneShots()
}

/**
 * Handoff record left before dispatching to the task service: queued, with a window key, counted as "not started yet" ([neverStartedScheduled]) like a queued scheduled run.
 * When the task service registers the new run, it replaces this record in the same write (see [com.wangzan101.mika.core.run.RunStore.save]);
 * if the process is killed between dispatch and registration, recovery re-dispatches it as queued based on this, not as "result pending confirmation". When the window records a terminal state, finishQueuedRuns wraps it up.
 */
internal fun triggerHandoff(key: String, threadId: String, goal: String, epoch: Long): StoredRun =
    StoredRun(RunId("trigger-handoff:$key"), threadId, goal, RunPhase.Queued, triggerWindowKey = key, epoch = epoch)

/**
 * Whether the run dispatched for this window is still queued and never started executing: if so, re-dispatch after restart instead of treating it as an unknown result.
 * Runs that already started and were marked interrupted by cleanup, or runs not in the ledger at all, are handled the original way.
 */
internal fun neverStartedScheduledRun(runs: List<StoredRun>, windowKey: String): StoredRun? =
    runs.firstOrNull { it.triggerWindowKey == windowKey && it.neverStartedScheduled }

/**
 *Write the scheduled run "unknown result" into the dialogue, and bring the dialogue generation when this run was created (see [StoredRun.epoch]):
 *The dialogue was deleted during operation and the epoch has been incremented by one. This supplement will be discarded by [ConversationStore.append] and the deleted dialogue will not be written back.。
 *If there is no record of this run (record left by the old version) in the ledger, it will be null, and it will be written as before; if there is already this prompt, it will not be written again.。
 */
internal fun writeUncertainTurn(
    runs: List<StoredRun>,
    conversations: ConversationStore,
    threadId: String,
    goal: String,
    message: String,
    key: String,
) {
    val runId = SCHEDULE_UNCERTAIN_RUN_PREFIX + key
    if (conversations.hasRun(threadId, runId)) return
    val epoch = runs.lastOrNull { it.triggerWindowKey == key }?.epoch
    val turn = Turn(goal, message, "unverified", runId = runId)
    if (conversations.append(threadId, turn, runEpoch = epoch)) reportScheduled(conversations, threadId, turn)
}

/**
 * The result [turn] of this scheduled task run has been recorded in the conversation [threadId] where the plan lives. A plan created in chat hangs under a sub-conversation dispatched by the front desk; sub-conversations don't appear in the list and can't be searched
 * (see [ConversationStore.shownConversation]), so also write a report line in the chat it belongs to, saying what was done.
 * The task still runs in the sub-conversation as before (its workspace and context are there). When the plan is already in a visible conversation, do nothing; when the same run comes again, update that line.
 * Runs whose run record could not be opened (no main model configured, or the run record failed to start and the task still runs) have no [Turn.runId]: use [runKey] instead and still write the line.
 */
internal fun reportScheduled(conversations: ConversationStore, threadId: String, turn: Turn, files: List<SharedFile> = emptyList(), runKey: String? = null) {
    val parent = conversations.availableDeskParent(threadId) ?: return
    // A run whose run record could not be opened (no main model configured, or the run record failed to start and the task still runs) has no id: use the run's own id instead and still write the line
    val runId = DeskTurn.RUN_PREFIX + (turn.runId ?: runKey?.let { NO_RECORD_RUN_PREFIX + it } ?: return)
    val result = if (turn.status == "cancelled") tr(R.string.desk_report_cancelled) else turn.outcome
    val text = tr(R.string.desk_report_line, turn.userText.takeWhole(SCHEDULE_NAME_CHARS), "\n\n" + result)
    if (conversations.hasRun(parent, runId)) {
        conversations.updateTurn(parent, runId) { it.copy(outcome = text) }
        return
    }
    conversations.append(parent, Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, deskTasks = listOf(threadId),
        miniapps = turn.miniapps, photos = turn.photos, videos = turn.videos, audios = turn.audios), files)
}

    /** In the report line, at most this many characters are written for what the plan is to do. */
private const val SCHEDULE_NAME_CHARS = 80

/** The run number used for the report line when there is no run record; no run record can be viewed below either. */
private const val NO_RECORD_RUN_PREFIX = "no-record:"

/** Guidance for exact-alarm permission: remind the user once when it is off, then keep the explanation on the scheduled tasks page. */
object ExactAlarmGuide {
    val TITLE: String get() = tr(R.string.trigger_alarm_title)
    val BODY: String get() = tr(R.string.trigger_alarm_body)

    fun shouldPrompt(granted: Boolean, prompted: Boolean): Boolean = !granted && !prompted
}

/** The system holds the CPU for the app during the alarm broadcast's goAsync; the dispatch to the task service is held by [TriggerHandoffWake] instead. */
class TriggerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.wangzan101.mika.task.TRIGGER_ALARM") return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { TriggerRuntime.fire(context.applicationContext) }
            catch (e: Exception) { MikaLog.e("MikaTrigger", "alarm dispatch failed", e) }
            finally { pending.finish() }
        }
    }
}
