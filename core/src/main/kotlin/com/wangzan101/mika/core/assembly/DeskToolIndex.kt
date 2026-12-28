package com.wangzan101.mika.core.assembly

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.AgentTool

/**
 *Task tool index visible at the front desk: tools that can be used for a task, grouped by ability (the order is the same as [allTools])。
 *It is generated directly from the tool declaration, and the addition, deletion, name change, and description change of the tool are automatically followed without having to copy another one by hand.。
 *
 *The index lives on the assembly layer: the front desk (core/frontdesk) does not recognize capabilities according to the rules. Only here recognizes several capabilities at the same time.。
 *Front desk prompt word [com.wangzan101.mika.core.frontdesk.DeskPrompt.user] This word is passed in by the caller。
 *
 *The tool in hand for a certain task is calculated based on its own [com.wangzan101.mika.core.tool.ToolDispatcher.definitions] at the beginning,
 * There is no certain task in the front desk, and the complete set of statements is used. [allTools] (the source of definitions): This is "what can be done",
 *The exact number of items obtained from a certain task is determined by the task's own settings.。
 *
 *Each group is only given a short description of the entry tool (calling it will bring out the entire group), and the rest is just a name: all descriptions cost three to four thousand tokens,
 *Every request to the front desk comes with an unworthy token (see #1092 for one or two thousand tokens). The short description of the entry is `prompts/entries/<tool name>.md`
 *The first sentence is the same as what you see when the background task collects that group.。
 *
 *The same tool list will always generate the same words: the prefix of the system prompt word is stable, and the prompt word cache is not affected。
 */
object DeskToolIndex {
    /**This paragraph is knowledge, not a tool that can be adjusted by the front desk; the title makes this point again.*/
    private const val HEADING = "Work tools (what a task you dispatch can use; you cannot call them yourself):"

    /**A description can only be this long at most; the short descriptions at the entrance are all very short, so prevent writing them here in the future.*/
    private const val MAX_LINE_CHARS = 300

    /**
     *The description of each ability in the index. When adding a new ability, the test will point out which one is missing; if it is missing, the ability ID will be returned and there will be no title.。
     *Ability id See the constants of each ability (mobile phone, web page, sandbox...), the core's own tools do not have ability id (null)。
     */
    private val LABELS: Map<String?, String> = mapOf(
        null to "General (task basics: questions, memory, knowledge, web search, scheduling, Claire itself)",
        "phone" to "Phone (apps on the phone's virtual display)",
        "web" to "Web (Claire's built-in browser)",
        "sandbox" to "Linux sandbox (shell, files, scripts)",
        "audio" to "Audio (speech and sound files)",
        "transcribe" to "Transcription",
        "image" to "Images",
        "video" to "Video",
        "miniapp" to "Mini apps",
        "root" to "Root commands (rooted phones only)",
        "calls" to "Phone calls",
        "phonedata" to "Phone data (SMS, contacts, calendar, health, files)",
        "device_files" to "Device folders (folders the user granted)",
        "channel_owner" to "Owner chat push: WeChat / Telegram / Discord / Slack (only when the task is asked to send to the user)",
        "skydive" to "ChatGPT Skydive (hands phone-screen work to the user's ChatGPT Skydive; only when signed in)",
    )

    /**The entire index; generated when it is used for the first time, and will be the same byte by byte thereafter. It is used by other modules, so it is public.*/
    val text: String by lazy { render(allTools()) }

    /**Press [tools] to calculate now (use other tools table for testing); group by the first appearance of ability.*/
    internal fun render(tools: List<AgentTool>): String {
        val groups = LinkedHashMap<String?, MutableList<AgentTool>>()
        tools.forEach { groups.getOrPut(it.capability) { mutableListOf() } += it }
        return buildString {
            append(HEADING)
            groups.forEach { (capability, members) ->
                append("\n\n").append(label(capability)).append(':')
                members.forEach { tool ->
                    append("\n- ").append(tool.name)
                    entryLine(tool)?.let { append(" — ").append(it) }
                }
            }
        }
    }

    /**The test verifies each ability.*/
    internal fun label(capability: String?): String = LABELS[capability] ?: capability ?: "Other"

    internal fun knownCapabilities(): Set<String?> = LABELS.keys

    /**Entry tools use their short description; other tools only list names.*/
    private fun entryLine(tool: AgentTool): String? =
        if (tool.entry == null) null else firstSentence(Prompts.entry(tool.name))

    /**The first sentence; if there is no period at the end, the entire paragraph (still does not exceed [MAX_LINE_CHARS]).*/
    private fun firstSentence(text: String): String {
        val sentence = SENTENCE.find(text)?.groupValues?.get(1) ?: text
        val line = sentence.replace(WHITESPACE, " ").trim()
        if (line.length <= MAX_LINE_CHARS) return line
        val cut = line.takeWhole(MAX_LINE_CHARS)
        return cut.substringBeforeLast(' ', cut).trimEnd() + "…"
    }

    /**Periods, question marks, and exclamation points are followed by blanks or endings; decimals and dots in paths do not count.*/
    private val SENTENCE = Regex("""^(.+?[.!?])(?:\s|$)""", RegexOption.DOT_MATCHES_ALL)
    private val WHITESPACE = Regex("""\s+""")
}
