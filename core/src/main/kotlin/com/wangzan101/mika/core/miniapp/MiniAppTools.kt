package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.model.TokenEstimate
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.observation.Untrusted
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.ArgError
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Concurrency
import com.wangzan101.mika.core.tool.Entry
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.bool
import com.wangzan101.mika.core.tool.fail
import com.wangzan101.mika.core.tool.int
import com.wangzan101.mika.core.tool.obj
import com.wangzan101.mika.core.tool.objArray
import com.wangzan101.mika.core.tool.ok
import com.wangzan101.mika.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

internal object MiniAppGroup {
    val tools: List<AgentTool> = listOf(MiniAppOpen, MiniAppQuery, MiniAppRun, MiniAppUndo, MiniAppSave)
}

/**When reading a file in a package, a maximum of so many tokens can be given, and any excess tokens will be truncated and explained.*/
private const val FILE_MAX_TOKENS = 8_000
/**ForMika intercepts so many words in the opening index and list (Design Draft §10.2).*/
private const val FOR_MIKA_CHARS = 60

private const val ID_DESC = "Mini app id, e.g. ledger-3f9a (from miniapp_open without id)."

/**List all, read business cards, read a file; entry, expand this group after calling.*/
internal object MiniAppOpen : AgentTool {
    override val capability: String get() = MINIAPP
    override val verb = Verb.MiniAppOpen
    override val label = "Open the mini app"
    override val risk = Risk.Read
    override val offScreen = true
    override val concurrency = Concurrency.ParallelSafe
    override val entry = Entry.Opens
    override val def = ToolDef("miniapp_open",
        Prompts.tool("miniapp_open"),
        mapOf(
            "id" to str("$ID_DESC Leave out to list all mini apps."),
            "file" to str("Path of one file in the app to read in full, e.g. ui/index.html or app.json. Needs id."),
        ))

    override fun available(ctx: ToolContext) = ctx[MiniAppCapability.KEY] != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY]!!
        val id = a.str("id", max = 80)
        val file = a.str("file", max = 200)
        if (id == null) {
            if (file != null) throw ArgError("file", "needs id")
            val apps = cap.port.list().also(cap::remember).filter { cap.spec.miniappScope == null || it.id == cap.spec.miniappScope }
            return ok {
                put("count", apps.size)
                put("apps", apps.joinToString("\n", transform = ::line))
                if (apps.isEmpty()) put("note", Feedback["miniapp.none"])
            }
        }
        outOfScope(cap, id)?.let { return it }
        if (file == null) {
            val card = cap.port.card(id) ?: return noApp(id)
            return ok { put("id", id); put("card", foreign(cap, id, card)) }
        }
        val text = cap.port.file(id, file) ?: return if (cap.port.card(id) == null) noApp(id)
        else fail("miniapp_no_file", Feedback.format("miniapp.no_file", "id" to id, "path" to file))
        val shown = clip(text)
        return ok {
            put("id", id)
            put("path", file)
            put("content", foreign(cap, id, shown))
            put("truncated", shown.length < text.length)
            if (shown.length < text.length) put("note", Feedback.format("miniapp.file_truncated", "shown" to shown.length, "total" to text.length))
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = (o["id"] as? JsonPrimitive)?.content

    /**
     *One row for a small application: id · name · forMika (truncated) · number of rows in each table。
     *The mark imported by others, the name and forMika are moved below and marked as untrustworthy (Design Draft §4)。
     */
    private fun line(app: IndexApp): String {
        val forMika = app.forMika.takeIf { it.isNotBlank() }?.let { if (it.length > FOR_MIKA_CHARS) it.takeWhole(FOR_MIKA_CHARS) + "…" else it }
        val tables = app.tables.entries.joinToString(", ") { (t, n) -> "$t $n" }.takeIf { it.isNotEmpty() }
        if (!app.foreign) return listOfNotNull(app.id, app.name, forMika, tables).joinToString(" · ")
        return listOfNotNull(app.id, tables, "imported").joinToString(" · ") + "\n" +
            Untrusted.wrap(listOfNotNull(app.name, forMika).joinToString(" · "), "miniapp:${app.id}")
    }

    /**Small applications written by others will have untrustworthy marks on their business cards and original documents;*/
    private fun foreign(cap: MiniAppCapability, id: String, text: String): String =
        if (cap.foreign(id)) Untrusted.wrap(text, "miniapp:$id") else text

    /**When exceeding [FILE_MAX_TOKENS], cut off the previous segment that can fit (without splitting the proxy pair).*/
    private fun clip(text: String): String {
        val tokens = TokenEstimate.of(text)
        if (tokens <= FILE_MAX_TOKENS) return text
        var cut = (text.length.toLong() * FILE_MAX_TOKENS / tokens).toInt()
        while (cut > 0 && TokenEstimate.of(text.substring(0, cut)) > FILE_MAX_TOKENS) cut = cut * 9 / 10
        if (cut > 0 && text[cut - 1].isHighSurrogate()) cut--
        return text.substring(0, cut)
    }
}

