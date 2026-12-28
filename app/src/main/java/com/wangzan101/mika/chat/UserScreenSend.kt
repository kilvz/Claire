package com.wangzan101.mika.chat

import com.wangzan101.mika.core.workspace.runSuspendCatching
import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.widget.Toast
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.screen.user.CapturedScreen
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import com.wangzan101.mika.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The screen captured by the user is sent together with the postscript. The floating capsule is shared with the default digital assistant: first look at the app of this screen and whether it is allowed to be shared, save the conversation to which this sentence is intended.
 * ([conversationId] is retrieved at this time, and the number of the new conversation is determined at this time). After saving, read it again, write a sentence with a screen ([UserScreenMessage]) and give it to [submit]。
 *If it is not allowed to be shared, it will prompt and adjust [onExpired]; if it cannot be saved, it will not be sent. Called in the main thread, [scope] is also called in the main thread。
 */
object UserScreenSend {
    private const val TAG = "MikaUserScreenSend"

    fun send(
        context: Context,
        scope: CoroutineScope,
        shot: CapturedScreen,
        words: String,
        conversationId: () -> String,
        onExpired: () -> Unit,
        submit: (text: String, conversationId: String) -> Unit,
    ) {
        val app = context.applicationContext as MikaApp
        val access = app.appAccess.current()
        if (shot.sourcePackages.any { !access.canShare(it) }) {
            expired(context, onExpired)
            return
        }
        val id = conversationId()
        scope.launch {
            val saved = runSuspendCatching { app.userScreens.save(id, shot) }
                .onFailure { MikaLog.w(TAG, "could not save the screen", it) }.getOrNull() ?: return@launch
            val latest = app.appAccess.current()
            if (shot.sourcePackages.any { !latest.canShare(it) }) {
                expired(context, onExpired)
                return@launch
            }
            submit(UserScreenMessage.compose(saved.id, words), id)
        }
    }

    private fun expired(context: Context, onExpired: () -> Unit) {
        onExpired()
        Toast.makeText(context, tr(R.string.appaccess_share_expired), Toast.LENGTH_SHORT).show()
    }
}
