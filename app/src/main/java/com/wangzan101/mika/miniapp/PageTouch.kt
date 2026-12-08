package com.wangzan101.mika.miniapp

import android.os.SystemClock
import com.wangzan101.mika.core.miniapp.PageCaller
import java.util.concurrent.atomic.AtomicLong

/**
 *A record of "the user just clicked" on a small application page (Design Draft §6: ask_mika is the assignment when the user is present)。
 *[touched] is only called natively when a real touch, confirmation key, or barrier-free click is received (see MiniAppActivity's PageView). The page script cannot touch or create it.。
 *[takeTouch] Take the click within [WINDOW_MS] and return true: click only releases one dispatch; expired ones are also cleared。
 *The time is in milliseconds since boot ([now]). Changing the system time has no effect.。
 */
class PageTouch(private val now: () -> Long = SystemClock::uptimeMillis) : PageCaller {
    private val last = AtomicLong(NONE)

    fun touched() {
        last.set(now())
    }

    override fun takeTouch(): Boolean {
        val at = last.getAndSet(NONE)
        return at != NONE && now() - at in 0..WINDOW_MS
    }

    companion object {
        /**The dispatch initiated by the page within a short period of time after the click is still considered as the user's click: the click processing of the button is usually adjusted within tens of milliseconds, giving enough margin for slow mobile phones.*/
        const val WINDOW_MS = 2_000L
        private const val NONE = Long.MIN_VALUE
    }
}
