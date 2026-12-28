package com.wangzan101.mika.core.screen.uistate

import com.wangzan101.mika.core.prompt.Feedback

/**
 * When a key press in an action is denied by the system for lacking injection permission (see [com.wangzan101.mika.core.device.shell.KeyInjection]), rewrite the result for the model:
 * Failed ones are replaced with error code [REASON], making clear the system denied it and retrying is useless; successful ones (done another way) get a reminder appended.
 * [fix] is the fix for the user (naming that switch by vendor, localized text), appended as-is for the model to relay to the user.
 */
object KeyInjectDenied {
    const val REASON = "key_inject_denied"

    fun annotate(r: ActionResult, fix: String?): ActionResult = when (r) {
        is ActionResult.Failed ->
            if (r.reason == "ref_expired") r
            else ActionResult.Failed(REASON, listOfNotNull(fix, r.hint).joinToString(" ").ifEmpty { null })
        is ActionResult.Ok -> r.copy(hint = listOfNotNull(r.hint, Feedback["key_inject_denied"], fix).joinToString(" "))
    }
}
