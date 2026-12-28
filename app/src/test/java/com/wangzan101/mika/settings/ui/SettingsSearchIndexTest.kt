package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.i18n.ResFileTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Which pages are registered in settings search: each subpage in settings either registers search entries or states why it isn't registered.
 * Adding a new [SettingsPage] and forgetting to register it will fail here.
 */
class SettingsSearchIndexTest {
    private val entries = SettingsSearchIndex.entries

    @Test
    fun everySettingsPageIsSearchableOrExplicitlyLeftOut() {
        val indexed = entries.mapNotNull { (it.destination as? SettingsDestination.Page)?.takeIf { d -> d.item == null }?.page }.toSet()
        val leftOut = SettingsSearchIndex.unindexedPages.keys
        val missing = SettingsPage.entries.filter { it !in indexed && it !in leftOut }
        assertTrue("设置子页没有搜索条目,也没写明不登记的原因: $missing", missing.isEmpty())
        val both = indexed intersect leftOut
        assertTrue("既登记了又写着不登记: $both", both.isEmpty())
        for ((page, reason) in SettingsSearchIndex.unindexedPages) assertTrue("$page 不登记要写原因", reason.isNotBlank())
    }

    @Test
    fun inPageItemsUseKnownFocusKeys() {
        val keyed = entries.mapNotNull { it.destination as? SettingsDestination.Page }.filter { it.item != null }
        val items = keyed.map { it.item!! }
        assertTrue("未知定位标识: ${items.filterNot { it in SettingsFocusKey.ALL }}", items.all { it in SettingsFocusKey.ALL })
        assertEquals("SettingsFocusKey 有未进搜索索引的项", SettingsFocusKey.ALL, items.toSet())
        val pairs = keyed.map { it.page to it.item }
        assertEquals("同一子页下定位标识重复", pairs.distinct(), pairs)
    }

    @Test
    fun entryIdsAreUniqueAndStable() {
        val ids = entries.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertTrue(ids.all { it.matches(Regex("[a-z_]+")) })
    }

    /** When a capability is absent, the corresponding entry is hidden in settings and does not appear in search. */
    @Test
    fun entriesNeedingAMissingCapabilityAreHidden() {
        val none = SettingsSearchIndex.available(emptySet()).map { it.id }.toSet()
        val all = SettingsSearchIndex.available(SettingsRequirement.entries.toSet()).map { it.id }.toSet()
        assertEquals(entries.map { it.id }.toSet(), all)
        for (e in entries) assertEquals(e.id, e.requires == null, e.id in none)
        for (id in listOf(
            "developer", "run_stats", "root", "sandbox", "sandbox_network", "sandbox_usage", "sandbox_reset",
            "self_check", "mcp_servers", "personas", "memory", "skills",
            "usage", "voice_stt", "voice_tts", "call_mode", "voice_services", "image_model", "video_model",
            "live_task_updates", "shizuku", "helper",
        )) {
            assertFalse("$id 不该无条件出现", id in none)
        }
        // Folders are under phone operations, available in all versions
        assertTrue("device_directories" in none)
        val devOnly = SettingsSearchIndex.available(setOf(SettingsRequirement.Developer)).map { it.id }
        assertTrue("developer" in devOnly && "run_stats" in devOnly && "root" !in devOnly)
        val modelOnly = SettingsSearchIndex.available(setOf(SettingsRequirement.ModelSubPages)).map { it.id }
        assertTrue("usage" in modelOnly && "voice_tts" in modelOnly && "live_task_updates" !in modelOnly)
    }

    /** In all 13 UI languages, every entry is found by its localized title and synonyms; no English keywords are relied on. */
    @Test
    fun everyEntryIsFoundByItsLocalizedTitleInEveryLanguage() {
        for ((folder, locale) in LANGUAGES) {
            val texts = ResFileTexts(folder, locale)
            val items = SettingsSearchIndex.resolve(entries) { texts.string(it, emptyArray()) }
            for (item in items) {
                assertTrue("$folder ${item.entry.id} 标题为空", item.title.isNotBlank())
                val hits = SettingsSearch.search(items, item.title)
                assertTrue("$folder: 搜「${item.title}」找不到 ${item.entry.id}", hits.any { it.item.entry.id == item.entry.id })
                for (alias in item.aliases) {
                    assertTrue("$folder ${item.entry.id} 同义词为空", alias.isNotBlank())
                    val aliasHits = SettingsSearch.search(items, alias)
                    assertTrue("$folder: 搜「$alias」找不到 ${item.entry.id}", aliasHits.any { it.item.entry.id == item.entry.id })
                }
            }
        }
    }

