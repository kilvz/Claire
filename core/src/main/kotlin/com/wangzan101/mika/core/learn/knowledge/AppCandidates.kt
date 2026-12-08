package com.wangzan101.mika.core.learn.knowledge

/**
 *Apps that users often talk about by "category" (calculator, memo, camera...). The name and package name of each manufacturer's own package are different.,
 *So here just remember the type and how people say it; which one is on this phone, ask the system ([AppKindLookup]) or compare the App name on the phone。
 */
enum class AppKind(val words: List<String>) {
    CALCULATOR(listOf("计算器", "計算機", "calculator")),
    CALENDAR(listOf("日历", "日曆", "行事曆", "calendar")),
    CAMERA(listOf("相机", "相機", "camera")),
    CLOCK(listOf("闹钟", "鬧鐘", "时钟", "時鐘", "秒表", "alarm clock", "stopwatch")),
    GALLERY(listOf("相册", "相簿", "图库", "圖庫", "gallery")),
    CONTACTS(listOf("通讯录", "通訊錄", "联系人", "聯絡人", "contacts")),
    DIALER(listOf("拨号", "撥號", "打电话", "打電話", "dialer")),
    MESSAGES(listOf("短信", "簡訊", "sms")),
    EMAIL(listOf("邮件", "郵件", "邮箱", "電子郵件", "email")),
    BROWSER(listOf("浏览器", "瀏覽器", "browser")),
    MAPS(listOf("地图", "地圖")),
    MUSIC(listOf("音乐", "音樂", "music")),
    FILES(listOf("文件管理", "檔案管理", "file manager")),
    NOTES(listOf("备忘录", "備忘錄", "记事本", "記事本", "便签", "便簽", "笔记", "筆記", "memo", "notes")),
    WEATHER(listOf("天气", "天氣", "weather")),
    RECORDER(listOf("录音", "錄音", "voice recorder")),
}

/**The name of the App package registered by the system on this phone and responsible for a certain type of application (default application, role, capable of receiving such actions); if not found, it is empty.*/
fun interface AppKindLookup {
    suspend fun holders(kind: AppKind): List<String>
}

/**
 *At the beginning, find out the apps installed on this phone that the user may refer to in this sentence, and hand them to the model as candidates (sparing the round of listing all apps first)。
 *Only give candidates, do not decide for the model, and do not open them; if they do not match or there are too many, they will not be given, and the model will still be listed by itself.。
 *
 *There are two layers, sharing a set of rules about "whether this paragraph is talking about an app":
 *1. The full display name of an installed app appears in the message;
 *2. A certain type of expression appears in the words ([AppKind]): Apps of this type registered in the system, plus apps whose display names themselves are of this type (for example, "Memo" is called "Notes" on the phone)。
 *
 * Rules: Longer names are given priority ("WeChat" in "WeChat Reading" does not count); category descriptions immediately following the name of an app (with at most a short category word in the middle) do not count ("Xiaohongshu Notes" refers to Xiaohongshu);
 *English words require word boundaries; display names that are too general (such as "Settings" and "Camera") are not counted as display names and are handed over to the category layer.。
 */
object AppCandidates {
    data class Candidate(val label: String, val pkg: String, val kind: AppKind?)

    /**If there are more than this number of candidates in a category, it will be considered uncertain and will not be given.*/
    internal const val MAX_PER_KIND = 3
    internal const val MAX_TOTAL = 5
    private const val HEADER = "Installed apps the request may refer to (matched from this phone's app names and the system's default apps; " +
        "launch one directly, or list apps if none fits): "

    private data class Span(val start: Int, val end: Int, val label: String?, val pkg: String?, val kind: AppKind?)

