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
    /** 系统不支持在锁屏上输凭据(安卓 13 以下)而手机设了锁屏密码:锁屏时不能自动运行,手机步骤等用户解锁。 */
    Unsupported,
    /** 两个开关都没开:手机步骤等用户解锁,提醒、网页、沙箱步骤不受影响。 */
    Off,
}

/** The three conditions for whether a plan can run on time with the screen off. Reads the system and settings only and changes nothing. */
internal data class ScreenOffReadiness(
    val exactAlarm: Boolean,
    val battery: PlanBatteryPolicy,
    val unlock: PlanUnlockReadiness,
)

/**
 * 按任务运行时实际走的分流判断:本机开关开着走本机,否则看远程开关(见 RunPhoneStage.assembleGate)。
 * [credentialUnlock] 是系统支不支持在锁屏上输凭据(见 CredentialUnlock);不支持且设了锁屏密码时开关怎么开都解不了。
 */
internal fun unlockReadiness(config: DeviceAccessConfig, deviceSecure: Boolean, credentialUnlock: Boolean = true): PlanUnlockReadiness {
    if (deviceSecure && !credentialUnlock) return PlanUnlockReadiness.Unsupported
    if (!config.localEnabled && !config.enabled) return PlanUnlockReadiness.Off
    val blocked = if (config.localEnabled) config.localBlocked else config.blocked
    return when {
        blocked -> PlanUnlockReadiness.Blocked
        deviceSecure && config.kind == null -> PlanUnlockReadiness.NeedsCredential
        else -> PlanUnlockReadiness.Ready
    }
}
