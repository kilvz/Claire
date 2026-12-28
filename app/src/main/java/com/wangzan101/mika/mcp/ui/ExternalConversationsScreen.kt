package com.wangzan101.mika.mcp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationSummary
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.chat.ui.conversationTime
import com.wangzan101.mika.chat.ui.originLabel
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold

/**
 * "Other AIs' conversations": conversations where another AI has spoken (the first message went through it), plus old conversations opened by the CLI (starting with `mcp-`), newest first.
 * One row per conversation: title, with who it went through and when written below; tap to return to the chat page and open it. The conversation itself is the record; no separate log is stored here.
 */
@Composable
internal fun ExternalConversationsScreen(
    conversations: List<ConversationSummary>,
    onOpen: ((String) -> Unit)?,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val now = System.currentTimeMillis()
    PageScaffold(stringResource(R.string.mcp_external_title), onBack) {
        GroupCard(Modifier.testTag("external-conversations"), note = stringResource(R.string.mcp_external_foot)) {
            if (conversations.isEmpty()) ListRow(null, stringResource(R.string.mcp_external_empty), first = true)
            conversations.forEachIndexed { i, s ->
                val sub = listOfNotNull(originLabel(s.origin), s.updatedAt.takeIf { it != 0L }?.let { conversationTime(it, now) }).joinToString(" · ")
                ListRow(
                    null, ChatCopy.plainTitle(s.title), sub, first = i == 0, titleMaxLines = 1,
                    onClick = onOpen?.let { open -> { open(s.id) } },
                    modifier = Modifier.testTag("external-conversation-$i"),
                )
            }
        }
    }
}

/** Conversations that another AI (or the CLI) has been in, newest first; archived ones included. */
internal fun externalConversations(all: List<ConversationSummary>): List<ConversationSummary> =
    all.filter { it.origin != null }.sortedByDescending { it.updatedAt }
