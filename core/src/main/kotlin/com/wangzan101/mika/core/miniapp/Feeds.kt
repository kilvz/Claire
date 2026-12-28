package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.observation.Untrusted
import com.wangzan101.mika.core.trigger.ConditionNotify
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerSource
import com.wangzan101.mika.core.trigger.nextCalendarAt
import com.wangzan101.mika.core.trigger.normalizedCalendarTimes
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId

/**
 *A data source hit by a notification: [params] is the value obtained by fill plus regular expression; when [complete] is true, all the required parameters of the then action are available。
 *[missing] means that there is no value in the column collected by insert, and there is no default value (both required and optional): when writing ai, it will be filled in by the lightweight model, otherwise it will always be empty when written.。
 */
data class NoticeHit(val feed: FeedDecl, val params: JsonObject, val complete: Boolean, val missing: List<String> = emptyList())

/**
 *Core rules of data sources (design draft §9): Timing and web page conditions become a common plan ([trigger]), which is handled by unattended Run [goal]；
 *The notification selects the data source and takes the parameters according to the package name and regular expression ([matchNotice]). If the regular expression is not taken, the lightweight model is used to extract ([extractPrompt], [parseExtract])。
 *Arrange plans, monitor notifications, and actually write them in the App.。
 */
object Feeds {
    //It is a placeholder mark used when calculating the fixed ending and will not appear in the template.
    private const val MARK = "\u0000"

    /**
     *Start a scheduled or web page conditional data source schedule plan: spell goal with [goal], and the source is recorded as the user (the switch is dialed by the user)，
     *Bring the applet [appId] and data source id. On the plan page "Belongs to <name>", you can check the name by miniappId in the App. It is correct even after changing the name, so the name is not saved here.。
     *
     *Timing: If dailyAt is written, it will be repeated according to the local time of [zone] (weekdays limits the days of the week, empty means every day), otherwise it will be repeated according to the interval of everyMinutes，
     *The first time is after [nowMs] an interval; when both are written, dailyAt prevails (scheduling can only be one repetition)。
     *Web page conditions: Check the condition at everyMinutes interval, and do it every time it is satisfied ([ConditionNotify.EachTimeMet]), each time it is a new value。
     *The notification class is not scheduled, and an IllegalArgumentException is thrown when passed in。
     */
    fun trigger(appId: String, feed: FeedDecl, threadId: String, id: String, nowMs: Long, zone: ZoneId): TriggerDefinition {
        val base = TriggerDefinition(id = id, threadId = threadId, goal = goal(appId, feed), nextAtMs = nowMs,
            source = TriggerSource.User, miniappId = appId, miniappFeed = feed.id)
        feed.on.schedule?.let { s ->
            if (s.dailyAt.isNotEmpty()) {
                val clocks = normalizedCalendarTimes(s.dailyAt)
                val days = s.weekdays.distinct().sorted()
                return base.copy(
                    nextAtMs = nextCalendarAt(clocks, zone.id, days, nowMs),
                    calendarTime = clocks.first(),
                    calendarTimes = clocks.takeIf { it.size > 1 }.orEmpty(),
                    calendarZone = zone.id,
                    calendarDays = days,
                )
            }
            val interval = requireNotNull(s.everyMinutes) { "feed ${feed.id}: schedule needs everyMinutes or dailyAt" } * 60_000L
            return base.copy(nextAtMs = nowMs + interval, intervalMs = interval)
        }
        feed.on.webCheck?.let { w ->
            val interval = w.everyMinutes * 60_000L
            return base.copy(nextAtMs = nowMs + interval, intervalMs = interval, conditionGoal = w.condition,
                notifyWhen = ConditionNotify.EachTimeMet)
        }
        throw IllegalArgumentException("feed ${feed.id}: only schedule and webCheck feeds become plans")
    }

    /**
     *Run with no one present. Goal to be achieved: goal written by the data source plus a fixed ending (`miniapp.feed_goal`)，
     *After it is obtained, it is written by the then action of [appId] adjusted by miniapp_run. If it cannot be obtained, explain the reason and do not write.。
     */
    fun goal(appId: String, feed: FeedDecl): String {
        val own = requireNotNull(feed.goal?.takeIf { it.isNotBlank() }) { "feed ${feed.id} has no goal" }
        return Feedback.format("miniapp.feed_goal", "goal" to own, "id" to appId, "then" to feed.then)
    }

