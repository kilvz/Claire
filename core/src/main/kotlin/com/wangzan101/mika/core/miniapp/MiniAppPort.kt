package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 *A small application in the opening index (design draft §10.2): [tables] is the number of rows in each table. When [foreign] is true, it means it was written by someone else (import, directory)。
 */
data class IndexApp(
    val id: String,
    val name: String,
    val forMika: String,
    val tables: Map<String, Int>,
    val usedMs: Long,
    val updatedMs: Long,
    val foreign: Boolean,
)

/**
 *The port cannot do it by itself, it needs to be done by the host (App). The core only recognizes this interface and implements it on the App side; use a fake one in the test。
 */
interface MiniAppHost {
    /**"Pause Mika" is on: ask_mika, ai, and script will not run (Design Draft §13).*/
    fun paused(): Boolean

    /**Can this phone run script actions (sandbox installed, arm64).*/
    fun scriptsAvailable(): Boolean

    /**Assigns [goal] to Mika as a user-present task; returns "Assigned" description.*/
    suspend fun askMika(appId: String, goal: String): String

    /**Adjust the lightweight model once (the main model is not used); return to the original text of the model.*/
    suspend fun ai(appId: String, prompt: String): String

    /**
     *[ai] How long can it last without any progress (sending a request, receiving a reply, streaming data): the read timeout of a request for the model to be used this time (the user can increase the timeout for slow local inference)）
     *Add [AI_QUIET_MARGIN_MS]. The port only intercepts calls that have been silent; calls that are in motion (retrying, changing keys, transferring within a group, streaming words) are not intercepted, so those who could answer the questions before can still be answered.。
     *By default, the default read timeout (120 seconds) of the model request is calculated.。
     */
    fun aiQuietMs(appId: String): Long = DEFAULT_AI_QUIET_MS

    companion object {
        const val AI_QUIET_MARGIN_MS = 30_000L
        const val DEFAULT_AI_QUIET_MS = 120_000L + AI_QUIET_MARGIN_MS
    }

    /**When running [file] in the sandbox workspace of this small application, [input] is the input JSON; the full text of the standard output is returned, and an exception is thrown if it fails.*/
    suspend fun script(appId: String, file: File, input: String): String
}

/**
 *A call initiated by the page via the bridge (Design Draft §8.3). The page script can be adjusted as you like: as soon as it is opened, in a loop, or at a scheduled time.，
 *Therefore, the job assigned to the model is checked by this port to see if the user is actually present (§6: ask_mika is the dispatch job of "user present")。
 */
fun interface PageCaller {
    /**
     *The user has just clicked on this page (the touch, button, and barrier-free click received natively cannot be created by the page script): If so, take it away this time and return true，
     *Only one dispatch will be released on the same click; false will not be returned。
     */
    fun takeTouch(): Boolean
}

/**
 *All callers (model tools, interface bridges, MCPs, data sources) use applet through here。
 *When the mini application cannot be found: the read returns null and the action returns `Rejected("no_app", …)`。
 */
interface MiniAppPort {
    /**All small applications, each item (starting index, list).*/
    fun list(): List<IndexApp>

    /**The "business card" of the mini application ([MiniAppCard]); if there is no such mini application, it is null.*/
    fun card(id: String): String?

    /**The full text of a file in the current version (including app.json); null if not.*/
    fun file(id: String, path: String): String?

    /**
     *Run a declared query/aggregate action ([action]), or a read-only SQL ([sql]), choose one of the two。
     *Maximum 50 rows when [forModel], 1,000 rows otherwise; [ActionResult.Rows.total] is the number of rows without truncation。
     *When using [sql], [params] can only be empty, or `{"args":[…]}` is filled in with `?` in SQL.。
     */
    fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult

    /**
     *Runs a declared action; the source of writing is [source]. ask_mika, ai, script are also done here；
     *When [allowAsk] is false (the caller is Mika) ask_mika is rejected。
     *[page] If it is not null, it means it is initiated by the page (bridge of the interface): ask_mika requires the user to have just clicked on the page (otherwise `needs_gesture`)，
     *ai Only one small application is running at the same time (otherwise `busy`). Other callers give null。
     */
    suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller? = null): ActionResult

    /**Cancel a batch according to the cancellation number.*/
    fun undo(id: String, batch: Long, source: String): ActionResult

    /**
     *The batch of rows [row] in [table] inserted (the latest insertion in the change record, including the undo and put back)；
     *On the interface, press the line "Undo this" and use it to find the undo number. There is no change record (those cleared after more than 30 days, rows brought by migration) or there is no such small application, which is null。
     */
    fun batchOf(id: String, table: String, row: Long): Long?

    /**Create a new or save a new version (Design Draft §11).*/
    suspend fun save(req: SaveRequest): SaveOutcome

    /**The small application that this conversation is bound to; if there are several bound, the most recently created or most recently bound one will be used.*/
    fun boundTo(conversationId: String): String?

    /**The improvement signals that appear in this small application during a task (Design Draft §11.5) are given to the party who drafted the suggestions.*/
    fun signals(id: String, signals: Set<String>)
}
