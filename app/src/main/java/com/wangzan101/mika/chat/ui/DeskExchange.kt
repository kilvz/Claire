package com.wangzan101.mika.chat.ui

import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.MarkdownText
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.launch

/**
 * Several lines in the conversation at the front desk (according to the prototype): the user's words (not reported in that round), the front desk's reply (the same light gray block as other answers, with a small tool label on the top)。
 *For tasks sent by the front desk, do not draw a card in the dialogue, look at the progress bar above the input box; when you are asked to handle it, there is a question card at the end of the dialogue; when reporting a file exported with a task, there is a file card in the line below。
 *row key with [chatItemKeys] one consistent。
 */
internal fun LazyListScope.deskExchange(
    index: Int, ex: Exchange, conversationId: String?, reduceMotion: Boolean, highlightKey: String?,
    joinedAbove: Boolean = false, joinedBelow: Boolean = false,
) {
    if (ex.goal.isNotEmpty()) item("u$index") {
        JumpHighlight(highlightKey == "u$index", reduceMotion) {
            UserBubble(ex.goal, conversationId, key = "u$index", edited = ex.edited, editHistory = ex.editHistory, turnIndex = index)
        }
    }
    item("r$index") {
        JumpHighlight(highlightKey == "r$index", reduceMotion) { DeskReply(ex, "r$index", conversationId, reduceMotion, joinedAbove, joinedBelow) }
    }
    // Report the line with the file exported by the background task (saved to "Download/Mika"), and a file card will appear under the task card.
    // Report the row of small applications created and written with background tasks: The small application card and "Already recorded... · Undo" appear under the task card.
    if (ex.miniapps.isNotEmpty()) item("ma$index") { com.wangzan101.mika.miniapp.ui.MiniAppCards(ex.miniapps) }
    if (ex.files.isNotEmpty()) item("f$index") {
        JumpHighlight(highlightKey == "f$index", reduceMotion) { FileCards(ex.files) }
    }
}

/**
 * If you reply from the front desk: light gray blocks, short ones with wide and long ones, add "I'm thinking" in three dots in the blocks when thinking, and say it while talking (with a cursor at the end));
 *After finishing speaking, the `/workspace/...` pictures and files (drawn pictures, made tables) cited in the reply are arranged under the block, and are the same as the answers to the task card.;
 *The report of that round (if there is no user) is the original result of the background task. The file is in the workspace of the sub-session of that task. Click it to go read。
 *The round that ended without saying a word (only orders were placed) made the whole business unfavorable.draw。
 */
@Composable
private fun DeskReply(ex: Exchange, key: String, conversationId: String?, reduceMotion: Boolean, joinedAbove: Boolean, joinedBelow: Boolean) {
    if (!deskReplyShown(ex)) return
    val c = MikaTheme.colors
    val text = ex.deskReply.orEmpty()
    val working = ex.status == ExchangeStatus.Working
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(bottom = if (joinedBelow) JoinedReplyGap else ReplyGap).testTag("desk-reply")) {
        ex.deskTool?.let { tool ->
            Text(
                tool, Modifier.padding(bottom = 4.dp).background(c.fill, MikaShapes.Chip).padding(horizontal = 8.dp, vertical = 1.dp),
                style = MikaType.Micro, color = c.ink3, maxLines = 1,
            )
        }
        when {
            text.isNotBlank() && working -> MarkdownText(text, AnswerText.copy(color = c.ink), Modifier.answerSurface(joinedAbove), streaming = true)
            text.isNotBlank() -> AnswerArea(key, text, Modifier.answerSurface(joinedAbove)) { MarkdownText(text, AnswerText.copy(color = c.ink)) }
            working -> Thinking(reduceMotion)
        }
        if (!working && remember(text) { outputRefsParsed(text).hasAttachments }) Box(Modifier.padding(top = 6.dp)) {
            val owner = ex.deskRef ?: conversationId
            OutputRefs(text, owner) { item ->
                val id = owner ?: return@OutputRefs
                scope.launch { if (!AttachFiles.openSent(context, id, item.path)) Toast.makeText(context, AttachCopy.GONE, Toast.LENGTH_SHORT).show() }
            }
        }
        if (ex.status is ExchangeStatus.Failed) {
            Text(stringResource(R.string.desk_reply_failed), Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink3)
        }
    }
}

/** Not speaking yet: three bobbing dots plus "Thinking" in a grey block. */
@Composable
private fun Thinking(reduceMotion: Boolean) {
    val c = MikaTheme.colors
    Row(Modifier.answerSurface(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThinkingDots(reduceMotion)
        Text(stringResource(R.string.desk_thinking), style = MikaType.Caption, color = c.ink3, maxLines = 1)
    }
}

/** The front desk is thinking: three small dots bobbing in turn; static when animation is off. */
@Composable
private fun ThinkingDots(reduceMotion: Boolean) {
    val c = MikaTheme.colors
    Row(
        Modifier.padding(vertical = 6.dp, horizontal = 2.dp).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(3) { i ->
            val phase = if (reduceMotion) 1f else rememberInfiniteTransition(label = "desk-think").animateFloat(
                0f, 1f,
                infiniteRepeatable(tween(600, easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset(i * 150)),
                label = "desk-think-$i",
            ).value
            Box(
                Modifier.size(6.dp).graphicsLayer {
                    alpha = 0.25f + 0.75f * phase
                    translationY = -3.dp.toPx() * phase
                }.background(c.ink3, CircleShape),
            )
        }
    }
}
