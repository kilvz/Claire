package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneOffset
import java.util.regex.PatternSyntaxException

/**
 *Check list item by item: Each item returned is an English sentence, starting with the path to the error (such as `actions.add.table: no table "entry"`)，
 *Directly view the model and import interface for creating small applications. An empty list is passed。
 */
object ManifestCheck {
    /**Name rules common to table names, column names, action names, and data source ids.*/
    private val NAME = Regex("^[a-z][a-z0-9_]{0,39}$")
    private val HH_MM = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
    private val FILTER_OPS = setOf("=", "!=", "<", "<=", ">", ">=", "like")
    private const val FILTER_FORM = "expected \"<column> <op>\" with op one of = != < <= > >= like"

    /**Columns automatically added to each table at runtime can be referenced in actions.*/
    private val INTERNAL_COLUMNS = setOf("_id", "_created", "_updated", "_source")
    private val WRITE_KINDS = setOf(ActionKind.insert, ActionKind.update, ActionKind.delete)
    private val TABLE_KINDS = WRITE_KINDS + setOf(ActionKind.query, ActionKind.aggregate)

    /**These action types must first declare the corresponding capabilities in uses.*/
    internal val KIND_USES = mapOf(ActionKind.ai to "ai", ActionKind.ask_mika to "task", ActionKind.script to "script")
    private const val MIN_EVERY_MINUTES = 15
    private const val MAX_LIMIT = 1000

    /**[files] is the file path in this version of the package (relative to the version directory), used to check whether the ui and scripts are present.*/
    fun issues(m: MiniAppManifest, files: Set<String>): List<String> = buildList {
        if (m.schema != 1) add("schema: unsupported ${m.schema}")
        if (m.name.isBlank()) add("name: empty")
        if (m.lib != 1) add("lib: unsupported ${m.lib}")
        m.uses.filter { it !in KNOWN_USES }.forEach { add("uses: unknown \"$it\"") }
        if (m.ui !in files) add("ui: missing ${m.ui}")
        m.tables.forEach { (name, table) -> checkTable(m, name, table) }
        m.actions.forEach { (name, action) -> checkAction(m, name, action, files) }
        val seen = mutableSetOf<String>()
        m.feeds.forEach { feed ->
            checkFeed(m, feed)
            if (!seen.add(feed.id)) add("feeds.${feed.id}.id: duplicate")
        }
    }

    private fun MutableList<String>.checkTable(m: MiniAppManifest, name: String, table: TableDecl) {
        val at = "tables.$name"
        if (!NAME.matches(name)) add("$at: bad name")
        if (table.columns.isEmpty()) add("$at.columns: no columns")
        table.columns.forEach { (col, decl) ->
            val c = "$at.columns.$col"
            if (!NAME.matches(col)) add("$c: bad name")
            if (decl.type == ColType.ref) when {
                decl.ref == null -> add("$c.ref: required for ref")
                decl.ref !in m.tables -> add("$c.ref: no table \"${decl.ref}\"")
            }
            if (decl.type == ColType.enum) {
                if (decl.values.isEmpty()) add("$c.values: enum needs values")
                else if (decl.default != null && (decl.default as? JsonPrimitive)?.takeIf { it.isString }?.content !in decl.values) {
                    add("$c.default: not one of values")
                }
            }
        }
    }

