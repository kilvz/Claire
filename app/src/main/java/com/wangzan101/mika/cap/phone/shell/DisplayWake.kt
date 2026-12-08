package com.wangzan101.mika.cap.phone.shell

import android.util.Log
import java.lang.reflect.Method

/**
 * 按屏号唤醒一块屏所在的显示组(power group),别的组不动。两种用法:
 * - 主屏(DEFAULT_DISPLAY):解锁前点亮用户的屏,见 [DeviceUnlockInput.wake]。
 * - Mika 自己的虚拟屏(自成一组):锁屏、主屏灭时系统把这组一起放睡,InputDispatcher 把它当 non-interactive,
 *   注入的触摸被静默丢掉;按屏报用户操作([DisplayAwake])唤不醒已经睡下的组,不带屏号的唤醒只点亮主屏。
 *   只唤醒虚拟屏这一组,主屏保持黑着。见 [DisplayAwake.beforeUse]。
 *
 * AOSP 从安卓 16 起在 IPowerManager 上有
 * `wakeUpWithDisplayId(long time, int reason, String details, String opPackageName, int displayId)`
 * (安卓 13–15 只有不带屏号的 4 参 `wakeUp`,它只唤醒默认组),要 DEVICE_POWER,shell 有。组已经醒着时系统那边什么都不做。
 * 不按系统版本判断,只按方法签名找:厂商移植了就用;找不到、调用失败返回 false。
 */
internal object DisplayWake {
    /** PowerManager.WAKE_REASON_APPLICATION(隐藏常量) */
    const val WAKE_REASON_APPLICATION = 2
    private const val TAG = "MikaShell"

    private val SIGNATURE = arrayOf<Class<*>>(Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        String::class.java, String::class.java, Int::class.javaPrimitiveType!!)

    /** IPowerManager 上带屏号的唤醒方法;没有(旧版本、厂商改过签名)为 null。 */
    fun method(cls: Class<*>): Method? = cls.methods.firstOrNull {
        it.name == "wakeUpWithDisplayId" && it.parameterTypes.contentEquals(SIGNATURE)
    }

    /** 用 [method] 唤醒 [displayId] 所在的组;成功 true,没有这个方法或调用失败 false(不退回别的唤醒)。 */
    fun wake(power: Any?, method: Method?, opPackageName: String, now: Long, displayId: Int): Boolean {
        if (power == null || method == null) return false
        return try {
            method.invoke(power, now, WAKE_REASON_APPLICATION, "mika:wake", opPackageName, displayId)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "wakeUpWithDisplayId($displayId) failed", t)
            false
        }
    }
}
