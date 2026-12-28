package com.wangzan101.mika.chat

import com.wangzan101.mika.settings.ModelChoice

/**
 *A session's own run settings, stored in `<id>.settings.json` of the session directory。
 * [main] and [effort] take effect on the next task, [autoRead] takes effect when an answer completes. When a field is null, it follows the global setting.
 */
data class ConversationSettings(
    val main: ModelChoice? = null,
    val effort: String? = null,
    val autoRead: Boolean? = null,
) {
    fun shouldAutoRead(voiceReady: Boolean, global: Boolean): Boolean = voiceReady && (autoRead ?: global)
}
