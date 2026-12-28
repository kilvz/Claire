package com.wangzan101.mika.core.learn.knowledge

import com.wangzan101.mika.core.prompt.Feedback

private val GENERIC = setOf("app", "apps", "web", "www", "site", "browser")

// Chinese words that are too generic: only a hit when explicitly named as "open/enter/go to" + the word ("set an alarm" does not count)
private val GENERIC_ZH = setOf(
    "设置", "浏览器", "搜索", "地图", "相机", "相册", "日历", "时钟", "天气", "音乐",
    "视频", "文件", "短信", "电话", "邮件", "商城", "应用", "手机",
)
private val NAMING_PREFIXES = listOf("打开", "进入", "去")

// Common system app names. When a brand word is immediately followed by one of them ("<brand> app store"), the text means that app, not the brand's own store and similar entries
private val APP_KINDS = listOf(
    "应用市场", "应用商店", "浏览器", "钱包", "日历", "时钟", "相机", "图库", "文件管理", "主题", "云空间",
    "运动健康", "计算器", "便签", "备忘录", "录音机", "游戏中心", "手机管家", "天气",
)

/**
 * Bundled knowledge + [learnedNotes]: app knowledge supplements self-learned by Claire, appended after the corresponding entry's body by entry name and marked as trial or verified.
 * Matching is deterministic string matching and does not call a model.
 */
class KnowledgeStore(private val bundled: List<KnowledgeEntry>, learnedNotes: Map<String, LearnedNote> = emptyMap()) {
    private val entries: List<KnowledgeEntry> = bundled.map { e ->
        val learned = learnedNotes[e.name] ?: return@map e
        e.copy(body = listOfNotNull(e.body,
            Feedback.format(if (learned.trial) "knowledge.learned_trial" else "knowledge.learned", "notes" to learned.text)).joinToString("\n\n"),
            trial = learned.trial)
    }

    /** The built-in body of entry [name] itself (without self-learned supplements); used as the "existing description" when drafting a self-learned supplement. */
    fun builtIn(name: String): String? = bundled.firstOrNull { it.name == name && it.body != null }?.body

    private fun pick(c: List<KnowledgeEntry>): KnowledgeEntry? = c.firstOrNull { it.body != null } ?: c.firstOrNull()

    fun byPackage(pkg: String): KnowledgeEntry? = pick(entries.filter { pkg in it.packages })

    /** Site knowledge matching the host name (most specific domain first, see [SiteMatch]). */
    fun byDomain(host: String): KnowledgeEntry? = pick(SiteMatch.best(host, entries) { it.domains })

    /**
     * Entries that hit the task text. Entries for installed apps come first, then those with a body, then by matched term length (longer is more specific).
     * [installed] is the installed apps (package name, display name): when the matched term is immediately followed by the name of an installed app,
     * the text refers to that app (e.g. "<brand>" + "app store") and it does not count as a hit.
     */
    fun matchTask(text: String, limit: Int = 2, installed: List<Pair<String, String>> = emptyList()): List<KnowledgeEntry> {
        val t = text.lowercase()
        val packages = installed.map { it.first }.toSet()
        val followers = (APP_KINDS + installed.map { it.second.trim().lowercase() }.filter { it.length >= 2 }).distinct()
        return entries.mapNotNull { e -> score(e, t, followers)?.let { e to it } }
            .sortedWith(compareBy({ it.first.packages.none(packages::contains) }, { it.first.body == null }, { -it.second }))
            .map { it.first }
            .distinctBy { it.service } // For one service, only the higher-ranked of the app and the site is given; the other is given by package name/domain once inside that app/site
            .take(limit)
    }

    private fun score(e: KnowledgeEntry, text: String, followers: List<String>): Int? {
        var best = -1
        val terms = (listOf(e.display, e.name) + e.aliases).map { it.trim().lowercase() }
        // The entry's own name (e.g. "<brand> mall") does not count as "another app"
        val others = followers.filter { f -> terms.none { it.endsWith(f) } }
        for (x in terms) {
            if (x.length < 2 || x in GENERIC || (x.all { it.isDigit() } && x.length < 3)) continue
            val hit = if (x in GENERIC_ZH) NAMING_PREFIXES.any { text.contains(it + x) } else containsTerm(text, x, others)
            if (hit) best = maxOf(best, x.length)
        }
        for (d in e.domains) {
            val x = d.trim().lowercase()
            // Domains count as English words too and need boundaries as well: otherwise x.com would hit xx.com and zhihu.com would hit nzhihu.com
            if (x.length >= 3 && containsTerm(text, x)) best = maxOf(best, x.length)
        }
        return best.takeIf { it >= 0 }
    }

    // English/numeric words require word boundaries so "mm" does not hit "command"; Chinese is matched as a plain substring
    // [others] are other apps' names: when the matched term is immediately followed by one, the term is only part of that app's name
    private fun containsTerm(text: String, term: String, others: List<String> = emptyList()): Boolean {
        var from = 0
        while (true) {
            val i = text.indexOf(term, from)
            if (i < 0) return false
            val before = text.getOrNull(i - 1)
            val after = text.getOrNull(i + term.length)
            val leftOk = !term.first().isAsciiAlnum() || before == null || !before.isAsciiAlnum()
            val rightOk = !term.last().isAsciiAlnum() || after == null || !after.isAsciiAlnum()
            val namesOther = others.any { text.startsWith(it, i + term.length) }
            if (leftOk && rightOk && !namesOther) return true
            from = i + 1
        }
    }

    private fun Char.isAsciiAlnum() = this in 'a'..'z' || this in '0'..'9'

    companion object {
        /**
         * Reads app (APP.md, Android) and site (SITE.md, web) knowledge from the index generated at build time; the body is the main file minus its header,
         * and apps and sites are linked to each other through [KnowledgeEntry.related].
         */
        fun loadBundled(loader: ClassLoader = KnowledgeStore::class.java.classLoader): List<KnowledgeEntry> {
            val catalog = GuideCatalog.loadBundled(loader)
            val infos = catalog.items.associateBy { it.kind to it.name }
            val siteDomains = catalog.rows.filter { it.kind == KnowledgeIndex.SITE }.associate { it.name to it.domains }
            return catalog.rows.filter { it.kind == KnowledgeIndex.APP || it.kind == KnowledgeIndex.SITE }.map { e ->
                val app = e.kind == KnowledgeIndex.APP
                KnowledgeEntry(
                    name = e.name, display = e.display, surface = if (app) Surface.Android else Surface.Web,
                    packages = e.packages, domains = e.domains, aliases = e.aliases,
                    open = e.open, description = e.description,
                    body = catalog.fullText(infos.getValue(e.kind to e.name))?.trim()?.ifEmpty { null },
                    packageAliases = e.packageAliases,
                    links = e.links.map { raw -> raw.split('|').map(String::trim).let { Link(it[0], it[1], it.getOrNull(2)) } },
                    related = if (app) e.sites else e.apps,
                    webDomains = if (app) e.sites.flatMap { siteDomains[it].orEmpty() }.distinct() else emptyList(),
                    commands = e.commands,
                )
            }
        }
    }
}