/**Runs a declared query/aggregate action, or a read-only SQL; the result is an untrustworthy compact table.*/
internal object MiniAppQuery : AgentTool {
    override val capability: String get() = MINIAPP
    override val verb = Verb.MiniAppQuery
    override val label = "Check small applications"
    override val risk = Risk.Read
    override val offScreen = true
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("miniapp_query",
        Prompts.tool("miniapp_query"),
        mapOf(
            "id" to str(ID_DESC),
            "action" to str("A declared query or aggregate action. Give action or sql, not both."),
            "sql" to str("One read-only SELECT (or WITH … SELECT) on this app's tables. Give action or sql, not both."),
            "params" to obj("With action: the action's filter parameters. With sql: {\"args\": [values for each ?]}."),
        ), listOf("id"))

    override fun available(ctx: ToolContext) = ctx[MiniAppCapability.KEY] != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY]!!
        val id = a.str("id", max = 80)!!
        val action = a.str("action", max = 40)
        val sql = a.str("sql", max = 4_000)
        if ((action == null) == (sql == null)) throw ArgError("action", "give either action or sql")
        val params = a.obj("params") ?: JsonObject(emptyMap())
        outOfScope(cap, id)?.let { return it }
        if (sql != null) cap.note(id, "raw_sql")
        return when (val r = cap.port.query(id, action, sql, params, forModel = true)) {
            is ActionResult.Rows -> rows(id, r)
            is ActionResult.Rejected -> rejected(id, r)
            else -> error("query returned $r")
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = (o["id"] as? JsonPrimitive)?.content
}

/**Runs a declared action; returns the undo number if written.*/
internal object MiniAppRun : AgentTool {
    override val capability: String get() = MINIAPP
    override val verb = Verb.MiniAppRun
    override val label = "Use small applications"
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val def = ToolDef("miniapp_run",
        Prompts.tool("miniapp_run"),
        mapOf(
            "id" to str(ID_DESC),
            "action" to str("Name of a declared action, as listed in the app's card."),
            "params" to obj("The action's parameters by name, e.g. {\"amount\": 30, \"note\": \"lunch\"}. Money in the main currency unit (12.5)."),
        ), listOf("id", "action"))

    override fun available(ctx: ToolContext) = ctx[MiniAppCapability.KEY] != null && ctx.config.runSpec?.readOnly != true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY]!!
        val id = a.str("id", max = 80)!!
        val action = a.str("action", max = 40)!!
        val params = a.obj("params") ?: JsonObject(emptyMap())
        outOfScope(cap, id)?.let { return it }
        val r = cap.port.run(id, action, params, cap.writer, allowAsk = false)
        if (r is ActionResult.Rejected && r.code == "bad_params") cap.note(id, "rejected_params")
        return outcome(cap, id, r)
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = target(o)
}

/**Cancel a batch according to the cancellation number; the cancellation itself is also a batch.*/
internal object MiniAppUndo : AgentTool {
    override val capability: String get() = MINIAPP
    override val verb = Verb.MiniAppUndo
    override val label = "Undo changes in mini-app"
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val def = ToolDef("miniapp_undo",
        Prompts.tool("miniapp_undo"),
        mapOf(
            "id" to str(ID_DESC),
            "batch" to int("Undo number (batch) returned by the write to undo.", 1),
        ), listOf("id", "batch"))

    override fun available(ctx: ToolContext) = ctx[MiniAppCapability.KEY] != null && ctx.config.runSpec?.readOnly != true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY]!!
        val id = a.str("id", max = 80)!!
        val batch = a.int("batch", 1, Int.MAX_VALUE)!!
        outOfScope(cap, id)?.let { return it }
        return outcome(cap, id, cap.port.undo(id, batch.toLong(), cap.writer))
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = target(o)
}

