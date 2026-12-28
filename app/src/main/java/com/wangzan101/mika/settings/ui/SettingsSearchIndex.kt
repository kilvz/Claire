package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.settings.ui.SettingsDestination.ModelRoute
import com.wangzan101.mika.settings.ui.SettingsDestination.Page

/**
 * Pages and in-page entries that settings search can find. The order is the tie-break order: down the settings home, then through each subpage.
 *
 * When adding a settings subpage ([SettingsPage]), register an entry here or explain in [unindexedPages] why it is not registered;
 * `SettingsSearchIndexTest` checks both sides. Entry titles, locations and synonym options all use the original settings string resources,
 * so all 13 UI languages follow automatically without separate keywords.
 */
internal object SettingsSearchIndex {
    private val MODEL = R.string.settings_model
    private val PERMISSIONS = R.string.settings_permissions
    private val ADVANCED = R.string.settings_advanced
    /** Features in the sidebar feature list are not in settings, but search still finds them; the location reads "sidebar". */
    private val SIDEBAR = R.string.settings_path_sidebar

    private fun pageItem(
        page: SettingsPage,
        key: String,
        title: Int,
        path: List<Int>,
        requires: SettingsRequirement? = null,
        aliases: List<Int> = emptyList(),
    ) = SettingsSearchEntry(key, Page(page, key), title, path, requires, aliases)

    private fun modelRoute(
        id: String,
        route: SettingsModelRoute,
        title: Int,
        path: List<Int> = listOf(MODEL),
    ) = SettingsSearchEntry(id, ModelRoute(route), title, path, SettingsRequirement.ModelSubPages)