    /**
     *The data source is the goal written by myself: remove the fixed ending added by [goal] (`miniapp.feed_goal`, English, with small application id, not the user's words)；
     *Return as is without this ending. The beginning of the ending is calculated according to the template (the three placeholders are replaced by marks, and the section between the first and second marks is taken). If the template is changed, it will also change.。
     */
    fun ownGoal(text: String): String {
        val ending = Feedback.format("miniapp.feed_goal", "goal" to MARK, "id" to MARK, "then" to MARK)
            .split(MARK).getOrNull(1)?.takeIf { it.isNotBlank() } ?: return text
        return if (ending in text) text.substringBeforeLast(ending) else text
    }

    /**
     *The sentence that the data source Run shows to people in conversations and notifications: If the [goal] of the data source in [manifest] is exactly [text], use its name.；
     *If it cannot be found (the list cannot be read, there is no such item, and the name is blank), use the goal written by itself ([ownGoal]). [text] is null if it is not the target of the data source, and the original text will still be displayed.。
     */
    fun runTitle(appId: String, manifest: MiniAppManifest?, text: String): String? {
        manifest?.feeds?.firstOrNull { f -> runCatching { goal(appId, f) }.getOrNull() == text }
            ?.title?.takeIf { it.isNotBlank() }?.let { return it }
        return ownGoal(text).takeIf { it != text && it.isNotBlank() }
    }

    /**
     *The title of the plan page for people to see: the data source of this plan is your own name ([FeedDecl.title]). The goal saved in the plan is for Run when no one is present.，
     *With the fixed ending and small application ID of `miniapp.feed_goal`, it is not visible to others; the "Belongs to <name>" plan page is also marked。
     *If it is not a data source plan, [manifest] cannot be read, or this data source is no longer in the list (or the name is blank), it will be null, and the caller will still display the goal.。
     */
    fun planTitle(plan: TriggerDefinition, manifest: MiniAppManifest?): String? {
        val feedId = plan.miniappFeed ?: return null
        if (plan.miniappId == null) return null
        return manifest?.feeds?.firstOrNull { it.id == feedId }?.title?.takeIf { it.isNotBlank() }
    }

    /**
     *A notification (package name [pkg], text [text]) hits which notification data sources in [manifest]; only look at the ones with notification，
     *Whether it is enabled or not ([FeedState.enabled]) is screened by the caller first, and it does not matter here.。
     *
     *Package name: User-bound [FeedState.apps] takes priority (apps in the list are binding items and are cleared when exporting). If they are not bound, apps written in the list are used. If both sides are empty, all packages will be counted.。
     *Text: match uses Kotlin regular rules to find the first match (the entire paragraph is not required to match). If there is no match, it is not considered a hit.。
     *Parameters: Put fill (default value and fixed value) first, and then cover it with the value obtained from the regular named group (all strings); groups that do not participate in the matching will not be covered.。
     *Only the columns collected by the then action are taken. Other named groups are only used for positioning (such as the last number of the card number) and do not enter parameters.。
     *[NoticeHit.complete]: All required parameters of the then action are present and not null or blank; [NoticeHit.missing]: Missing columns (see [gaps])。
     */
    fun matchNotice(feeds: List<Pair<FeedDecl, FeedState>>, pkg: String, text: String, manifest: MiniAppManifest): List<NoticeHit> =
        feeds.mapNotNull { (feed, state) ->
            val on = feed.on.notification ?: return@mapNotNull null
            val apps = state.apps.ifEmpty { on.apps }
            if (apps.isNotEmpty() && pkg !in apps) return@mapNotNull null
            //The list check has rejected poorly written regular rules; if it slips in, just treat it as a miss.
            val match = runCatching { Regex(on.match) }.getOrNull()?.find(text) ?: return@mapNotNull null
            val action = manifest.actions[feed.then]
            val accepted = action?.let { acceptedColumns(it, manifest) }.orEmpty().toSet()
            val params = LinkedHashMap<String, JsonElement>(feed.fill)
            //Only the columns collected by the then action are collected: `tail number(?<card>\d{4})`. This type of group that helps positioning is not a parameter. If it is submitted to the action, it will be rejected as an unknown parameter.
            //The group name is scanned out from the original regular text. Names such as `(?<x>` in the character class that are scanned incorrectly cannot be obtained and will be skipped.
            groupNames(on.match).filter { it in accepted }.forEach { name ->
                runCatching { match.groups[name] }.getOrNull()?.let { params[name] = JsonPrimitive(it.value) }
            }
            val required = action?.let { requiredParams(it, manifest) }
            NoticeHit(feed, JsonObject(params), required != null && required.all { present(params[it]) }, action?.let { gaps(it, manifest, params) }.orEmpty())
        }

