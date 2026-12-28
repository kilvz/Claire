package com.wangzan101.mika.task

import com.wangzan101.mika.core.prompt.Prompts

/**
 * Test model to distinguish "a step of the task main flow" from "a separate background ask" (title generation, stop-handoff writing, intent judging, ending scoring, task stages...).
 *
 * Don't compare the whole prompt verbatim: side-call prompts get language instructions appended before or after, or examples swapped to another language, so a verbatim comparison breaks as soon as anything changes,
 * and the unrecognized ask would consume a step the script intended for the main flow, shifting the whole sequence after it. So recognize by structure here:
 * - Main-flow system prompts all start with the identity description ([com.wangzan101.mika.core.agent.SystemPrompt.identity]),
 *   the form of address can change, so take the part after it;
 * - A side-call request is recognized by the first sentence of its role prompt (language instructions and examples are never in the first sentence).
 * Adding a new kind of side-call request needs no registration here: it isn't the main flow, [reply] gives it an answer that yields no result, and the caller falls back to its default behavior as usual.
 */
object SideCalls {
    private val MAIN_MARK by lazy { Prompts.system("identity").substringAfter("{{assistant}}").lineSequence().first().trim() }

    /** A step of the task main flow (the kind the script feeds). */
    fun isMain(system: String): Boolean = MAIN_MARK in system

    /** Whether this is the ask for role [role] (prompts/roles/[role].md). */
    fun isRole(system: String, role: String): Boolean = head(role) in system

    /** Fixed replies for side-call requests: the minimal parseable reply for each; anything else gets empty JSON, which callers treat as "no result". */
    fun reply(system: String): String = when {
        isRole(system, "task_stages") -> "[]"
        isRole(system, "conversation_title") -> "测试对话"
        isRole(system, "intent_gate") -> "ACT"
        else -> "{}"
    }

    private fun head(role: String) = Prompts.role(role).lineSequence().first { it.isNotBlank() }.trim()
}
