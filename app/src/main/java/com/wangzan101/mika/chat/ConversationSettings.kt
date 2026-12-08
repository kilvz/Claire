package com.wangzan101.mika.chat

import com.wangzan101.mika.settings.ModelChoice

/**
 *A session's own run settings, stored in `<id>.settings.json` of the session directory。
 *[main] is null, which means following the global main model; [effort] is the thinking gear of the main model, and null means following the global settings. Conversation settings only affect the next session service。
 */
data class ConversationSettings(
    val main: ModelChoice? = null,
    val effort: String? = null,
)
