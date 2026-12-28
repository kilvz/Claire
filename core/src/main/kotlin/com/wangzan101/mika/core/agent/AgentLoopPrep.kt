package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.screen.observation.Place
import com.wangzan101.mika.core.screen.observation.PlaceKind
import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.learn.knowledge.AppCandidates
import com.wangzan101.mika.core.learn.knowledge.ChannelAdvisor
import com.wangzan101.mika.core.learn.knowledge.KnowledgeEntry
import com.wangzan101.mika.core.learn.memory.MemoryContext
import com.wangzan101.mika.core.learn.memory.ProfileContext
import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.learn.knowledge.toolsNote
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.proactive.ObservedContext
import com.wangzan101.mika.core.run.record.Redactor
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.RunInbox
import com.wangzan101.mika.core.learn.replay.RouteAnchors
import com.wangzan101.mika.core.screen.map.ScreenMapRender
import com.wangzan101.mika.core.screen.uistate.interfaces
import kotlinx.coroutines.CancellationException
import com.wangzan101.mika.core.general.HISTORY_READ
import com.wangzan101.mika.core.general.VIEW_USER_SCREEN
import com.wangzan101.mika.core.agent.AgentLoop.LoopHistory
import com.wangzan101.mika.core.agent.AgentLoop.LoopOpening
import com.wangzan101.mika.core.agent.AgentLoop.Companion.APP_CANDIDATES_STATE
import com.wangzan101.mika.core.agent.AgentLoop.Companion.STEER_MARKER

// Agent loop: opening and history preparation, knowledge injection, runtime state and steer assembly
internal suspend fun AgentLoop.prepareOpening(raw: String, rawPrior: List<Turn>): LoopOpening {
    // The screen the user sent: given in full for this sentence (the words, screenshots, details), condensed into one line for earlier turns; everything below uses this rewritten sentence
    val shots = UserScreenTurns(userScreens, zone, tools.seesImages, canAskVision = !tools.seesImages && tools.vision != null && tools.definitions().any { it.name == VIEW_USER_SCREEN },
        image = { tools.modelImage(it, null) }, seen = tools::noteUserScreen).also { screens = it }
    user.answerText = shots::asText
    val opening = shots.render(raw)
    val task = opening?.said ?: raw
    taskText = task
    latestWords = ownWords(raw, opening)
    val priorTurns = shots.collapse(rawPrior)
    // The notification-reminder turn has no user words, so it does not count as "what the user said in earlier turns"
    earlierGoals = priorTurns.filterNot(NoticeTurn::isNotice).map { it.userText }
    // The user's own words in earlier turns also count as something the user said: "remember the address just mentioned" can refer to an address from the previous turn
    earlierGoals.forEach { utterances?.addEarlier(UserWords.said(it, tools)) }
    // Tasks dispatched from the front desk: the user said it in the front desk conversation, so those words count too
    deskWords.forEach { utterances?.addEarlier(UserWords.said(it, tools)) }
    val context = Conversation.context(priorTurns)
    // Only "the user's explicit confirmation in the previous turn + the assistant's suggestion/question in the turn before that" may be referenced across turns by memory_save; earlier turns and the assistant's original text are not included.
    val confirmation = rawPrior.lastOrNull()
    val proposal = rawPrior.dropLast(1).lastOrNull()
    // Do not open this exception when the conversation contains notification reminders (third-party text): a reminder turn itself ends with a question, and the user replying "ok" cannot be grounds for quoting notification content.
    // All stored turns are considered: even several turns after a reminder, the assistant's answer may still be relaying the notification.
    // Nor when this task carries an "obtained from notifications" block: the previous turn's suggestion may have been based on that block, so the user replying "ok"
    // must not turn what is in it into a memory of "what the user said". What the user states explicitly (present in this turn's own words) can still be remembered.
    if (confirmation != null && proposal != null && !NoticeTurn.tainted(rawPrior) && observed == null) {
        utterances?.addPreviousConfirmation(UserWords.said(confirmation.userText, tools), proposal.outcome, proposal.status)
    }
    utterances?.add(UserWords.said(opening?.words ?: raw, tools))
    // Memory block: after the conversation context and before the task text; the entries used are recorded by code
    usedMemory = emptyList()
    // If the memory file could not be read last time (the keystore was temporarily unavailable), read it again; if it still cannot be read, this run goes without memory
    // The product path uses Auto: if the total amount of memory fits, inject all of it (so retrieval misses nothing); only fall back to retrieval when it does not fit
    val block = memory?.takeIf { it.reloadIfNeeded() }?.let {
        MemoryContext.build(it.items.value, PageValues.plain(task), priorTurns.lastOrNull()?.userText?.let(PageValues::plain), tools.legacy::rewrite,
            mode = MemoryContext.Mode.Auto, contextTokens = model.capabilities.contextTokens)
    }
    if (block?.message != null) {
        usedMemory = block.usedIds
        memory?.markUsed(block.usedIds)
        emit(RunEvent.MemoryUsed(now(), block.usedIds))
    }
    return LoopOpening(task, priorTurns, opening, context, block?.message)
}

