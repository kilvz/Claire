package com.wangzan101.mika.miniapp.ui

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wangzan101.mika.R
import com.wangzan101.mika.core.miniapp.FeedDecl
import com.wangzan101.mika.core.miniapp.FeedState
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.miniapp.MiniAppFeeds
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.proactive.ListenerComponent
import com.wangzan101.mika.proactive.NoticeListenerService
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.format.TextStyle

/**What should be put at the end of a data source line: switch, or (notification type, off, when there is no notification usage right) "turn on notification usage right".*/
enum class FeedControl { Switch, GrantAccess }

/**If there is no notification permission, the notification data source cannot be opened. The button is replaced with the button to enable the permission; the one that is already on is still switched and can be turned off.*/
internal fun feedControl(notification: Boolean, enabled: Boolean, authorized: Boolean): FeedControl =
    if (notification && !enabled && !authorized) FeedControl.GrantAccess else FeedControl.Switch

/**Which applications are recognized by the notification data source at the moment: priority is given to those bound by the user. If not bound, it is written in a list (the same as the rules for notification distribution); empty means all applications. Other categories are empty.*/
internal fun shownApps(state: FeedState?, feed: FeedDecl): List<String> {
    val on = feed.on.notification ?: return emptyList()
    return state?.apps.orEmpty().ifEmpty { on.apps }
}

/**What you need in the panel: the data source of the current version, their respective switch status, notification usage rights, and the name of the application used.*/
private class FeedsView(val feeds: List<FeedDecl>, val states: Map<String, FeedState>, val authorized: Boolean, val labels: Map<String, String>)

/**
 *"Data Source" panel (Design Draft §9): One line for each item, title, type and when, switch. Click on notification category to select which application notifications should be recorded.；
 *If you don’t have the right to use notifications, it cannot be opened. The end of the line should be replaced with "Go to open the right to use notifications" (read it again when you return to the page). The switch is done in the background (scheduling, changing registration), but I can’t click it when I do it.。
 */
@Composable
fun MiniAppFeedsSheet(appId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mini = remember { MiniApps.get(context) }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var resumes by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val view by produceState<FeedsView?>(null, reload, resumes) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val feeds = mini.store.manifest(appId).feeds
                val states = mini.store.entry(appId)?.feeds.orEmpty()
                val pkgs = feeds.flatMap { shownApps(states[it.id], it) }.distinct()
                val authorized = listenerAccess(context)
                FeedsView(feeds, states, authorized, pkgs.associateWith { ConfirmationNotifier.appLabel(context, it) })
            }.getOrNull()
        }
    }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<FeedDecl?>(null) }

    /**Switching on and off and changing applications are all done in the background; read again after finishing.*/
    fun change(block: () -> Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching(block).getOrDefault(false) }
            if (!ok) Toast.makeText(context, R.string.miniapp_feed_enable_failed, Toast.LENGTH_SHORT).show()
            busy = false
            reload++
        }
    }

    MiniAppSheet(stringResource(R.string.miniapp_menu_feeds), "miniapp-feeds", onDismiss) {
        val v = view ?: return@MiniAppSheet
        if (v.feeds.isEmpty()) {
            EmptyNote(stringResource(R.string.miniapp_feeds_empty))
            return@MiniAppSheet
        }
        v.feeds.forEachIndexed { i, f ->
            val state = v.states[f.id]
            val enabled = state?.enabled == true
            val notification = f.on.notification != null
            val apps = shownApps(state, f)
            val c = MikaTheme.colors
            val (detail, detailColor) = when {
                notification && enabled && !v.authorized -> stringResource(R.string.miniapp_feed_no_access) to c.warn
                notification -> stringResource(R.string.miniapp_feed_pick_apps) to c.accent
                else -> null to c.ink3
            }
            ListRow(
                null, f.title, subtitle = describe(f, apps.map { v.labels[it] ?: it }), first = i == 0,
                detail = detail, detailColor = detailColor,
                onClick = if (notification && !busy) ({ picking = f }) else null,
                modifier = Modifier.testTag("miniapp-feed-${f.id}"),
            ) {
                when (feedControl(notification, enabled, v.authorized)) {
                    FeedControl.Switch -> MikaSwitch(
                        enabled,
                        { on ->
                            change {
                                if (on) MiniAppFeeds.enable(context, appId, f.id, state?.apps.orEmpty()).isSuccess
                                else true.also { MiniAppFeeds.disable(context, appId, f.id) }
                            }
                        },
                        Modifier.testTag("miniapp-feed-switch-${f.id}"),
                        enabled = !busy,
                    )
                    FeedControl.GrantAccess -> MikaButton(
                        stringResource(R.string.miniapp_feed_grant), { openListenerSettings(context) },
                        Modifier.testTag("miniapp-feed-grant-${f.id}"), kind = ButtonKind.Tonal, size = ButtonSize.Small,
                    )
                }
            }
        }
    }

    picking?.let { f ->
        val state = view?.states?.get(f.id)
        AppPickerSheet(
            chosen = shownApps(state, f),
            onDismiss = { picking = null },
            onDone = { apps ->
                picking = null
                change {
                    //When it is on, reopen it once (the notification class only changes the registration); when it is off, just write it down and use it next time.
                    if (state?.enabled == true) MiniAppFeeds.enable(context, appId, f.id, apps).isSuccess
                    else true.also {
                        mini.store.update(appId) { e -> e.copy(feeds = e.feeds + (f.id to (e.feeds[f.id] ?: FeedState()).copy(apps = apps))) }
                    }
                }
            },
        )
    }
}