    private fun MutableList<String>.checkAction(m: MiniAppManifest, name: String, a: ActionDecl, files: Set<String>) {
        val at = "actions.$name"
        if (!NAME.matches(name)) add("$at: bad name")
        KIND_USES[a.kind]?.let { use -> if (use !in m.uses) add("$at.kind: needs uses \"$use\"") }
        if (a.kind in TABLE_KINDS) {
            val table = a.table?.let { m.tables[it] }
            when {
                a.table == null -> add("$at.table: required for ${a.kind}")
                table == null -> add("$at.table: no table \"${a.table}\"")
                else -> checkColumns(at, a, table.columns.keys + INTERNAL_COLUMNS)
            }
        }
        // insert params omit a required column with no default: the engine rejects it as required when absent and as an unknown param when given, so this action can never write
        if (a.kind == ActionKind.insert && a.params != null) {
            a.table?.let { m.tables[it] }?.columns.orEmpty().filter { (col, d) -> d.required && d.default == null && col !in a.params }
                .keys.forEach { add("$at.params: required column \"$it\" has no default and is not a param") }
        }
        if (a.limit != null && a.limit !in 1..MAX_LIMIT) add("$at.limit: must be 1..$MAX_LIMIT")
        if (a.kind == ActionKind.ask_mika && a.goal.isNullOrBlank()) add("$at.goal: required for ask_mika")
        if (a.kind == ActionKind.ai && a.prompt.isNullOrBlank()) add("$at.prompt: required for ai")
        //The template can only reference the parameters of this call (design draft §7.1): all references must be written into params
        listOfNotNull(a.goal?.takeIf { a.kind == ActionKind.ask_mika }?.let { "goal" to it }, a.prompt?.takeIf { a.kind == ActionKind.ai }?.let { "prompt" to it })
            .forEach { (field, template) ->
                templateParams(template).filter { it !in a.params.orEmpty() }
                    .forEach { add("$at.$field: placeholder {{$it}} is not a declared param of $name") }
            }
        a.then?.let { writeActionIssue(m, it) }?.let { add("$at.then: $it") }
        if (a.kind == ActionKind.script) when {
            a.file == null -> add("$at.file: required for script")
            a.file !in files -> add("$at.file: missing ${a.file}")
        }
        a.writes.filter { writeActionIssue(m, it) != null }.forEach { add("$at.writes: \"$it\" is not a write action") }
    }

    /**The columns referenced in the action must be in the table (including internal columns); the value of filters is the "column comparison operator".*/
    private fun MutableList<String>.checkColumns(at: String, a: ActionDecl, known: Set<String>) {
        fun refs(field: String, cols: List<String>) = cols.filter { it !in known }.forEach { add("$at.$field: no column \"$it\"") }
        refs("params", a.params.orEmpty())
        a.filters.forEach { (param, expr) ->
            val parts = expr.trim().split(Regex("\\s+"))
            when {
                parts.size != 2 || parts[1] !in FILTER_OPS -> add("$at.filters.$param: $FILTER_FORM")
                parts[0] !in known -> add("$at.filters.$param: no column \"${parts[0]}\"")
            }
        }
        a.orderBy?.let { order ->
            val parts = order.trim().split(Regex("\\s+"))
            when {
                parts.size !in 1..2 || (parts.size == 2 && parts[1] !in setOf("asc", "desc")) -> add("$at.orderBy: expected \"<column> [asc|desc]\"")
                parts[0] !in known -> add("$at.orderBy: no column \"${parts[0]}\"")
            }
        }
        refs("groupBy", a.groupBy)
        refs("sum", a.sum)
        refs("avg", a.avg)
        refs("min", a.min)
        refs("max", a.max)
    }

    /**Specify the reason if [name] is not a write action, or null if it is.*/
    private fun writeActionIssue(m: MiniAppManifest, name: String): String? {
        val target = m.actions[name] ?: return "no action \"$name\""
        return if (target.kind in WRITE_KINDS) null else "not a write action"
    }

    private fun MutableList<String>.checkFeed(m: MiniAppManifest, f: FeedDecl) {
        val at = "feeds.${f.id}"
        if (!NAME.matches(f.id)) add("$at.id: bad name")
        val on = f.on
        val kinds = listOfNotNull(on.schedule?.let { "schedule" }, on.webCheck?.let { "webCheck" }, on.notification?.let { "notification" })
        if (kinds.size != 1) add("$at.on: needs exactly one of schedule, webCheck, notification")
        on.schedule?.let { s ->
            val p = "$at.on.schedule"
            if (s.everyMinutes == null && s.dailyAt.isEmpty()) add("$p: needs everyMinutes or dailyAt")
            if (s.everyMinutes != null && s.everyMinutes < MIN_EVERY_MINUTES) add("$p.everyMinutes: must be at least $MIN_EVERY_MINUTES")
            s.dailyAt.filter { !HH_MM.matches(it) }.forEach { add("$p.dailyAt: \"$it\" is not HH:mm") }
            s.weekdays.filter { it !in 1..7 }.forEach { add("$p.weekdays: $it is not 1..7") }
        }
        on.webCheck?.let { w ->
            if (w.everyMinutes < MIN_EVERY_MINUTES) add("$at.on.webCheck.everyMinutes: must be at least $MIN_EVERY_MINUTES")
        }
        on.notification?.let { n ->
            try { Regex(n.match) } catch (_: PatternSyntaxException) { add("$at.on.notification.match: bad regex") }
        }
        //Timing and web page conditions are obtained by Run without anyone present. You have to tell it what to do.
        kinds.filter { it != "notification" }.forEach { if (f.goal.isNullOrBlank()) add("$at.goal: required for $it") }
        val issue = writeActionIssue(m, f.then)
        if (issue != null) add("$at.then: $issue")
        else m.actions.getValue(f.then).let { then ->
            val groups = on.notification?.let { Feeds.groupNames(it.match).toSet() }
            val accepted = if (groups != null) Feeds.acceptedColumns(then, m).toSet() else emptySet()
            then.table?.let { m.tables[it] }?.let { table ->
                f.fill.forEach { (key, value) ->
                    val keyIssue = fillIssue(f.then, then, table, key)
                    if (keyIssue != null) {
                        add("$at.fill: $keyIssue")
                    } else if (groups != null && key !in groups && !(f.ai && key in accepted && !Feeds.present(value))) {
                        // Only check values no other source can cover; whether a named group participates in matching is left to the actual notification
                        fillValueIssue(table, key, value)?.let { add("$at.fill: $it") }
                    }
                }
            }
            if (groups != null) requiredParamIssues(m, f, then, accepted, groups).forEach { add("$at.fill: $it") }
        }
        if (f.ai && "ai" !in m.uses) add("$at.ai: needs uses \"ai\"")
    }

