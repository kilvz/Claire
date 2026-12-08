package com.wangzan101.mika.miniapp

import android.content.Context
import com.wangzan101.mika.core.miniapp.FeedState
import com.wangzan101.mika.core.miniapp.Feeds
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.task.TriggerRuntime
import java.time.ZoneId
import java.util.UUID

/**
 * Switch the data source of the small application (Design Draft §9.1). Turning on timing and web page conditions = arrange a common plan ([Feeds.trigger]), and record the plan number in [FeedState]；
 * Cancel the corresponding plan when closing or deleting the mini application. The notification class only changes [FeedState] and distributes it on the notification side ([NoticeFeedDispatcher]). Nothing is arranged here;
 * Align the notification listener through [NoticeFeedListener.sync] after each switch (enable the component when there is an open notification class, please bind it to the system)）。
 *A switch consists of several steps (arrangement of plans, change of registration, withdrawal of old plans), and the entire object sequence。
 */
object MiniAppFeeds {
    /** Turn on the data source [feedId] of [appId]; [apps] is the application package name bound to the notification class (other types are saved and not used).*/
    @Synchronized fun enable(context: Context, appId: String, feedId: String, apps: List<String>): Result<Unit> =
        try { switch(context).enable(appId, feedId, apps) } finally { NoticeFeedListener.sync(context) }

    /** Turn off a data source: Cancel its plan, and the bound application will remain until the next time it is opened.*/
    @Synchronized fun disable(context: Context, appId: String, feedId: String) =
        try { switch(context).disable(appId, feedId) } finally { NoticeFeedListener.sync(context) }

    /** When deleting a small application (Task 23): Remove all its plans, including those that can no longer be found in the registration.*/
    @Synchronized fun removeAll(context: Context, appId: String) =
        try { switch(context).removeAll(appId) } finally { NoticeFeedListener.sync(context) }

    /**
   * After the current version is changed (new version saved, design draft §11.3; rollback successful, §11.4; all passed the save callback of [MiniApps]）：
   * Open data sources are rearranged according to the current version, and those that do not have the current version are closed; return data sources that cannot be reopened id。
     */
    @Synchronized fun resync(context: Context, appId: String): List<String> =
        try { switch(context).resync(appId) } finally { NoticeFeedListener.sync(context) }

    private fun switch(context: Context): FeedSwitch {
        val app = context.applicationContext
        val mini = MiniApps.get(app)
        return FeedSwitch(
            mini.store,
            conversationFor = mini::conversationFor,
            schedule = { TriggerRuntime.schedule(app, it) },
            unschedule = { TriggerRuntime.remove(app, it) },
            planned = { TriggerRuntime.list(app) },
            zone = ZoneId.systemDefault(),
            newId = { "feed-" + UUID.randomUUID() },
        )
    }
}

/**
 *The rules of [MiniAppFeeds] do not touch Android: scheduling, canceling plans, making plans, and finding binding conversations are all handled by the caller。
 *[conversationFor] gives the conversation bound to the small application (if not, create a new one and bind it), and the Run of the data source is written there.。
 */
internal class FeedSwitch(
    private val store: MiniAppStore,
    private val conversationFor: (String) -> String?,
    private val schedule: (TriggerDefinition) -> Unit,
    private val unschedule: (String) -> Unit,
    private val planned: () -> List<TriggerDefinition>,
    private val zone: ZoneId,
    private val newId: () -> String,
) {
    fun enable(appId: String, feedId: String, apps: List<String>): Result<Unit> = runCatching {
        val entry = store.entry(appId) ?: throw NoSuchElementException("no mini app $appId")
        val feed = store.manifest(appId).feeds.firstOrNull { it.id == feedId }
            ?: throw IllegalArgumentException("mini app $appId has no feed $feedId")
        val old = entry.feeds[feedId] ?: FeedState()
        if (feed.on.notification != null) {
            store.update(appId) { e -> e.copy(feeds = e.feeds + (feedId to old.copy(enabled = true, apps = apps))) }
            return@runCatching
        }
        val thread = conversationFor(appId) ?: throw NoSuchElementException("no mini app $appId")
        val plan = Feeds.trigger(appId, feed, thread, newId(), store.clock(), zone)
        // Schedule new ones first and then change the registration: if it fails in the middle, there will be at most one more plan (pressing the miniappId when deleting the mini app will also delete it), and it will not be registered but not scheduled.
        schedule(plan)
        try {
            store.update(appId) { e -> e.copy(feeds = e.feeds + (feedId to old.copy(enabled = true, apps = apps, triggerId = plan.id))) }
        } catch (e: Exception) {
            runCatching { unschedule(plan.id) }
            throw e
        }
        // Open it again (change time, change version): remove the old one
        old.triggerId?.takeIf { it != plan.id }?.let(unschedule)
    }

    fun disable(appId: String, feedId: String) {
        val state = store.entry(appId)?.feeds?.get(feedId)
        val ids = setOfNotNull(state?.triggerId) +
            planned().filter { it.miniappId == appId && it.miniappFeed == feedId }.map { it.id }
        ids.forEach(unschedule)
        if (state != null) updateIfPresent(appId) { e ->
            e.copy(feeds = e.feeds + (feedId to (e.feeds[feedId] ?: state).copy(enabled = false, triggerId = null)))
        }
    }

    fun removeAll(appId: String) {
        val entry = store.entry(appId)
        val ids = entry?.feeds?.values?.mapNotNull { it.triggerId }.orEmpty().toSet() +
            planned().filter { it.miniappId == appId }.map { it.id }
        ids.forEach(unschedule)
        if (entry != null) updateIfPresent(appId) { e ->
            e.copy(feeds = e.feeds.mapValues { (_, s) -> s.copy(enabled = false, triggerId = null) })
        }
    }

    /**
   * Aalign the current version and the plan (after saving the new version, design draft §11.3; after rolling back, §11.4 "Return the data source to that version"): The goals and time of that version are written down in the plan. If you change the version, you must re-write it.。
   * If it is open, close it first and then open it according to the current list (the old plan will not be retained if the type changes); if it is not in the current list, it will only be closed, and the bound applications will be retained. Return i that failed to reopend。
     */
    fun resync(appId: String): List<String> {
        val entry = store.entry(appId) ?: return emptyList()
        val declared = store.manifest(appId).feeds.map { it.id }.toSet()
        return entry.feeds.filterValues { it.enabled }.mapNotNull { (feedId, state) ->
            disable(appId, feedId)
            if (feedId !in declared) return@mapNotNull null
            feedId.takeIf { enable(appId, feedId, state.apps).isFailure }
        }
    }

    /** Forget it if the small application was deleted during this period: the plan has been withdrawn.*/
    private fun updateIfPresent(appId: String, f: (com.wangzan101.mika.core.miniapp.MiniAppEntry) -> com.wangzan101.mika.core.miniapp.MiniAppEntry) {
        try {
            store.update(appId, f)
        } catch (_: NoSuchElementException) {
        }
    }
}
