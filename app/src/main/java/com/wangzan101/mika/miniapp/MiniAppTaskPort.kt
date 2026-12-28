package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.core.miniapp.MiniAppPort
import com.wangzan101.mika.core.miniapp.PageCaller
import com.wangzan101.mika.core.miniapp.SaveOutcome
import com.wangzan101.mika.core.miniapp.SaveRequest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * The small application port used for a task: exactly the same as [base]. In addition, after saving a small application ([SaveOutcome.Saved]), I wrote a batch of small applications.
 *([ActionResult.Wrote]) and then call back [onMark]. On the dialogue page, draw a small application card under the answer of that round, the "Already recorded in <name>·Cancel" line。
 *In the tool results, run does not contain the mini-application number, and the name is checked by [nameOf] by number (read registration, the caller is already in the background thread); the user number cannot be found.。
 *Callback errors are only logged and do not affect the results of the tool.。
 *Press [bound] to identify the mini application bound to the dialogue (the foreground dialogue and its sub-dialogue are considered the same dialogue, see [MiniApps.boundInDesk]). Check whether this group is expanded at the beginning.。
 */
class MiniAppTaskPort(
    private val base: MiniAppPort,
    private val nameOf: (String) -> String?,
    private val onMark: (MiniAppMark) -> Unit,
    private val bound: (String) -> String? = base::boundTo,
) : MiniAppPort by base {
    override fun boundTo(conversationId: String): String? = bound(conversationId)

    override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult =
        base.run(id, action, params, source, allowAsk, page).also { r ->
            if (r is ActionResult.Wrote) mark { MiniAppMark(id, nameOf(id)?.takeIf { it.isNotBlank() } ?: id, r.batch) }
        }

    override suspend fun save(req: SaveRequest): SaveOutcome =
        base.save(req).also { r ->
            if (r is SaveOutcome.Saved) mark { MiniAppMark(r.entry.id, r.entry.name) }
        }

    private inline fun mark(make: () -> MiniAppMark) {
        try {
            onMark(make())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MikaLog.w(TAG, "could not note a mini app result for the chat", e)
        }
    }

    private companion object {
        const val TAG = "MiniAppTaskPort"
    }
}