    @Test
    fun chineseUiMatchesChineseTitlesAndNotEnglishKeys() {
        val items = SettingsSearchIndex.resolve(entries) { ResFileTexts.chinese.string(it, emptyArray()) }
        assertEquals("plans", SettingsSearch.search(items, "定时").first().item.entry.id)
        assertEquals("proxy", SettingsSearch.search(items, "代理").first().item.entry.id)
        assertEquals("appearance", SettingsSearch.search(items, "深色").first().item.entry.id)
        // Per-task token budget and showing task cost are no longer settings items
        assertTrue(entries.none { it.id == "task_token_budget" || it.id == "show_task_cost" })
        assertEquals("helper", SettingsSearch.search(items, "无线调试").first().item.entry.id)
        assertEquals("helper", SettingsSearch.search(items, "内置助手").first().item.entry.id)
        assertEquals("voice_tts", SettingsSearch.search(items, "朗读").first().item.entry.id)
        assertEquals("lock_screen_credential", SettingsSearch.search(items, "锁屏").first().item.entry.id)
        assertTrue(SettingsSearch.search(items, "锁屏").any { it.item.entry.id == "lock_screen_tasks" })
        assertTrue(SettingsSearch.search(items, "Scheduled").isEmpty())
        // Sub-pages carry their location: sandbox lives under "Advanced › Runtime Environment"
        val sandbox = items.single { it.entry.id == "sandbox" }
        assertTrue(sandbox.path.startsWith(ResFileTexts.chinese.strings.getValue("settings_advanced")))
    }

    /** Autonomous mode and operation pace open Phone operations and locate the item when searched; pocket mode is no longer a setting and cannot be found by search. */
    @Test
    fun workItemsLiveInPhoneOpsAndModels() {
        for (key in listOf(SettingsFocusKey.AUTONOMOUS, SettingsFocusKey.OPERATING_PACE)) {
            val e = entries.single { it.id == key }
            assertEquals(key, SettingsDestination.Page(SettingsPage.PhoneOps, key), e.destination)
        }
        assertTrue(entries.none { it.id == "pocket_guard" })
    }

    /** System permissions, once found, all land on the permissions page row, no longer on phone actions or individual feature pages. */
    @Test
    fun permissionsLiveInPermissionsPage() {
        for (key in listOf(
            SettingsFocusKey.ACCESSIBILITY, SettingsFocusKey.PERM_NOTIFICATIONS, SettingsFocusKey.SCREEN_OFF_BATTERY,
            SettingsFocusKey.SCREEN_OFF_ALARM, SettingsFocusKey.PERM_NOTIFICATION_ACCESS, SettingsFocusKey.PERM_PHONE, SettingsFocusKey.PERM_CONTACTS,
        )) assertEquals(key, SettingsDestination.Page(SettingsPage.Permissions, key), entries.single { it.id == key }.destination)
    }

    /** Features in sidebar tiles are not in Settings; search still finds them, and the location says "Sidebar" rather than a group that doesn't exist in Settings. */
    @Test
    fun sidebarFeaturesAreFoundUnderTheSidebar() {
        val sidebar = listOf("plans", "miniapps", "files", "recommendations")
        for (id in sidebar) {
            val e = entries.single { it.id == id }
            assertEquals(id, com.wangzan101.mika.R.string.settings_path_sidebar, e.path.first())
        }
        assertTrue(entries.filter { it.id !in sidebar }.none { it.path.firstOrNull() == com.wangzan101.mika.R.string.settings_path_sidebar })
    }

    /** Home doesn't show group names, and neither do search paths: paths contain only parent pages (Models, Advanced, Phone actions, ...) or "Sidebar". */
    @Test
    fun pathsNeverNameHomeGroups() {
        val groupNames = setOf("能力", "远程", "偏好", "系统", "数据与隐私")
        for (e in entries) for (id in e.path) {
            val text = ResFileTexts.chinese.string(id, emptyArray())
            assertFalse("${e.id}: $text", text in groupNames)
        }
    }

    private companion object {
        val LANGUAGES = listOf(
            "values" to Locale.ENGLISH,
            "values-zh" to Locale.SIMPLIFIED_CHINESE,
            "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
            "values-ja" to Locale.JAPANESE,
            "values-ko" to Locale.KOREAN,
            "values-es" to Locale("es"),
            "values-pt" to Locale("pt"),
            "values-ru" to Locale("ru"),
            "values-tr" to Locale("tr"),
            "values-vi" to Locale("vi"),
            "values-in" to Locale("in"),
            "values-ar" to Locale("ar"),
            "values-fa" to Locale("fa"),
        )
    }
}
