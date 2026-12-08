package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.capability.Capability
import com.wangzan101.mika.core.capability.CapabilityKey
import com.wangzan101.mika.core.capability.CapabilityStatus
import com.wangzan101.mika.core.capability.PromptEnv
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.ToolContext

/**Small application capabilities (Design Draft §10.1): A fixed set of tools that does not change with the number of small applications; it will not be installed if there are no ports.*/
const val MINIAPP = "miniapp"

/**
 *A small application capability for a task. Tools only give run numbers, session, read-only and [RunSpec.miniappScope] via [port];[spec]。
 *[mentioned] Determine whether the name of a small application is mentioned in this sentence (whether to expand this group at the beginning)。
 */
internal class MiniAppCapability(
    val port: MiniAppPort,
    val spec: RunSpec,
    private val mentioned: (String) -> Boolean,
) : Capability {
    //Small application id → the improvement signal that appeared in this task (design draft §11.5), handed over to the port at the end of the task
    private val signals = LinkedHashMap<String, MutableSet<String>>()

    /**The tool records an improvement signal: `rejected_params` (parameter rejected), `raw_sql` (read-only SQL used).*/
    @Synchronized fun note(id: String, signal: String) {
        signals.getOrPut(id) { linkedSetOf() } += signal
    }

    @Synchronized private fun drain(): Map<String, Set<String>> = signals.mapValues { it.value.toSet() }.also { signals.clear() }

    //After the save of the data to be deleted was rejected (miniapp_needs_confirm), did the user answer the question? (Design draft §11.3: The model uses ask_user to ask the user before bringing it up.
    //confirmDestructive (restore). If the user rejects and then answers, the confirmDestructive will count this time; if it is counted once, it will be cleared, and the next time the data will be deleted, the question will be asked again.
    private var lossRefused = false
    private var answeredSinceRefusal = false

    /**A save of the data to be deleted is rejected: confirmDestructive only counts after the user has answered.*/
    @Synchronized fun lossRefused() {
        lossRefused = true
        answeredSinceRefusal = false
    }

    /**confirmDestructive does not count this time: the user answered after the last save of the data to be deleted was rejected.*/
    @Synchronized fun lossAgreed(): Boolean = lossRefused && answeredSinceRefusal

    /**The deletion of data that the user agreed to is saved: the consent is only used once and will be asked again the next time the data is deleted.*/
    @Synchronized fun lossSaved() {
        lossRefused = false
        answeredSinceRefusal = false
    }

    /**
   *Whose name is the row record written into the small application for this task (`_source`): The record `feed:<data source id>` is written for the data source, which is the same as the one written directly for the notification data source.，
   *The list shows "automatically recorded"; other records are `mika:<run number>`。
     */
    val writer: String get() = spec.miniappFeed?.takeIf { spec.miniappScope != null }?.let { "feed:$it" } ?: "mika:${spec.id.value}"

    /**
     *Run of the data source: If the fixed ending (English, with small application ID) in the target is not the user, the reply language will only be determined by the goal written by the data source itself.。
     *The value filled in the target in the page task (ask_mika) is uniformly removed by [com.wangzan101.mika.core.agent.UserWords], so you don’t need to worry about it here.。
     */
    override fun userWords(text: String): String = if (spec.miniappScope != null) Feeds.ownGoal(text) else text

    /**The user has answered (answered a follow-up question like ask_user).*/
    override fun onUserAnswered(ctx: ToolContext) {
        synchronized(this) { if (lossRefused) answeredSinceRefusal = true }
    }

    //Mini-application id → name, whether it was written by someone else: the writing result should indicate which mini-application it was written into, and if it was written by someone else, it should be marked as untrustworthy;
    //You don’t have to list it every time (the list will count the number of rows in each table)
    private val known = HashMap<String, IndexApp>()

    /**Jot it down as you go through the list.*/
    @Synchronized fun remember(apps: List<IndexApp>) {
        apps.forEach { known[it.id] = it }
    }

    /**List it again if you haven’t seen it in this task.*/
    @Synchronized private fun known(id: String): IndexApp? = known[id] ?: run {
        remember(port.list())
        known[id]
    }

    /**The name of the mini-application; use id if not available.*/
    fun nameOf(id: String): String = known(id)?.name ?: id

    /**
     *A small application imported from a directory: its description, forMika, and files are all written by others (Design Draft §4)。
     *If you have relisted and still can’t find the source, treat it as written by someone else: I would rather add an extra layer of marks than treat other people’s words as your own.。
     */
    fun foreign(id: String): Boolean = known(id)?.foreign ?: true

    /**The name may have changed after it was saved: write down the new one; the source is the one that was saved ([foreign]), no guessing.*/
    @Synchronized fun named(id: String, name: String, foreign: Boolean) {
        known[id] = known[id]?.copy(name = name, foreign = foreign) ?: IndexApp(id, name, "", emptyMap(), 0, 0, foreign)
    }

    override val id = MINIAPP
    override val folds = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = MiniAppGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(MINIAPP))) else emptyList()

    /**It starts right from the start: Run of the data source, dialogue bound to the mini-application, and this time the name of a certain mini-application is mentioned (Design Draft §10.1).*/
    override fun preload(task: String): Boolean =
        spec.miniappScope != null || runCatching { port.boundTo(spec.threadId) != null || port.list().also(::remember).any { mentioned(it.name) } }.getOrDefault(false)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    /**Improvement proposals are drafted only for tasks where users are present (interface, channel, MCP) (Design Draft §11.5, §10.2).*/
    override fun onTaskEnd(ctx: ToolContext) {
        val found = drain()
        if (spec.provenance.origin !in USER_PRESENT) return
        found.forEach { (app, s) -> runCatching { port.signals(app, s) } }
    }

    companion object {
        val KEY = CapabilityKey<MiniAppCapability>(MINIAPP)

        /**Sources of user presence (Design Draft §10.2): Triggers (data sources, timing) and subtasks do not count.*/
        val USER_PRESENT = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Mcp)
    }
}