/**Create a new small application, or save a new version of an existing one (Design Draft §11); the data source is not provided in Run.*/
internal object MiniAppSave : AgentTool {
    override val capability: String get() = MINIAPP
    override val verb = Verb.MiniAppSave
    override val label = "Save applet"
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val def = ToolDef("miniapp_save",
        Prompts.tool("miniapp_save"),
        mapOf(
            "id" to str("Id of the mini app to change. Leave out to create a new one."),
            "baseVersion" to int("The version you opened (from the card); required when changing an app.", 1),
            "manifest" to obj("The whole app.json manifest. Required when creating; when changing, give this or manifestPatch."),
            "manifestPatch" to objArray("JSON Patch ops (add, replace, remove, move) on the opened app.json.", 200),
            "files" to objArray("File changes: {path, content} for a new or rewritten file, {path, edits: [{find, replace, expect}]} for find-and-replace, {path, delete: true}.", 200),
            "note" to str("One line saying what changed, shown in the version list."),
            "confirmDestructive" to bool("true only after the user agreed (via ask_user) to the data loss the previous save reported."),
        ), listOf("note"))

    override fun available(ctx: ToolContext): Boolean {
        val cap = ctx[MiniAppCapability.KEY] ?: return false
        return ctx.config.runSpec?.readOnly != true && cap.spec.miniappScope == null
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[MiniAppCapability.KEY]!!
        //Design Draft §11.3: confirmDestructive only counts when the save of the data to be deleted is rejected and the user answers the question afterwards; if it is brought without asking, it will still be rejected.
        val claimed = a.bool("confirmDestructive", false)
        val agreed = claimed && cap.lossAgreed()
        val req = SaveRequest(
            id = a.str("id", max = 80),
            baseVersion = a.int("baseVersion", 1, Int.MAX_VALUE),
            manifest = a.obj("manifest"),
            manifestPatch = a.arr("manifestPatch"),
            files = a.arr("files")?.let(::fileChanges).orEmpty(),
            note = a.str("note", max = 500)!!,
            confirmDestructive = agreed,
            conversationId = cap.spec.threadId,
        )
        val r = cap.port.save(req)
        //The appearance of the results is the same as MCP's mika_miniapp_save ([MiniAppResults.save]); here we only record the things in this task.
        val result = ToolExecution(MiniAppResults.save(r, cap.port, claimed))
        return when (r) {
            is SaveOutcome.Saved -> result.committing().also {
                cap.named(r.entry.id, r.entry.name, foreign = r.entry.origin != AppOrigin.Own)
                if (agreed) cap.lossSaved()
            }
            is SaveOutcome.NeedsConfirm -> result.also { cap.lossRefused() }
            else -> result
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        target(o) ?: (r.content["id"] as? JsonPrimitive)?.content

    /**Each item of files is read according to [FileChange]; if the field name or type is wrongly written, the number is specified.*/
    private fun fileChanges(arr: JsonArray): List<FileChange> = arr.mapIndexed { i, e ->
        try {
            MiniAppJson.decodeFromJsonElement(FileChange.serializer(), e)
        } catch (x: IllegalArgumentException) {
            //SerializationException is also IllegalArgumentException
            throw ArgError("files", "item $i: " + (x.message?.lineSequence()?.first() ?: "cannot be read"))
        }
    }
}

//---- Shared by several tools ----

/**The data source Run only recognizes its own small application.*/
private fun outOfScope(cap: MiniAppCapability, id: String): ToolExecution? =
    cap.spec.miniappScope?.takeIf { it != id }?.let { scope ->
        fail("miniapp_out_of_scope", Feedback.format("miniapp.out_of_scope", "scope" to scope, "id" to id))
    }

/**The appearance of the written and query results to the model (same appearance as MCP, see [MiniAppResults]).*/
/**Changes are finalized only when they are recorded or revoked into a batch ([ActionResult.Wrote]); reading, rejection, and suspension do not count.*/
private fun outcome(cap: MiniAppCapability, id: String, r: ActionResult): ToolExecution =
    ToolExecution(MiniAppResults.outcome(id, r, { cap.nameOf(id) }, untrusted(id)), committed = r is ActionResult.Wrote)

/**Compact form, including untrustworthy markers with provenance.*/
private fun rows(id: String, r: ActionResult.Rows): ToolExecution = ToolExecution(MiniAppResults.rows(r, null, untrusted(id)))

private fun untrusted(id: String): (String) -> String = { Untrusted.wrap(it, "miniapp:$id") }

private fun noApp(id: String) = ToolExecution(MiniAppResults.noApp(id))

private fun rejected(id: String, r: ActionResult.Rejected): ToolExecution = ToolExecution(MiniAppResults.rejected(id, r))

private fun target(o: JsonObject): String? = (o["id"] as? JsonPrimitive)?.content
