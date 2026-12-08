package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.model.TokenEstimate
import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.screen.observation.Untrusted
import java.util.concurrent.ConcurrentHashMap

/**
 *Mini-application index in the deployment context (Design Draft §10.2): One row for each mini-application `id · Name · forMika (60 characters cut off) · Table row number, table row number`，
 *Let the model know what mini-applications are available without adjusting the tool; actions and parameters are not listed, so use miniapp_open。
 *
 *Sorting: Names mentioned in this sentence → those used in the last 7 days (the more recently used, the earlier) → the rest (the more recently updated, the earlier), in the same file, press id。
 *If it is written by someone else (imported), start a new paragraph. The beginning of the paragraph should be marked as reference only, and the entire paragraph should be marked as untrustworthy. No more than [BUDGET_TOKENS] in entirety：
 *Place them line by line in the order above, stop if they cannot be placed, and write at the end how many are left. The budget is calculated as it is sent out (put on the shell given by the caller)，
 *So with this paragraph in mind, I would like to ask for a maximum budget of this much.。
 */
object MiniAppIndex {
    const val BUDGET_TOKENS = 600

    /**The front desk's budget: it is redrawn before each reply, as long as the name and purpose are recognized.*/
    const val DESK_BUDGET_TOKENS = 300
    const val FOR_MIKA_CHARS = 60
    private const val RECENT_MS = 7L * 24 * 3600 * 1000
    private val SPACES = Regex("\\s+")

    /**
     * No applet is null. [bound] is the small application bound to this conversation: its business card is connected behind the index by the App, and it is not ignored here.
     *(The parameters are retained and are consistent with the interface in §10.2 of the design draft). [wrap] is the shell that is used when sending this paragraph to the model (the label of the opening context)，
     *The budget is calculated together with the casing; I used `ContextBuilder.miniAppIndex` at the beginning, which has been set up.。
     */
    fun render(
        apps: List<IndexApp>,
        task: String,
        nowMs: Long,
        budgetTokens: Int = BUDGET_TOKENS,
        @Suppress("UNUSED_PARAMETER") bound: String? = null,
        wrap: (String) -> String = { it },
    ): String? {
        return fit(apps, task, nowMs, budgetTokens, wrap) { kept, dropped -> text(kept, dropped, ::line, "miniapp.index_more") }
    }

    /**
   *The one given to the front desk (the front desk only talks and does not adjust the small application tools): `name · forMika` for each line, no id and number of lines are given; sort and write a new paragraph for others、
     *I can't bear to write down a few more, all the same as [render], but miniapp_open is not mentioned. No applet is null。
     */
    fun desk(apps: List<IndexApp>, said: String, nowMs: Long, budgetTokens: Int = DESK_BUDGET_TOKENS): String? =
        fit(apps, said, nowMs, budgetTokens, { it }) { kept, dropped -> text(kept, dropped, ::deskLine, "miniapp.desk_index_more") }

    private fun fit(apps: List<IndexApp>, task: String, nowMs: Long, budgetTokens: Int, wrap: (String) -> String,
        text: (List<IndexApp>, Int) -> String): String? {
        if (apps.isEmpty()) return null
        val ordered = apps.sortedWith(order(task, nowMs))
        val kept = mutableListOf<IndexApp>()
        //If it exceeds the budget, it will not be added (do not jump to find a shorter one): the ones that are put in are always the first ones.
        for (app in ordered) {
            val trial = kept + app
            if (TokenEstimate.of(wrap(text(trial, ordered.size - trial.size))) > budgetTokens) break
            kept += app
        }
        return text(kept, ordered.size - kept.size)
    }

    private fun order(said: String, nowMs: Long): Comparator<IndexApp> {
        val task = PageValues.plain(said)
        fun rank(a: IndexApp) = when {
            a.name.isNotBlank() && task.contains(a.name.trim(), ignoreCase = true) -> 0
            a.usedMs > 0 && nowMs - a.usedMs <= RECENT_MS -> 1
            else -> 2
        }
        //The order in the same file: the used ones are according to the time used, the others are according to the update time, the newer is the earlier; the time mentioned in the words is not the same as the time
        fun recency(a: IndexApp) = when (rank(a)) {
            1 -> -a.usedMs
            2 -> -a.updatedMs
            else -> 0L
        }
        return compareBy<IndexApp>({ rank(it) }, { recency(it) }, { it.id })
    }

    /**One's own comes first; another paragraph is written by someone else; [dropped] is the total number of items that have not been dropped in the two paragraphs.*/
    private fun text(kept: List<IndexApp>, dropped: Int, line: (IndexApp) -> String, moreKey: String): String {
        val foreign = kept.filter { it.foreign }.map(line)
        return buildList {
            addAll(kept.filterNot { it.foreign }.map(line))
            if (foreign.isNotEmpty()) {
                add(Feedback["miniapp.index_foreign"])
                add(Untrusted.wrap(foreign.joinToString("\n")))
            }
            if (dropped > 0) add(Feedback.format(moreKey, "count" to dropped))
        }.joinToString("\n")
    }

    /**A small application is one line: the name and line breaks in forMika are separated into spaces; empty paragraphs are not written.*/
    private fun line(app: IndexApp): String {
        val tables = app.tables.entries.joinToString(", ") { (t, n) -> "$t $n" }
        return listOf(app.id, flat(app.name), clip(flat(app.forMika)), tables).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /**One line from the front desk copy: name and truncated forMika.*/
    private fun deskLine(app: IndexApp): String =
        listOf(flat(app.name), clip(flat(app.forMika))).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun flat(s: String) = s.replace(SPACES, " ").trim()

    /**Truncated to [FOR_MIKA_CHARS] by word (code point) number, truncated and followed by ellipses; surrogate pairs are not split.*/
    private fun clip(s: String): String {
        if (s.codePointCount(0, s.length) <= FOR_MIKA_CHARS) return s
        return s.substring(0, s.offsetByCodePoints(0, FOR_MIKA_CHARS)) + "…"
    }
}

/**
 *The list of mini-applications ([MiniAppIndex.desk]) required by the front desk before adjusting the model every time is taken from here: Register and read every time, and create, rename, delete, and change versions can be seen next time；
 *ForMika of each small application is remembered by "id + current version" - the saved version directory will not be changed, and the same version does not need to be reread every time.。
 *If you can't read it, don't remember it. You can read it next time; if you don't register it, forget it.。
 */
class DeskApps(private val store: MiniAppStore) {
    private val forMika = ConcurrentHashMap<Pair<String, Int>, String>()

    fun list(): List<IndexApp> {
        val entries = store.list()
        forMika.keys.retainAll(entries.mapTo(HashSet()) { it.id to it.version })
        return entries.map { e ->
            val key = e.id to e.version
            val note = forMika[key]
                ?: runCatching { store.manifest(e.id, e.version).forMika }.getOrNull()?.also { forMika[key] = it }
            IndexApp(e.id, e.name, note.orEmpty(), emptyMap(), e.usedMs, e.updatedMs, foreign = e.origin != AppOrigin.Own)
        }
    }
}