    val entries: List<SettingsSearchEntry> = listOf(
        SettingsSearchEntry("models", SettingsDestination.Models, MODEL),
        modelRoute("usage", SettingsModelRoute.Usage, R.string.usage_title),
        modelRoute("voice_stt", SettingsModelRoute.Speech, R.string.voice_hub_stt, listOf(MODEL, R.string.voice_hub_group)),
        modelRoute("voice_tts", SettingsModelRoute.Voice, R.string.voice_hub_tts, listOf(MODEL, R.string.voice_hub_group)),
        modelRoute("call_mode", SettingsModelRoute.CallMode, R.string.voice_hub_call_mode, listOf(MODEL, R.string.voice_hub_group)),
        modelRoute("voice_services", SettingsModelRoute.VoiceServices, R.string.voice_hub_services, listOf(MODEL, R.string.models_providers)),
        modelRoute("image_model", SettingsModelRoute.Image, R.string.role_image),
        modelRoute("video_model", SettingsModelRoute.Video, R.string.role_video),
        SettingsSearchEntry("web_search", Page(SettingsPage.WebSearch), R.string.web_search_title, listOf(MODEL)),

        SettingsSearchEntry("phone_ops", Page(SettingsPage.PhoneOps), R.string.settings_phone_ops, emptyList()),
        SettingsSearchEntry(
            "helper", Page(SettingsPage.PhoneOps, SettingsFocusKey.WIRELESS), R.string.phone_connection, listOf(R.string.settings_phone_ops),
            SettingsRequirement.Recovery,
            aliases = listOf(R.string.selfcheck_check_helper, R.string.phone_transport_wireless, R.string.phone_start_usb),
        ),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.SHIZUKU, R.string.phone_shizuku_group, listOf(R.string.settings_phone_ops, R.string.phone_connection), SettingsRequirement.Recovery),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.SPLASH_SKIP, R.string.settings_splash_skip, listOf(R.string.settings_phone_ops)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_TASKS, R.string.device_local_title, listOf(R.string.settings_phone_ops, R.string.plans_screen_off_title)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_CREDENTIAL, R.string.device_access_credential, listOf(R.string.settings_phone_ops, R.string.plans_screen_off_title)),
        SettingsSearchEntry("permissions", Page(SettingsPage.Permissions), R.string.settings_permissions, emptyList()),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.ACCESSIBILITY, R.string.settings_a11y, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_NOTIFICATIONS, R.string.perm_notifications, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_BATTERY, R.string.perm_battery, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_ALARM, R.string.plans_screen_off_alarm, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_NOTIFICATION_ACCESS, R.string.perm_listener, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_PHONE, R.string.perm_phone, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_CONTACTS, R.string.perm_contacts, listOf(PERMISSIONS)),
        SettingsSearchEntry("device_directories", Page(SettingsPage.DeviceDirectories), R.string.device_dirs_entry, listOf(R.string.settings_phone_ops, R.string.phone_ops_group_work)),
        SettingsSearchEntry("app_access", Page(SettingsPage.AppAccess), R.string.appaccess_title, listOf(R.string.settings_phone_ops)),
        SettingsSearchEntry("proactive", Page(SettingsPage.Proactive), R.string.proactive_title, emptyList()),
        SettingsSearchEntry("proactive_apps", Page(SettingsPage.Proactive), R.string.proactive_apps_title, listOf(R.string.proactive_title)),
        SettingsSearchEntry("proactive_diag", Page(SettingsPage.ProactiveDiag), R.string.proactive_diag_title, listOf(ADVANCED, R.string.settings_developer), SettingsRequirement.Developer),
        SettingsSearchEntry("messaging_channels", Page(SettingsPage.MessagingChannels), R.string.messaging_channels_title, emptyList()),
        SettingsSearchEntry("wechat", Page(SettingsPage.Wechat), R.string.wechat_title, listOf(R.string.messaging_channels_title)),
        SettingsSearchEntry("telegram", Page(SettingsPage.Telegram), R.string.telegram_title, listOf(R.string.messaging_channels_title)),
        SettingsSearchEntry("discord", Page(SettingsPage.Discord), R.string.discord_title, listOf(R.string.messaging_channels_title)),
        SettingsSearchEntry("slack", Page(SettingsPage.Slack), R.string.slack_title, listOf(R.string.messaging_channels_title)),

        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.AUTONOMOUS, R.string.dev_autonomy, listOf(R.string.settings_phone_ops, R.string.phone_ops_group_work)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.OPERATING_PACE, R.string.settings_pace, listOf(R.string.settings_phone_ops, R.string.phone_ops_group_work)),
        SettingsSearchEntry("app_pace", Page(SettingsPage.AppPace), R.string.settings_pace_per_app, listOf(R.string.settings_phone_ops, R.string.settings_pace)),

        SettingsSearchEntry("capsule", Page(SettingsPage.Capsule), R.string.capsule_settings_title, emptyList()),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_IDLE_OPACITY, R.string.capsule_idle_opacity, listOf(R.string.capsule_settings_title)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_CARD_SIZE, R.string.capsule_card_size, listOf(R.string.capsule_settings_title)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_HIDE_AT_EDGE, R.string.capsule_hide_at_edge, listOf(R.string.capsule_settings_title)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_HIDE_FULLSCREEN, R.string.capsule_hide_fullscreen, listOf(R.string.capsule_settings_title)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_QUICK_SETTINGS, R.string.capsule_tile_enabled, listOf(R.string.capsule_settings_title)),
        SettingsSearchEntry("capsule_entries", Page(SettingsPage.CapsuleEntries), R.string.capsule_entries_title, listOf(R.string.capsule_settings_title)),
        pageItem(SettingsPage.CapsuleEntries, SettingsFocusKey.CAPSULE_HOLD_TO_TALK, R.string.capsule_entries_hold_to_talk, listOf(R.string.capsule_settings_title, R.string.capsule_entries_title)),

        SettingsSearchEntry("language", Page(SettingsPage.Language), R.string.settings_language_appearance, emptyList()),
        pageItem(
            SettingsPage.Language,
            SettingsFocusKey.APPEARANCE,
            R.string.appearance_group,
            listOf(R.string.settings_language_appearance),
            aliases = listOf(R.string.appearance_light, R.string.appearance_dark),
        ),
        pageItem(SettingsPage.Language, SettingsFocusKey.ACCENT_COLOR, R.string.accent_group, listOf(R.string.settings_language_appearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.BACKGROUND_SKIN, R.string.skin_group, listOf(R.string.settings_language_appearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.CUSTOM_LOGO, R.string.logo_group, listOf(R.string.settings_language_appearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.APP_LANGUAGE, R.string.language_title, listOf(R.string.settings_language_appearance)),

        SettingsSearchEntry("personas", SettingsDestination.Personas, R.string.persona_title, emptyList(), SettingsRequirement.Personas),

        SettingsSearchEntry("backup", Page(SettingsPage.Backup), R.string.backup_title, emptyList()),

        SettingsSearchEntry("advanced", Page(SettingsPage.Advanced), ADVANCED, emptyList()),
        SettingsSearchEntry("computer_access", Page(SettingsPage.ComputerAccess), R.string.mcp_title, emptyList()),
        SettingsSearchEntry("mcp_servers", Page(SettingsPage.McpServers), R.string.mcp_servers_title, emptyList(), SettingsRequirement.McpServers),
        SettingsSearchEntry("skills", SettingsDestination.Skills, R.string.memory_skills, emptyList(), SettingsRequirement.Memory),
        SettingsSearchEntry("memory", SettingsDestination.Memory, R.string.memory_memory, emptyList(), SettingsRequirement.Memory),
        SettingsSearchEntry("plugins", Page(SettingsPage.Plugins), R.string.plugins_title, listOf(ADVANCED, R.string.settings_extensions)),
        SettingsSearchEntry("root", Page(SettingsPage.Root), R.string.phone_root_group, listOf(ADVANCED, R.string.settings_extensions), SettingsRequirement.Root),
        SettingsSearchEntry("env_vars", Page(SettingsPage.EnvVars), R.string.env_vars_title, listOf(ADVANCED, R.string.settings_extensions, R.string.plugins_title)),
        SettingsSearchEntry("proxy", SettingsDestination.Proxy, R.string.net_proxy, listOf(ADVANCED, R.string.settings_advanced_other)),
        SettingsSearchEntry(
            "sandbox", Page(SettingsPage.Sandbox), R.string.settings_sandbox, listOf(ADVANCED, R.string.settings_extensions), SettingsRequirement.Sandbox,
            aliases = listOf(R.string.settings_sandbox_aliases),
        ),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_NETWORK, R.string.sandbox_network, listOf(ADVANCED, R.string.settings_sandbox), SettingsRequirement.Sandbox),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_USAGE, R.string.sandbox_usage, listOf(ADVANCED, R.string.settings_sandbox), SettingsRequirement.Sandbox),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_RESET, R.string.sandbox_reset, listOf(ADVANCED, R.string.settings_sandbox), SettingsRequirement.Sandbox),
        SettingsSearchEntry("self_check", Page(SettingsPage.SelfCheck), R.string.selfcheck_title, listOf(R.string.settings_phone_ops), SettingsRequirement.Recovery),
        SettingsSearchEntry("developer", Page(SettingsPage.Developer), R.string.settings_developer, listOf(ADVANCED, R.string.settings_advanced_other), SettingsRequirement.Developer),
        SettingsSearchEntry("run_stats", Page(SettingsPage.RunStats), R.string.metrics_title, listOf(ADVANCED, R.string.settings_developer), SettingsRequirement.Developer),

        SettingsSearchEntry("about", SettingsDestination.About, R.string.settings_about, emptyList()),

        // Features in the sidebar feature list, in the same order as the sidebar default
        SettingsSearchEntry("plans", SettingsDestination.Plans, R.string.drawer_plans, listOf(SIDEBAR)),
        SettingsSearchEntry("miniapps", SettingsDestination.MiniApps, R.string.miniapp_flag_title, listOf(SIDEBAR)),
        SettingsSearchEntry("files", SettingsDestination.Files, R.string.file_library_title, listOf(SIDEBAR)),
        SettingsSearchEntry("recommendations", Page(SettingsPage.Recommendations), R.string.recommendations_title, listOf(SIDEBAR)),
    )

    /** Subpages that exist in settings but are excluded from search, and why they are not indexed. */
    val unindexedPages: Map<SettingsPage, String> = mapOf(
        SettingsPage.Home to "The settings home itself; the search box is on this page",
    )

    /** Entries visible in settings under the [have] capabilities. */
    fun available(have: Set<SettingsRequirement>): List<SettingsSearchEntry> =
        entries.filter { e -> e.requires.let { it == null || it in have } }

    /** Get text in the current UI language ([text] resolves text from a string resource ID). */
    fun resolve(entries: List<SettingsSearchEntry>, text: (Int) -> String): List<SettingsSearchItem> =
        entries.map { e ->
            SettingsSearchItem(e, text(e.title), e.path.joinToString(PATH_SEPARATOR) { text(it) }, e.aliases.map(text))
        }

    private const val PATH_SEPARATOR = " › "
}
