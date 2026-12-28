package com.wangzan101.mika.task.ui

import com.wangzan101.mika.settings.DeviceAccessConfig

/** Battery policy the system gives Claire. When restricted, alarms and foreground services may both be blocked, and a plan may not run when due. */
internal enum class PlanBatteryPolicy { Restricted, Managed, Unrestricted, Unknown }

/**
 * Whether phone steps in a scheduled task can unlock by themselves while the screen is locked (the mechanism from #852: unlocking is allowed when either the scheduled task's local or remote switch is on,
 * with the local switch taking priority; when neither is on, phone steps wait for the user to unlock).
 */
internal enum class PlanUnlockReadiness {
    /** The switch is on; when a lock screen password is set, credentials are also stored. */
    Ready,
    /** The switch is on, but a lock screen password is set without stored credentials: unlocking will fail when due and fall back to waiting for the user to unlock. */
    NeedsCredential,
    /** Disabled after the last unlock failure; the user must re-verify credentials. */
    Blocked,
    /**The system does not support entering credentials on the lock screen (Android 13 or below) and the phone has a lock screen password: it cannot run automatically when the screen is locked, and the phone steps must wait for the user to unlock it.*/
    Unsupported,
    /**Neither switch is turned on: the mobile phone step is waiting for the user to unlock it, and the reminder, web page, and sandbox steps are not affected.*/
    Off,
}

/** The three conditions for whether a plan can run on time with the screen off. Reads the system and settings only and changes nothing. */
internal data class ScreenOffReadiness(
    val exactAlarm: Boolean,
    val battery: PlanBatteryPolicy,
    val unlock: PlanUnlockReadiness,
    val virtualDisplayWhileLocked: Boolean,
) {
    /** 要用户去处理的几项:精确闹钟没开、电池受限、解锁要补凭据或被停用。用户自己没开解锁、系统不支持的不算。 */
    val pending: Int get() = listOf(
        !exactAlarm,
        battery == PlanBatteryPolicy.Restricted,
        // 与 TaskGate 一致:在虚拟屏上办时不尝试解锁实体屏。
        !virtualDisplayWhileLocked && (unlock == PlanUnlockReadiness.NeedsCredential || unlock == PlanUnlockReadiness.Blocked),
    ).count { it }
}

/**
 * 定时任务走本机那个占位(见 RunPhoneStage.assembleGate),所以看本机的停用标记。
 *[credentialUnlock] is whether the system supports entering credentials on the lock screen (see CredentialUnlock); if it is not supported and a lock screen password is set, it cannot be unlocked no matter how you turn on the switch.。
 */
internal fun unlockReadiness(config: DeviceAccessConfig, deviceSecure: Boolean, credentialUnlock: Boolean = true): PlanUnlockReadiness {
    if (deviceSecure && !credentialUnlock) return PlanUnlockReadiness.Unsupported
    if (!config.enabled) return PlanUnlockReadiness.Off
    return when {
        config.localBlocked -> PlanUnlockReadiness.Blocked
        deviceSecure && config.kind == null -> PlanUnlockReadiness.NeedsCredential
        else -> PlanUnlockReadiness.Ready
    }
}