/**Type and time: "Schedule · Every day at 09:00" "Web page conditions · Check every 60 minutes" "Notification · From WeChat".*/
@Composable
internal fun describe(f: FeedDecl, appLabels: List<String>): String {
    val kind: String
    val detail: String
    val schedule = f.on.schedule
    val web = f.on.webCheck
    when {
        schedule != null -> {
            kind = stringResource(R.string.miniapp_feed_kind_schedule)
            detail = when {
                schedule.dailyAt.isEmpty() -> stringResource(R.string.miniapp_feed_every, schedule.everyMinutes ?: 0)
                schedule.weekdays.isEmpty() -> stringResource(R.string.miniapp_feed_daily, schedule.dailyAt.joinToString(", "))
                else -> stringResource(R.string.miniapp_feed_weekly, days(schedule.weekdays), schedule.dailyAt.joinToString(", "))
            }
        }
        web != null -> {
            kind = stringResource(R.string.miniapp_feed_kind_web)
            detail = stringResource(R.string.miniapp_feed_web_every, web.everyMinutes)
        }
        else -> {
            kind = stringResource(R.string.miniapp_feed_kind_notification)
            detail = if (appLabels.isEmpty()) stringResource(R.string.miniapp_feed_apps_all)
            else stringResource(R.string.miniapp_feed_apps, appLabels.joinToString(", "))
        }
    }
    return "$kind · $detail"
}

/**The day of the week (1..7 is Monday to Sunday) is the abbreviation of the interface language.*/
private fun days(weekdays: List<Int>): String = weekdays.filter { it in 1..7 }.distinct().sorted()
    .joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, uiLocale()) }

/**
 *Claire has no notice of use. Ask the notification service directly (same judgment as ProactiveRuntime.authorized)，
 *Not by `MikaApp.proactive`: That would build the runtime of the active ability, just looking at the panel shouldn't have this side effect。
 */
private fun listenerAccess(context: Context): Boolean = runCatching {
    context.getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(context, NoticeListenerService::class.java))
}.getOrDefault(false)

/**
 *Go to the system's notification rights page. First enable the listening component: it is disabled by default, and there is no Claire on that page when the active ability is not enabled. Enabling is just a change to the component state，
 *Do not read the disk, do it on the thread that clicks the button。
 */
private fun openListenerSettings(context: Context) {
    ListenerComponent.enable(context)
    runCatching {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**Select an item in the application panel.*/
private class PickApp(val pkg: String, val label: String)

/**
 *Select notifications for which apps to remember: Apps that can be opened on the phone (plus those already selected), sorted by name, searchable, click to check or remove；
 *Clear the selection of "All Applications" (when the application is written in the list, return to the list). Click "Finish" to take effect. Application list is read in the background。
 */
@Composable
private fun AppPickerSheet(chosen: List<String>, onDismiss: () -> Unit, onDone: (List<String>) -> Unit) {
    val context = LocalContext.current
    var picked by remember { mutableStateOf(chosen) }
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<PickApp>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { launcherApps(context, chosen) }.getOrDefault(emptyList()) }
    }
    MiniAppSheet(stringResource(R.string.miniapp_feed_apps_title), "miniapp-feed-apps", onDismiss) {
        val c = MikaTheme.colors
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            SearchField(query, { query = it }, stringResource(R.string.search), onClear = { query = "" })
        }
        ListRow(
            null, stringResource(R.string.miniapp_feed_apps_any), first = true,
            onClick = { picked = emptyList() }, modifier = Modifier.testTag("miniapp-feed-apps-any"),
        ) {
            if (picked.isEmpty()) Icon(MikaIcons.Check, null, Modifier.size(20.dp), tint = c.accent)
        }
        val q = query.trim()
        apps.orEmpty().filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }.forEach { a ->
            val on = a.pkg in picked
            ListRow(
                null, a.label, subtitle = a.pkg,
                onClick = { picked = if (on) picked - a.pkg else picked + a.pkg },
                modifier = Modifier.testTag("miniapp-feed-app-${a.pkg}"),
            ) {
                if (on) Icon(MikaIcons.Check, null, Modifier.size(20.dp), tint = c.accent)
            }
        }
        Box(Modifier.fillMaxWidth().padding(16.dp)) {
            MikaButton(stringResource(R.string.done), { onDone(picked) }, Modifier.fillMaxWidth().testTag("miniapp-feed-apps-done"))
        }
    }
}

/**The applications that can be opened on the desktop (excluding Claire himself) plus those in [chosen] are arranged by name.*/
private fun launcherApps(context: Context, chosen: List<String>): List<PickApp> {
    val pm = context.packageManager
    val launchable = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName }
    return (launchable + chosen).distinct().filter { it != context.packageName }
        .map { PickApp(it, ConfirmationNotifier.appLabel(context, it)) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}
