package com.wangzan101.mika.proactive

import android.content.SharedPreferences

/**
 * 主动能力的几项小状态:打开功能的时间、上次锁屏的时间、去重表(只有通知键的哈希和时间,不含通知内容,也没有原始的键)、
 * App 名单是不是自动选的;归纳里还没落盘的删除([LearnPurges]:包名和几种记号,只有编号、日子、哈希,没有内容);
 * 今天的提醒对话是哪一个(对话 id 和日子)。收件箱、判定结果都不落盘;
 * 通知文字只在用户点开提醒时写进那个对话(见 [NoticeTalks]),不在这里。
 */
class ProactivePrefs(private val prefs: SharedPreferences) : LearnPurges, AllowRevokes {
    var enabledAtMs: Long
        get() = prefs.getLong(ENABLED_AT, 0L)
        set(v) { prefs.edit().putLong(ENABLED_AT, v).apply() }

    var lastLockedAtMs: Long
        get() = prefs.getLong(LAST_LOCKED_AT, 0L)
        set(v) { prefs.edit().putLong(LAST_LOCKED_AT, v).apply() }

    var dedup: String?
        get() = prefs.getString(DEDUP, null)
        set(v) { prefs.edit().putString(DEDUP, v).apply() }

    fun clearDedup() { prefs.edit().remove(DEDUP).apply() }

    /** 以前打开时要确认发给哪个模型,记在这两项里;现在开着就用选好的模型,旧记录动开关时删掉。 */
    fun clearOldConsent() { prefs.edit().remove(CONSENT_PROVIDER).remove(CONSENT_MODEL).apply() }

    /** 用户自己改过「读取这些 App」没有;改过就不再自动选。 */
    var appsEdited: Boolean
        get() = prefs.getBoolean(APPS_EDITED, false)
        set(v) { prefs.edit().putBoolean(APPS_EDITED, v).apply() }

    /** 名单是打开时自动选的、用户还没改过:这时收到消息类通知的 App 自动加进名单。 */
    var appsAuto: Boolean
        get() = prefs.getBoolean(APPS_AUTO, false)
        set(v) { prefs.edit().putBoolean(APPS_AUTO, v).apply() }

    /** Today's reminder chat (see [NoticeTalks]): chat id, and the day it was opened on (epoch day of the local date). Null when none was opened. */
    var hintTalk: Pair<String, Long>?
        get() {
            val id = prefs.getString(HINT_TALK_ID, null) ?: return null
            return id to prefs.getLong(HINT_TALK_DAY, Long.MIN_VALUE)
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) e.remove(HINT_TALK_ID).remove(HINT_TALK_DAY) else e.putString(HINT_TALK_ID, v.first).putLong(HINT_TALK_DAY, v.second)
            e.apply()
        }

    /** Deletes and merges not yet applied on the topic pool (see [LearnPurges]), in the order recorded. */
    override var topicPurges: Set<String>
        get() = ordered(LEARN_PURGE_TOPICS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_TOPICS, v).commit() }

    /** Not yet applied on contacts, in the order recorded. */
    override var contactPurges: Set<String>
        get() = ordered(LEARN_PURGE_CONTACTS)
        set(v) { prefs.edit().putOrdered(LEARN_PURGE_CONTACTS, v).commit() }

    /**
     * Read them out in the order recorded. A string set in preferences does not preserve order, so the order is stored separately as one entry
     * per line ([key] plus [ORDER]) and written together with the set. When the two do not match (an older version that only knew the set
     * changed it later), only the set is trusted and the order is lost.
     */
    private fun ordered(key: String): Set<String> {
        val set = prefs.getStringSet(key, null)?.toSet().orEmpty()
        val order = prefs.getString(key + ORDER, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
        return if (order.size == set.size && order.toSet() == set) LinkedHashSet(order) else set
    }

    private fun SharedPreferences.Editor.putOrdered(key: String, v: Set<String>): SharedPreferences.Editor =
        putStringSet(key, HashSet(v)).putString(key + ORDER, v.joinToString("\n"))

    /** Deletes not yet persisted on the sentences and digests at each level (package names, and single-delete markers: sentence id, the day of a given day/week/month). */
    override var digestPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_DIGEST, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_DIGEST, HashSet(v)).commit() }

    /** Per-App deletes not yet persisted on the raw notification journal (package names). */
    override var journalPurges: Set<String>
        get() = prefs.getStringSet(LEARN_PURGE_JOURNAL, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(LEARN_PURGE_JOURNAL, HashSet(v)).commit() }

    /** Apps the user chose "do not read" for while the list file could not be written (package names only); redone on startup ([AllowEdits.replay]). */
    override var allowRevoked: Set<String>
        get() = prefs.getStringSet(ALLOW_REVOKED, null)?.toSet().orEmpty()
        set(v) { prefs.edit().putStringSet(ALLOW_REVOKED, HashSet(v)).commit() }

    companion object {
        const val FILE = "proactive"
        private const val ENABLED_AT = "enabled_at_ms"
        private const val LAST_LOCKED_AT = "last_locked_at_ms"
        private const val DEDUP = "dedup_v2"
        // The key names only mention the decision pass, but what is stored is the consent shared by the decision pass and learning
        private const val CONSENT_PROVIDER = "triage_consent_provider"
        private const val CONSENT_MODEL = "triage_consent_model"
        private const val APPS_EDITED = "apps_edited"
        private const val APPS_AUTO = "apps_auto"
        private const val LEARN_PURGE_TOPICS = "learn_purge_topics"
        /** The order of the recorded entries (see [ordered]): the key name is the set's key plus this. */
        private const val ORDER = "_order"
        private const val HINT_TALK_ID = "hint_talk_id"
        private const val HINT_TALK_DAY = "hint_talk_day"
        private const val LEARN_PURGE_CONTACTS = "learn_purge_contacts"
        private const val LEARN_PURGE_DIGEST = "learn_purge_digest"
        private const val LEARN_PURGE_JOURNAL = "learn_purge_journal"
        private const val ALLOW_REVOKED = "allow_revoked"
    }
}
