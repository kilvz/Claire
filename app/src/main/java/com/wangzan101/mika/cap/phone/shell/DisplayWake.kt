package com.wangzan101.mika.cap.phone.shell

import com.wangzan101.mika.diag.MikaLog
import java.lang.reflect.Method

/**
 *Press the screen number to wake up the display group (power group) where a screen is located, and other groups will not move. Two uses method:
 * - Home screen (DEFAULT_DISPLAY): Light up the user's screen before unlocking, see [DeviceUnlockInput.wake]。
 * - Mika's own virtual screen (a group of its own): when the screen is locked or the main screen is turned off, the system puts this group to sleep together, and the InputDispatcher treats it as non-interactive,
 *Injected touches are silently discarded; pressing the screen to report user operations ([DisplayAwake]) cannot wake up the group that has fallen asleep, and waking up without a screen number only lights up the main screen.。
 * Only the virtual screen group is awakened, and the main screen remains dark. See [DisplayAwake.beforeUse]。
 *
 * AOSP is available on IPowerManager starting from Android 16
 * `wakeUpWithDisplayId(long time, int reason, String details, String opPackageName, int displayId)`
 *(Android 13–15 only has the 4-parameter `wakeUp` without screen number, which only wakes up the default group). DEVICE_POWER is required, and the shell has it. There is nothing on the system side when the group is awake. Do。
 * Do not judge by system version, only search by method signature: use it if it is transplanted by the manufacturer; if it is not found or the call fails, it returns falsee。
 */
internal object DisplayWake {
    /** PowerManager.WAKE_REASON_APPLICATION (hidden constant)*/
    const val WAKE_REASON_APPLICATION = 2
    private const val TAG = "MikaShell"

    private val SIGNATURE = arrayOf<Class<*>>(Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        String::class.java, String::class.java, Int::class.javaPrimitiveType!!)

    /** The wake-up method with screen number on IPowerManager; if not (old version, signature changed by the manufacturer), it is null.*/
    fun method(cls: Class<*>): Method? = cls.methods.firstOrNull {
        it.name == "wakeUpWithDisplayId" && it.parameterTypes.contentEquals(SIGNATURE)
    }

    /**
     * 解锁前点亮主屏:先走带屏号的唤醒,但它不抛异常不等于屏亮了(厂商的旧 wakeUp 里可能另有处理,带屏号的这条没接上)。
     * 在 [settleMs] 内按 [mainOn] 看主屏真亮了才算;没亮就照旧走 [legacy](WakeLock 等全局唤醒,屏已亮时无副作用)。
     */
    fun wakeMain(perDisplay: () -> Boolean, mainOn: () -> Boolean, legacy: () -> Boolean,
        sleep: (Long) -> Unit, settleMs: Long = MAIN_SETTLE_MS, pollMs: Long = MAIN_POLL_MS): Boolean {
        if (perDisplay()) {
            var waited = 0L
            while (true) {
                if (mainOn()) return true
                if (waited >= settleMs) break
                sleep(pollMs); waited += pollMs
            }
        }
        return legacy()
    }

    const val MAIN_SETTLE_MS = 400L
    const val MAIN_POLL_MS = 50L

    /** Use [method] to wake up the group where [displayId] is located; true if successful, false if there is no such method or if the call fails (no other wake-up will be returned).*/
    fun wake(power: Any?, method: Method?, opPackageName: String, now: Long, displayId: Int): Boolean {
        if (power == null || method == null) return false
        return try {
            method.invoke(power, now, WAKE_REASON_APPLICATION, "mika:wake", opPackageName, displayId)
            true
        } catch (t: Throwable) {
            MikaLog.w(TAG, "wakeUpWithDisplayId($displayId) failed", t)
            false
        }
    }
}