    /**
     *[installed] is (package name, display name); [covered] is a package name that has been given elsewhere (app knowledge channel line), do not give it repeatedly。
     */
    suspend fun resolve(
        text: String, installed: List<Pair<String, String>>, lookup: AppKindLookup?, covered: Set<String> = emptySet(),
        otherNames: List<String> = emptyList(),
    ): List<Candidate> {
        val t = text.lowercase()
        val labels = installed.filter { it.second.trim().length >= 2 }
        //If the display name is too general, it should not be used as a name. Leave that paragraph to the category level ("Create a new note" and click the "note" category to find it)
        val named = labels.filter { it.second.trim().lowercase() !in GENERIC_LABELS }
        //All fragments that may count: names of installed apps, names recognized elsewhere (knowledge items), category descriptions
        val raw = mutableListOf<Span>()
        //The length of the fragment is calculated according to the writing method after being converted to lowercase (some letters become longer after being converted to lowercase, such as İ in Turkish)
        named.forEach { (pkg, label) ->
            val term = label.trim().lowercase()
            occurrences(t, term).forEach { raw += Span(it, it + term.length, label.trim(), pkg, null) }
        }
        otherNames.map { it.trim().lowercase() }.filter { it.length >= 2 }.distinct()
            .forEach { n -> occurrences(t, n).forEach { raw += Span(it, it + n.length, null, null, null) } }
        AppKind.entries.forEach { k -> k.words.forEach { w -> w.lowercase().let { term -> occurrences(t, term).forEach { raw += Span(it, it + term.length, null, null, k) } } } }
        //The longer one takes precedence; if the length is the same, the specific App name precedes the category description.
        val accepted = mutableListOf<Span>()
        for (s in raw.sortedWith(compareBy({ -(it.end - it.start) }, { it.pkg == null }, { it.start }))) {
            if (accepted.any { it.start < s.end && s.start < it.end }) continue
            accepted += s
        }
        //The type statement immediately after an App name ("Xiaohongshu Notes" "Xiaohongshu Notes") refers to the things in that App;
        //Two apps with names next to each other ("Taobao and JD.com Price Comparison") are considered separate.
        val kept = accepted.filter { s ->
            s.kind == null || accepted.none { it.kind == null && it.end <= s.start && t.substring(it.end, s.start).let { gap -> gap.length <= 2 && gap.all { c -> c in INSIDE } } }
        }

        val out = LinkedHashMap<String, Candidate>()
        kept.filter { it.pkg != null }.sortedBy { it.start }
            .forEach { out.putIfAbsent(it.pkg!!, Candidate(it.label!!, it.pkg, null)) }
        val byPkg = installed.toMap()
        for (kind in kept.mapNotNull { it.kind }.distinct()) {
            val system = try {
                lookup?.holders(kind).orEmpty()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }.filter { it in byPkg }
            val byName = labels.filter { (_, l) -> kind.words.any { w -> l.trim().lowercase().contains(w.lowercase()) } }.map { it.first }
            val pkgs = (system + byName).distinct()
            if (pkgs.isEmpty() || pkgs.size > MAX_PER_KIND) continue
            pkgs.forEach { out.putIfAbsent(it, Candidate(byPkg.getValue(it), it, kind)) }
        }
        return out.values.filter { it.pkg !in covered }.take(MAX_TOTAL)
    }

    /**A row given to the model; no candidate is null.*/
    fun line(candidates: List<Candidate>): String? {
        if (candidates.isEmpty()) return null
        return HEADER + candidates.joinToString(" | ") { c ->
            "${c.label} (${c.pkg}" + (c.kind?.let { ", ${it.name.lowercase().replace('_', ' ')}" } ?: "") + ")"
        }
    }

    private fun occurrences(text: String, term: String): List<Int> {
        if (term.isEmpty()) return emptyList()
        val out = mutableListOf<Int>()
        var from = 0
        while (true) {
            val i = text.indexOf(term, from)
            if (i < 0) return out
            val before = text.getOrNull(i - 1)
            val after = text.getOrNull(i + term.length)
            val leftOk = !term.first().isAsciiAlnum() || before == null || !before.isAsciiAlnum()
            val rightOk = !term.last().isAsciiAlnum() || after == null || !after.isAsciiAlnum()
            if (leftOk && rightOk) out += i
            from = i + 1
        }
    }

    /**The words "in a certain App": When sandwiched between the App name and the type statement, the type statement is still something in that App.*/
    private const val INSIDE = "里的中内上"

    private fun Char.isAsciiAlnum() = this in 'a'..'z' || this in '0'..'9'

    /**Display names that are too general and often used as ordinary words in speech: do not count according to the display name ("Set an alarm clock" does not require opening the setting).*/
    private val GENERIC_LABELS = setOf(
        "设置", "設定", "settings", "相机", "相機", "camera", "电话", "電話", "phone", "信息", "訊息", "messages", "文件", "檔案", "files",
        "手机", "手機", "音乐", "音樂", "music", "视频", "影片", "videos", "主题", "主題", "themes", "工具", "tools", "健康", "health",
        "日历", "日曆", "calendar", "时钟", "時鐘", "clock", "天气", "天氣", "weather", "笔记", "筆記", "notes", "相册", "相簿", "gallery",
        "邮件", "郵件", "email", "地图", "地圖", "maps", "计算器", "計算機", "calculator", "录音机", "浏览器", "瀏覽器", "browser",
        "联系人", "聯絡人", "contacts", "通讯录", "短信", "store", "应用市场", "应用商店", "钱包", "wallet", "搜索", "search",
    )
}