    /**
     * When a notification feed [f] matches, params have only three sources, matching [Feeds.matchNotice] and [Feeds.fillExtracted]: written by fill;
     * captured by a regex named group and accepted by the then action; filled by the lightweight model when ai is on and accepted by the action. Required params of the then action ([Feeds.requiredParams]:
     * insert columns that are required with no default, `_id` for update and delete) that no source provides can never be written on any match and leave no trace, so point them out at save time.
     * Scheduled and web-condition ones are handled by Claire, which supplies the params itself and does not go through here.
     */
    private fun requiredParamIssues(
        m: MiniAppManifest, f: FeedDecl, then: ActionDecl, accepted: Set<String>, groups: Set<String>,
    ): List<String> {
        // When the action itself does not accept an insert required column, no param source can write it; already reported in actions.*.params, so not repeated here
        return Feeds.requiredParams(then, m)
            .filter { p -> p !in f.fill && (if (p in accepted) p !in groups && !f.ai else then.kind != ActionKind.insert) }
            .map { p ->
                // The row update/delete targets can only be fixed in fill: don't lead users to make up an _id; to record each notification, use insert
                if (p == "_id") "${then.kind} action \"${f.then}\" needs \"_id\" in fill: a notification can only " +
                    "${then.kind} one fixed row; to record each notification, use an insert action"
                else "required param \"$p\" of ${f.then} has no source: put it in fill, " +
                    "capture it with a named group (?<$p>…) in match, or set \"ai\": true"
            }
    }

    /**
     * Whether fill key [key] is rejected when handed to write action [then] (name [name]), matching the action engine's param rules:
     * _id is accepted only by update and delete; other internal columns are filled by the engine; the rest must be columns the action accepts (params for insert and update, all table columns when omitted; delete accepts no columns). null means OK.
     */
    private fun fillIssue(name: String, then: ActionDecl, table: TableDecl, key: String): String? = when {
        key == "_id" && then.kind != ActionKind.insert -> null
        key in INTERNAL_COLUMNS -> "\"$key\" is filled in automatically"
        key !in table.columns -> "no column \"$key\""
        then.kind == ActionKind.delete || key !in (then.params ?: table.columns.keys) -> "\"$key\" is not a param of $name"
        else -> null
    }

    /** Reuses the write column value conversion. Validation only checks convertibility; "now" and "today" still take the actual write time. */
    private fun fillValueIssue(table: TableDecl, key: String, value: JsonElement): String? {
        if (key == "_id") {
            // Row id parameters for update and delete differ from regular ref columns: only JSON integers are accepted
            val id = (value as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()
            return if (id == null) "_id: expected an integer row id" else null
        }
        val column = table.columns.getValue(key)
        return try {
            Values.toDb(key, column, value, 0L, ZoneOffset.UTC).exceptionOrNull()?.let { it.message ?: "$key: bad value" }
        } catch (_: ArithmeticException) {
            // Extreme times or amounts may overflow when converted to the units used in the database
            "$key: bad value"
        }
    }
}
