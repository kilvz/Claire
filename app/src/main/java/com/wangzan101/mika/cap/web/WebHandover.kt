package com.wangzan101.mika.cap.web

import com.wangzan101.mika.core.tool.HandoverActivity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Web takeover: moves **the same** WebView out of the background host into [WebTakeoverPage] on the main screen for the user to operate, and puts it back when done.
 * Page state (forms, scrolling, one-time tokens in a login flow) is preserved as-is. At most one takeover at a time in the process.
 *
 * Task takeover ([show]): buttons on the screen go through [Session.onAction] to the task service (handled / I finished it myself / cancel task / put aside for now on back key);
 * On hand-back the takeover state machine calls [end], gets the input count and page title from the takeover, and puts the view back into [Session.home].
 * On hand-back, record only if the page visibly shows signed-in ([LoginProbe]); otherwise don't (the user may have only handled a captcha).
 */
object WebHandover {
    enum class Action { HandBack, FinishedMyself, Cancel, PutAside }

    /** One takeover. [message] is a one-line note for the user (includes payment info when present). */
    class Session internal constructor(
        val tab: WebTab,
        val home: WebHost,
        val reason: String,
        val message: String?,
        val waitKey: Int,
        val onAction: (Action) -> Unit,
    ) {
        /** Number of touches and key presses the user made on the page in the takeover UI. */
        @Volatile var inputs: Int = 0
            internal set

        /** Page URL and title recorded by the takeover UI on the main thread at any time: at the end it may be on another thread, where WebView cannot be read. */
        @Volatile var url: String? = null
            internal set
        @Volatile var title: String? = null
            internal set
    }

    private val main = Handler(Looper.getMainLooper())
    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session.asStateFlow()

    /**
     * Task takeover: open the takeover UI and move the tab over. Returns false when a takeover is already in progress, or the tab does not belong to [taskId], or is no longer usable.
     * [currentKey] supplies the task's current wait key: if it has already changed by the time the button is pressed (that wait is over), nothing happens.
     */
    fun show(
        context: Context, tab: WebTab, home: WebHost, reason: String, message: String?, waitKey: Int, taskId: String,
        onAction: (Action) -> Unit,
        currentKey: (() -> Int?)? = null,
    ): Boolean {
        if (_session.value != null || tab.crashed || tab.destroyed || home.closed || tab.ownerTaskId != taskId) return false
        val guarded: (Action) -> Unit = { a ->
            val now = currentKey?.invoke()
            // "Cancel task" counts no matter which wait it is
            if (a != Action.Cancel && currentKey != null && now != waitKey) android.util.Log.i("MikaWebHandover", "ignored $a for a past wait ($waitKey, now $now)")
            else onAction(a)
        }
        _session.value = Session(tab, home, reason, message, waitKey, guarded)
        context.startActivity(WebTakeoverPage.intent(context))
        return true
    }

    /**
     * End this takeover: close the UI and put the view back into the background host. Returns the input count and page title from the takeover;
     * null when no takeover is in progress. With [loggedIn] (the user handed back), once the view is back, take a look at the page and record it in [registry] only if it visibly shows signed-in. Callable from any thread.
     */
    fun end(loggedIn: Boolean = false, registry: SiteRegistry? = null, tab: WebTab? = null): HandoverActivity? {
        val s = _session.value ?: return null
        // If [tab] is given, end only that tab's takeover (with parallel tasks, the others are left alone); each takeover ends only once
        if (tab != null && s.tab !== tab) return null
        if (!_session.compareAndSet(s, null)) return null
        main.post {
            restore(s)
            if (loggedIn && registry != null) LoginProbe.probe(s.tab) { host, state ->
                if (state == LoginState.SignedIn) registry.markLoggedIn(host)
                else android.util.Log.i("MikaWebHandover", "takeover on $host handed back; sign-in not confirmed ($state), not recorded")
            }
        }
        return HandoverActivity(s.inputs, s.title?.takeIf { it.isNotBlank() }, s.url?.takeIf { it.isNotBlank() })
    }

    /** Put the view back into the background host. */
    internal fun restore(s: Session) {
        if (s.tab.destroyed) return
        val home = s.home
        // The tab crashed or the host is already closed (the task has ended): do not attach it back, leave it for the tab pool to clean up
        if (s.tab.crashed || home.closed) {
            (s.tab.view.parent as? android.view.ViewGroup)?.removeView(s.tab.view)
            return
        }
        home.attach(s.tab)
    }
}