    /**
     *Tips for lightweight models when regular rules are not taken (`roles/miniapp_extract.md`): List the parameters collected by then action [action], their respective column types, and which ones are required，
     *The notification text [text] is packaged in `<untrusted source="notification">`, and only one JSON object is required to be output.。
     */
    fun extractPrompt(action: ActionDecl, manifest: MiniAppManifest, text: String): String {
        val table = action.table?.let { manifest.tables[it] }
        val required = requiredParams(action, manifest).toSet()
        val fields = acceptedColumns(action, manifest).joinToString("\n") { col ->
            val d = table?.columns?.get(col)
            val type = when {
                d == null -> "text"
                d.type == ColType.enum -> "enum: " + d.values.joinToString(" | ")
                else -> d.type.name
            }
            "- $col${if (col in required) "*" else ""} ($type)"
        }
        return Prompts.fill(Prompts.role("miniapp_extract"), mapOf("fields" to fields, "notice" to Untrusted.wrap(text, "notification")))
    }

    /**The first JSON object in the lightweight model response (possibly wrapped in a description or code block); null otherwise.*/
    fun parseExtract(reply: String): JsonObject? = firstJsonObject(reply)

    /**
     *Use the [extracted] extracted by the lightweight model to fill in the missing parameters of [hit], and recalculate [NoticeHit.complete] and [NoticeHit.missing]: only fill in the ones that are not yet available (or null or blank)，
     *Regularly obtained and fill will not be covered; only the columns collected by the then action will be collected, and the extra keys provided by the model will be discarded (the action will be rejected as unknown parameters)。
     */
    fun fillExtracted(hit: NoticeHit, extracted: JsonObject, manifest: MiniAppManifest): NoticeHit {
        val action = manifest.actions[hit.feed.then] ?: return hit
        val accepted = acceptedColumns(action, manifest).toSet()
        val params = LinkedHashMap<String, JsonElement>(hit.params)
        extracted.forEach { (k, v) -> if (k in accepted && !present(params[k]) && present(v)) params[k] = v }
        return hit.copy(
            params = JsonObject(params),
            complete = requiredParams(action, manifest).all { present(params[it]) },
            missing = gaps(action, manifest, params),
        )
    }

    /**
     *Missing columns: The columns received by insert have no values ​​and no default values. Update does not count (columns not given will not be changed), delete only needs `_id`，
     *Only see these two [NoticeHit.complete]。
     */
    private fun gaps(action: ActionDecl, manifest: MiniAppManifest, params: Map<String, JsonElement>): List<String> {
        if (action.kind != ActionKind.insert) return emptyList()
        val columns = action.table?.let { manifest.tables[it] }?.columns.orEmpty()
        return acceptedColumns(action, manifest).filter { col -> !present(params[col]) && columns[col]?.default == null }
    }

    /**The named group in the regular expression is `(?<name>`; the group name in Java can only be alphanumeric characters starting with a letter. `\(` preceded by a backslash is a literal bracket and does not count.*/
    internal fun groupNames(pattern: String): List<String> = GROUP_NAME.findAll(pattern).map { it.groupValues[1] }.distinct().toList()

    private val GROUP_NAME = Regex("(?<!\\\\)\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>")

    /**Which columns are included in the write action: insert and update are params (columns of the entire table when not written), and delete does not include columns.*/
    internal fun acceptedColumns(action: ActionDecl, manifest: MiniAppManifest): List<String> = when (action.kind) {
        ActionKind.insert, ActionKind.update ->
            action.params ?: action.table?.let { manifest.tables[it] }?.columns?.keys?.toList().orEmpty()
        else -> emptyList()
    }

    /**
     *The parameters that will be rejected if not given are consistent with the action engine: insert is a required column in the table and has no default value, update and delete require `_id`；
     *Other types of write actions are not accessible to the data source. There is no。
     */
    internal fun requiredParams(action: ActionDecl, manifest: MiniAppManifest): List<String> = when (action.kind) {
        ActionKind.insert -> action.table?.let { manifest.tables[it] }?.columns.orEmpty()
            .filter { (_, d) -> d.required && d.default == null }.keys.toList()
        ActionKind.update, ActionKind.delete -> listOf("_id")
        else -> emptyList()
    }

    internal fun present(v: JsonElement?): Boolean = when (v) {
        null, JsonNull -> false
        is JsonPrimitive -> !v.isString || v.content.isNotBlank()
        else -> true
    }
}
