package com.wangzan101.mika.cap.phone.display

import com.wangzan101.mika.core.run.ManualControl
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

/**
 * Input port for the virtual screen mini window in conversation: user taps / swipes / streams touches on the preview image, converted to virtual screen logical coordinates and injected.
 * [fx] / [fy] are 0..1 coordinates relative to the preview image (top-left 0,0, bottom-right 1,1); implementations convert them using the virtual display's current logical width and height.
 * Mutually exclusive with automatic task operation via [ManualControl]; injects only after takeover enters [ManualControl.State.Manual].
 */
interface PipInput {
    /** Current manual control state at runtime; screen input is only allowed after entering [ManualControl.State.Manual]. */
    val controlState: StateFlow<ManualControl.State>
    /** Recorded when a gesture starts; after handback or resize, stale queued touches are rejected. */
    val controlVersion: Long

    /** Request takeover of virtual screen control (enters [ManualControl.State.Manual] after draining current atomic screen actions). */
    suspend fun beginControl(session: ManualControl.Session): Boolean

    /** User taps "Continue Claire", handing back control and resuming the task. */
    fun endControl(): Deferred<Unit>

    /** Cancel the mini window's takeover request or hand back the control acquired this time, keeping the task's pending confirmation steps. */
    fun releaseControl(session: ManualControl.Session)

    /** Tap once at (fx, fy) on the preview image. */
    suspend fun tap(version: Long, fx: Float, fy: Float)

    /** One finger swipes along [points] (0..1 coordinates), taking about [durationMs] milliseconds from press to lift; at least two points. */
    suspend fun swipe(version: Long, points: List<Pair<Float, Float>>, durationMs: Long)

    /** Press the back button once on the virtual display. */
    suspend fun back(version: Long)

    /**
     * Inject one single-finger or multi-finger touch event in real-time streaming ([action] is a combination of [android.view.MotionEvent] action mask and pointer index,
     * [normXs]/[normYs] are 0..1 normalized coordinates relative to the screen).
     * Returning false means the underlying layer does not support real-time streaming injection (e.g. an old assistant process) or there is currently no control; the caller falls back or ignores automatically.
     */
    suspend fun injectTouch(
        version: Long,
        action: Int,
        downTime: Long,
        eventTime: Long,
        pointerIds: IntArray,
        normXs: FloatArray,
        normYs: FloatArray,
    ): Boolean

    /** On gesture interruption, only clean up the touches left by the same press. */
    suspend fun cancelTouch(version: Long, downTime: Long)

    /** UI enters or leaves interactive touch state, letting the underlying layer dynamically switch high-frame-rate HD preview (720p@30fps ↔ background power-saving mode). */
    fun onInteractiveChanged(interactive: Boolean)
}
