package com.wangzan101.mika.cap.phone.shell

import java.lang.reflect.Method

/**
 *Keep Claire's virtual screen on. Screens created with OWN_DISPLAY_GROUP (trusted screens starting from Android 13) form a display group of their own and have their own screen settings.;
 *The injected input does not count as a user operation, and if left alone, the screen will go to sleep when the screen time is up: the screen will no longer be combined, the screenshot will not change, and there will be no reflection on clicks. Should。
 *When the screen is on, it reports a user operation every [PERIOD_MS] (much shorter than the shortest screen-off time allowed by the system). When the screen is released,stop。
 *[poke] If the report cannot be reported (the system does not have an interface for reporting on the screen), do not try again, the screen will remain as usual. Use。
 *
 *When the screen is locked or the home screen is turned off, the system will put this group to sleep and report that the user cannot wake it up due to user operations, and the injected touches will be discarded (#1058).:
 * In each round, press the screen number first to wake up only this group ([wake], see [DisplayWake]; the system does nothing when the group is awake). Before injecting or starting up this screen,
 *[beforeUse]: Wake up the first time you use the home screen after it goes off and wait for it to recover [SETTLE_MS]. Home screen stays black。
 *When the system does not have an interface to wake up according to the screen number, [wake] returns false and remains as is. If not used, the global wake-up call that will light up the main screen will be used. wake。
 */
internal class DisplayAwake(
    /** Reports one user activity on behalf of this display; returns false when it cannot be reported. */
    private val poke: (Int) -> Boolean,
    /** Runs it once immediately and then every [PERIOD_MS]; returns a way to stop it. */
    private val repeat: (Runnable) -> () -> Unit,
    /** Only wake up the group where this screen is located; if there is no such way, return false.*/
    private val wake: (Int) -> Boolean = { false },
    /** Whether the main screen (DEFAULT_DISPLAY) is on, see [com.wangzan101.mika.device.MainScreen].*/
    private val mainOn: () -> Boolean = { true },
    private val now: () -> Long = { 0L },
    private val pause: (Long) -> Unit = {},
) {
    private val running = HashMap<Int, () -> Unit>()
    /** The time when each screen is first awakened after the main screen goes off; it is cleared when the main screen lights up. Same lock as [running].*/
    private val woken = HashMap<Int, Long>()
    @Volatile private var unavailable = false

    fun start(displayId: Int) {
        if (unavailable) return
        val cancel = repeat(Runnable {
            if (!mainOn()) wakeGroup(displayId) else synchronized(running) { woken.clear() }
            if (!poke(displayId)) giveUp()
        })
        synchronized(running) { running.put(displayId, cancel) }?.invoke()
        // If the very first report fails, giveUp may run before registration completes: stop once more
        if (unavailable) stopAll()
    }

    /** Inject input into [displayId] and call it before starting the App. It’s not that the screens that are being kept alive (the main screen, other people’s screens, and screens that are not in a group) do nothing.*/
    fun beforeUse(displayId: Int) {
        if (displayId <= DEFAULT_DISPLAY || synchronized(running) { displayId !in running }) return
        if (mainOn()) { synchronized(running) { woken.clear() }; return }
        val at = synchronized(running) { woken[displayId] } ?: (if (wakeGroup(displayId)) now() else return)
        val left = at + SETTLE_MS - now()
        if (left > 0) pause(left)
    }

    private fun wakeGroup(displayId: Int): Boolean {
        if (!wake(displayId)) return false
        val t = now()
        synchronized(running) { if (displayId in running) woken.putIfAbsent(displayId, t) }
        return true
    }

    fun stop(displayId: Int) {
        synchronized(running) { woken.remove(displayId); running.remove(displayId) }?.invoke()
    }

    fun stopAll() {
        synchronized(running) { woken.clear(); running.values.toList().also { running.clear() } }.forEach { it() }
    }

    private fun giveUp() {
        unavailable = true
        stopAll()
    }

    companion object {
        const val PERIOD_MS = 4_000L
        /** The time it takes for this set of screens to resume receiving input after waking up (issue measured 300–450 ms).*/
        const val SETTLE_MS = 500L
        private const val DEFAULT_DISPLAY = 0
        // PowerManager.USER_ACTIVITY_EVENT_TOUCH
        const val EVENT_TOUCH = 2
        // Display.DEFAULT_DISPLAY_GROUP (hidden constant)
        private const val DEFAULT_DISPLAY_GROUP = 0

        /**
         * Whether to report on behalf of this display: only when it really forms a group of its own. Reporting to
         * the default group (the one holding the user's main screen) would keep the user's main screen awake too.
         * [groupId] is null when it cannot be read; in that case the decision uses whether [ownGroupFlag] was
         * passed when the display was created.
         */
        fun needed(flags: Int, ownGroupFlag: Int, groupId: Int?): Boolean =
            flags and ownGroupFlag != 0 && groupId != DEFAULT_DISPLAY_GROUP

        /**
         * The per-display user activity overload in IPowerManager, `userActivity(int displayId, long time, int event, int flags)`
         * (since Android 12); null when only the old overload without a display id exists: it reports to the
         * default group and would keep the user's main screen awake, so it is not used.
         */
        fun userActivityMethod(cls: Class<*>): Method? = cls.methods.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.contentEquals(PER_DISPLAY)
        }

        private val PER_DISPLAY = arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    }
}