internal suspend fun AgentLoop.prepareHistory(opening: LoopOpening): LoopHistory {
    val installed = try { installedApps() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    val labels = installed.toMap()
    openingMark("apps")
    //Use the original words to search for apps, knowledge, and skills by word (the mark of the page value of the small application is removed, see PageValues); the opening.task is still handed over to the model.
    val words = PageValues.plain(opening.task)
    val matched = knowledge?.matchTask(words, Int.MAX_VALUE, installed).orEmpty()
    openingMark("knowledge")
    stages?.prepare(latestWords, installed, matched)
    openingMark("stages")
    //The words may refer to the installed App: If the knowledge entry has already given the package name, do not give it again.
    val candidates = AppCandidates.resolve(words, installed, appKinds,
        covered = matched.flatMap { it.packages }.toSet(),
        otherNames = matched.flatMap { listOf(it.display, it.name) + it.aliases }).also { c ->
        if (c.isNotEmpty()) emit(RunEvent.State(now(), APP_CANDIDATES_STATE, c.joinToString(",") { it.pkg }))
    }
    openingMark("candidates")
    val index = if (skills != null && recommendSkills) GuideRecommender.index(skills, words, model.capabilities.contextTokens) else null
    val start = ctx.start(
        opening.task, priorTurns = opening.context?.let { (it.parts.single() as Part.Text).text }?.let { prior ->
            // Say a word when what earlier turns read can be looked up (only for turns that have a recorded run, and when history_read is provided)
            if (tools.definitions().any { it.name == HISTORY_READ }) Feedback.format("history_hint", "turns" to prior) else prior
        },
        memory = listOfNotNull(ProfileContext.render(profileSnapshot), opening.memoryMessage).takeIf { it.isNotEmpty() }?.joinToString("\n\n"),
        observed = observed,
        deskNote = deskNote,
        taskSource = taskSourceNote(provenance.origin),
        channel = listOfNotNull(if (knowledge != null) channelLine(matched) else null, AppCandidates.line(candidates)).joinToString("\n").ifEmpty { null },
        knowledge = matched, knowledgeNote = toolsNote(tools.scriptsOffered()), withLinks = flags.deepLinks,
        miniapps = miniapps,
        skillsIndex = index,
        taskImages = opening.screen?.images.orEmpty(), screens = opening.screen?.details.orEmpty(),
    )
    val history = start.messages.toMutableList()
    openingMark("context")
    //For the paragraph "obtained from the notice": write down one stroke (only the length). Even if you give it, don’t see if you can let it go in the end.
    observed?.let { emit(RunEvent.State(now(), ObservedContext.RUN_STATE, it.length.toString())) }
    start.knowledge.filter { it.trial }.forEach { emit(RunEvent.State(now(), "knowledge_trial_used", it.name)) }
    //Links are only given when open_link is available, and only those copies that are really given to the model are released.
    if (flags.deepLinks) start.knowledge.forEach { tools.allowLinks(it) }
    return LoopHistory(history, labels)
}

/** The task was not said by the user on the spot in the conversation: dispatched from the computer via MCP, or triggered by automation or a scheduled task — add a note; the rest (sent by the user in the conversation or a chat channel, subtasks) carry none. */
internal fun taskSourceNote(origin: RunOrigin): String? = when (origin) {
    RunOrigin.Mcp -> Feedback["task_source.mcp"]
    RunOrigin.Trigger -> Feedback["task_source.trigger"]
    RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Child -> null
}

/** Add the reference material for the foreground app/site to the history (deterministically, without guessing from keywords); skills are all listed at the opening, so nothing is added here. For apps with screen maps, a section of the page structure is appended along with APP.md. */
internal suspend fun AgentLoop.injectKnowledge(history: MutableList<Message>, e: KnowledgeEntry?, pkg: String?) {
    ctx.knowledge(e, toolsNote(tools.scriptsOffered()), flags.deepLinks)?.let { m ->
        if (flags.deepLinks) tools.allowLinks(e!!)
        history += m
        if (e?.trial == true) emit(RunEvent.State(now(), "knowledge_trial_used", e.name))
    }
    // The screen map is attempted only once: deduplication comes first, so if it is not wired up, already tried, or there is no map, neither the screen nor the disk is read again
    if (pkg == null || screenMaps == null || !ctx.firstScreenMapAttempt(pkg)) return
    val graph = screenMaps.load(pkg)
    if (graph == null || graph.nodes.isEmpty()) return
    val skeleton = tools.interfaces.peek()?.let { s -> RouteAnchors.texts(s).toSet() }
    ScreenMapRender.renderMapFor(graph, skeleton)?.let { map ->
        history += ctx.screenMap(pkg, map)
    }
}

/**
 * This step's runtime state is appended to the end of the last message of this step (the one not yet sent), and is
 * pruned and folded together with this step; messages already sent are never modified, so the request prefix only
 * grows monotonically. If the last message is an assistant message (which does not happen in the normal flow), a
 * separate one is appended.
 * The web version is read from the version actually used by the browser's current tab.
 */
internal suspend fun AgentLoop.appendRuntimeState(history: MutableList<Message>, place: Place?, labels: Map<String, String>, step: Int, pending: String?) {
    val mode = if (place?.kind == PlaceKind.Site) tools.placeMode() else null
    val state = ctx.runtimeState(place, place?.name?.let(labels::get), mode, step, maxSteps, now(), latestWords,
        listOfNotNull(pending, stages?.hint()).takeIf { it.isNotEmpty() }?.joinToString("\n"))
    val last = history.lastOrNull()
    if (last == null || last.role == Role.Assistant) history += Message(Role.User, listOf(state), Author.Mika)
    else history[history.lastIndex] = last.copy(parts = last.parts + state)
}

/**
 * The characters the user typed in this sentence: the screen block, the browser page block, the quoted passage and
 * the attachment lines are all removed in order (see [UserWords.typed]; when several are present all are removed), and
 * when none is present it is the original text; it is empty when only a screen, only a quoted passage, only selected
 * text, or only attachments were sent.
 * The sentence given to the model carries fixed English blocks and the steer marker, and may be followed by runtime
 * state, so it cannot be used to judge which language the user is using.
 */
internal fun AgentLoop.ownWords(raw: String, shown: UserScreenTurns.Rendered?): String = UserWords.typed(shown?.words ?: raw, tools)

internal suspend fun AgentLoop.channelLine(matched: List<KnowledgeEntry>): String? {
    val facts = channelFacts ?: return null
    val f = try { facts() } catch (e: CancellationException) { throw e } catch (e: Exception) { return null }
    return ChannelAdvisor.line(matched, tools.skillCatalog, f)
}

/**
 * A steer is an independent real user line; it is only appended between two steps and never rewrites messages already
 * sent to the model.
 * When a steer carries the user's current screen, it is rewritten just like the opening text: the words together with
 * screenshots, followed by the screen details.
 */
internal suspend fun AgentLoop.appendSteers(history: MutableList<Message>, inbox: RunInbox?): Boolean =
    appendSteers(history, inbox?.takeSteers().orEmpty())

internal suspend fun AgentLoop.appendSteers(history: MutableList<Message>, updates: List<RunInbox.UserSteer>): Boolean {
    updates.forEach { update ->
        val shown = screens?.render(update.text)
        val words = ownWords(update.text, shown)
        if (words.isNotBlank()) latestWords = words
        history += Message(Role.User, listOf(Part.Text("$STEER_MARKER\n${shown?.said ?: update.text}")) + shown?.images.orEmpty(), Author.User)
        shown?.details?.forEach { (source, body) -> history += ctx.userScreen(source, body) }
        utterances?.add(UserWords.said(shown?.words ?: update.text, tools))
        emit(RunEvent.State(now(), RunEvent.State.STEER_RECEIVED, RunEvent.clip(Redactor.text(update.messageId))))
    }
    return updates.isNotEmpty()
}
