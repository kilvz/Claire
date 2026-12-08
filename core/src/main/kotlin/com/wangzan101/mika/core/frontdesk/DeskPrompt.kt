package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.prompt.PersonaPrompt
import com.wangzan101.mika.core.prompt.Prompts

/**
 * The persona the front desk uses, the same set as background tasks: [assistant] is the assistant's name (Claire by default), [layer] is the assembled persona layer
 * ([PersonaPrompt.layer], null when no persona is selected or everything is default).
 */
data class DeskPersona(val assistant: String = PersonaPrompt.DEFAULT_NICKNAME, val layer: String? = null)

/**
 * The front desk's system prompt: one for talking to the user, one for speaking for the owner on a call.
 * Spoken contexts (voice calls, phone calls) prepend [LlmBrain.SPOKEN_STYLE];
 * the phone version fills in this call's task brief and call rules verbatim; even {{…}} inside is kept as written.
 */
object DeskPrompt {
    /**
     * 和用户本人说话的前台提示词;[spoken] 为真时要求按朗读的方式写回复。分层和后台一样:
     * 角色说明(称呼进第一句)→ 改了称呼时的说明(`persona/renamed.md`)→ 人格层 → 任务工具索引。
     * 同一套人格逐字节一样;默认人格时没有中间两层。
     *
     * [toolIndex] 是任务那边能用的工具清单,由调用方从装配层现生成后传进来
     * ([com.wangzan101.mika.core.assembly.DeskToolIndex]):前台这边按规矩不认识能力,索引每次一样,
     * 提示词缓存不受影响。传空串(或不传)就不带这一段。
     */
    fun user(spoken: Boolean, persona: DeskPersona = DeskPersona(), toolIndex: String = ""): String {
        // 称呼落在人格围栏之外,这里自己再清洗一遍,不指望调用方洗过
        val name = PersonaPrompt.nickname(persona.assistant)
        val body = listOfNotNull(
            Prompts.fill(Prompts.role("front_desk"), mapOf("assistant" to name)),
            if (name == PersonaPrompt.DEFAULT_NICKNAME) null else Prompts.fill(Prompts.read("persona/renamed.md"), mapOf("assistant" to name)),
            persona.layer,
            toolIndex.ifBlank { null },
        ).joinToString("\n\n")
        return if (spoken) LlmBrain.SPOKEN_STYLE + "\n\n" + body else body
    }

    /** The front-desk prompt for phone calls: [brief] is this call's task brief and [policy] the call rules, both filled in verbatim. */
    fun phone(brief: String, policy: String): String =
        LlmBrain.SPOKEN_STYLE + "\n\n" +
            Prompts.fill(Prompts.role("front_desk_phone"), mapOf("brief" to brief, "policy" to policy))
}
