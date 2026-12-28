package com.wangzan101.mika.settings.ui

/**
 * Focus keys for items inside settings pages: the search index ([SettingsSearchIndex])
 * and the focus highlight on each settings subpage share these constants so hand-written strings cannot drift.
 */
object SettingsFocusKey {
    // Home


    // Phone actions
    const val AUTONOMOUS = "autonomous"
    const val OPERATING_PACE = "operating_pace"
    const val ACCESSIBILITY = "accessibility"
    const val SHIZUKU = "shizuku"
    const val WIRELESS = "wireless_debugging"
    const val SPLASH_SKIP = "splash_skip"
    // Phone operations › When screen is off or locked
    const val LOCK_SCREEN_TASKS = "lock_screen_tasks"
    const val LOCK_SCREEN_CREDENTIAL = "lock_screen_credential"
    const val SCREEN_OFF_BATTERY = "screen_off_battery"
    const val SCREEN_OFF_ALARM = "screen_off_alarm"
    // Permissions
    const val PERM_NOTIFICATIONS = "perm_notifications"
    const val PERM_NOTIFICATION_ACCESS = "perm_notification_access"
    const val PERM_PHONE = "perm_phone"
    const val PERM_CONTACTS = "perm_contacts"

    // Language and appearance
    const val APPEARANCE = "appearance"
    const val ACCENT_COLOR = "accent_color"
    const val BACKGROUND_SKIN = "background_skin"
    const val CUSTOM_LOGO = "custom_logo"
    const val APP_LANGUAGE = "app_language"

    // Floating capsule
    const val CAPSULE_IDLE_OPACITY = "capsule_idle_opacity"
    const val CAPSULE_CARD_SIZE = "capsule_card_size"
    const val CAPSULE_HIDE_AT_EDGE = "capsule_hide_at_edge"
    const val CAPSULE_HIDE_FULLSCREEN = "capsule_hide_fullscreen"
    const val CAPSULE_QUICK_SETTINGS = "capsule_quick_settings"
    const val CAPSULE_HOLD_TO_TALK = "capsule_hold_to_talk"

    // Notifications

    // Recovery and repair

    // Files and compute environment
    const val SANDBOX_NETWORK = "sandbox_network"
    const val SANDBOX_USAGE = "sandbox_usage"
    const val SANDBOX_RESET = "sandbox_reset"

    /** All in-page focus keys, so unit tests can check the index has no missing or mistyped entries. */
    val ALL: Set<String> = setOf(
        LOCK_SCREEN_TASKS,
        LOCK_SCREEN_CREDENTIAL,
        SCREEN_OFF_BATTERY,
        SCREEN_OFF_ALARM,
        PERM_NOTIFICATIONS,
        PERM_NOTIFICATION_ACCESS,
        PERM_PHONE,
        PERM_CONTACTS,
        AUTONOMOUS,
        OPERATING_PACE,
        ACCESSIBILITY,
        SHIZUKU,
        WIRELESS,
        SPLASH_SKIP,
        APPEARANCE,
        ACCENT_COLOR,
        BACKGROUND_SKIN,
        CUSTOM_LOGO,
        APP_LANGUAGE,
        CAPSULE_IDLE_OPACITY,
        CAPSULE_CARD_SIZE,
        CAPSULE_HIDE_AT_EDGE,
        CAPSULE_HIDE_FULLSCREEN,
        CAPSULE_QUICK_SETTINGS,
        CAPSULE_HOLD_TO_TALK,
        SANDBOX_NETWORK,
        SANDBOX_USAGE,
        SANDBOX_RESET,
    )
}
