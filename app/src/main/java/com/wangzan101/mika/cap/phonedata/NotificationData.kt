package com.wangzan101.mika.cap.phonedata

import android.app.Notification
import android.content.Context
import com.wangzan101.mika.MikaApp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Existing notifications in the notification bar. When the notification access permission is connected, it is obtained directly from the listening service (it has nothing to do with whether the active ability is turned on or not); when it is not connected, it is run by the built-in assistant.
 *`dumpsys notification --noredact` Get the original text. I reported an error when I couldn't get it. notices_read (the record and summary of the past two days accumulated by active ability) is still the same in。
 */
internal class NotificationData(private val context: Context, private val shell: ShellBroker) {
    suspend fun read(args: JsonObject): JsonObject {
        val q = args.s("query")
        val pkg = args.s("key")
        val limit = args.limit(50)
        val active = runCatching { (context.applicationContext as MikaApp).proactive.activeNotifications() }.getOrNull()
        if (active != null) {
            val items = active.asSequence()
                .filter { pkg == null || it.packageName == pkg }
                .map { sbn ->
                    val e = sbn.notification.extras
                    Triple(sbn, e.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                        (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString())
                }
                .filter { (_, t, x) -> q == null || listOfNotNull(t, x).any { it.contains(q, ignoreCase = true) } }
                .sortedByDescending { it.first.postTime }
                .take(limit)
                .map { (sbn, t, x) -> buildJsonObject {
                    put("app", sbn.packageName); put("time", iso(sbn.postTime))
                    t?.let { put("title", it) }; x?.let { put("text", it) }
                    put("ongoing", sbn.isOngoing); put("key", sbn.key)
                } }.toList()
            return okResult { put("source", "listener"); put("count", items.size); put("notifications", JsonArray(items)) }
        }
        val out = shell.run("dumpsys notification --noredact")?.takeIf { it.first == 0 }?.second
            ?: return failResult("notifications_unavailable",
                "Claire has no notification access and the built-in helper is not running. Pull down the notification shade on screen instead.")
        // The format of dumpsys varies from company to company: cut into segments according to NotificationRecord, and only select the package name, title, and text lines.
        val items = out.split("NotificationRecord(").drop(1).mapNotNull { block ->
            val p = Regex("pkg=(\\S+)").find(block)?.groupValues?.get(1) ?: return@mapNotNull null
            val title = Regex("android\\.title=\\S+ \\((.*)\\)").find(block)?.groupValues?.get(1)
            val text = (Regex("android\\.bigText=\\S+ \\((.*)\\)").find(block) ?: Regex("android\\.text=\\S+ \\((.*)\\)").find(block))?.groupValues?.get(1)
            if (pkg != null && p != pkg) return@mapNotNull null
            if (q != null && listOfNotNull(title, text).none { it.contains(q, ignoreCase = true) }) return@mapNotNull null
            buildJsonObject { put("app", p); title?.let { put("title", it) }; text?.let { put("text", it) } }
        }.distinct().take(limit)
        return okResult { put("source", "shell"); put("count", items.size); put("notifications", JsonArray(items)) }
    }
}
