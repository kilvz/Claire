package com.wangzan101.mika.cap.phone.a11y

import android.os.SystemClock
import android.view.Display
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo

/** The main-screen confirm button can also be triggered from system notifications or accessibility nodes, not necessarily through the overlay's touch dispatch. */
internal class SelfInputWindow(private val now: () -> Long) {
    private var active = 0
    private var since = 0L
    private var until = 0L

    @Synchronized fun blocksConfirmation(): Boolean = active > 0 || now() < until

    /** Judged by the down time of the whole touch sequence; even if the up is delayed past the protection window, it must not reach the button. */
    @Synchronized fun blocksTouch(deviceId: Int, downTime: Long): Boolean =
        deviceId <= 0 && downTime >= since && (active > 0 || downTime < until)

    @Synchronized internal fun enter() {
        val start = now()
        if (active == 0 && start >= until) since = start
        active++
    }

    @Synchronized internal fun leave() {
        active--
        until = now() + TAIL_MS
    }

    internal inline fun <T> during(displayId: Int, action: () -> T): T {
        // Operations on the virtual screen must not occupy the user's main-screen confirm button.
        if (displayId != Display.DEFAULT_DISPLAY) return action()
        enter()
        return try {
            action()
        } finally {
            leave()
        }
    }

    companion object {
        const val TAIL_MS = 250L
        val main = SelfInputWindow(SystemClock::uptimeMillis)
    }
}

internal fun MotionEvent.isSelfInput() = SelfInputWindow.main.blocksTouch(deviceId, downTime)

internal fun AccessibilityNodeInfo.injectClick(displayId: Int, action: Int = AccessibilityNodeInfo.ACTION_CLICK): Boolean =
    SelfInputWindow.main.during(displayId) { performAction(action) }
