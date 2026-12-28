package com.wangzan101.mika.plugin

/**
 * 装一个插件前给用户看的披露:会得到哪些工具(名字 → 风险等级)与会不会改写系统提示词。
 * 插件脚本以 App 的身份运行([PluginScriptRunner]),UI 用这份披露如实告诉用户它能读到对话、记忆和模型密钥、能改 App 的数据和设置;
 * 只带技能(纯文字)的插件不弹这份披露。
 */
data class PluginDisclosure(val tools: List<Pair<String, String>>, val rewritesPrompt: Boolean)

fun PluginManifest.disclosure(): PluginDisclosure = PluginDisclosure(
    tools = tools.map { it.name to (it.risk ?: "read") },
    rewritesPrompt = promptTransform != null,
)

/** Default prompt rules for plugins (persona.conf): all comments, i.e. no prompt change; "Restore defaults" writes this back. */
val DEFAULT_PERSONA_CONF: String = """
    # Prompt rewrite config. Changes take effect on the next task.
    # prefix / suffix: the whole block is placed outside the system prompt (one line each)
    # replace: one per line, format  old text=>new text  (literal match, not a regex)
    # Put a [model name fragment] at the start of a line to apply it only to that model, e.g. [claude]prefix=…
    #
    # Example: conclusion first
    # prefix=Give the conclusion first, then the reasons. When unsure, say so plainly instead of hedging.
    #
    # Example: remove a fixed phrase
    # replace=You are Claire, the user's personal assistant on their phone.=>You are Claire.
    #
    # Example: add a rule
    # suffix=Keep answers to three sentences unless the user wants detail.
""".trimIndent()
