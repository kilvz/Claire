package com.wangzan101.mika.assistant.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.AssistantUi
import com.wangzan101.mika.capsule.CapsuleTalk
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.voice.HoldToTalk

/** Holding down the microphone for this long is considered holding to speak; shorter is pressing (to start/end dictation).*/
private const val HOLD_MS = 300L

/**
 *The default digital assistant's panel: Spread at the bottom of the window provided by the system to the assistant, click on the blank space above to close it. The top line is this screen (thumbnail, App name, optional;
 *The anti-screenshot page only says that screenshots cannot be taken; Apps in the banned list are asked first to see if they can be released), in the middle are the words "listening" and prompts, and at the bottom are input boxes, microphones, and text boxes. Send。
 */
@Composable
internal fun AssistantPanel(
    ui: AssistantUi,
    talk: CapsuleTalk,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
    onMicTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onShareChoice: (Int) -> Unit,
    onOpenMika: () -> Unit,
) {
    val colors = MikaTheme.colors
    val none = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))
            .clickable(interactionSource = none, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(10.dp)
                .clip(RoundedCornerShape(24.dp)).background(colors.surface)
                .clickable(interactionSource = none, indication = null) {}
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag("assistant-panel"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name), style = MikaType.BodyStrong, color = colors.ink)
                Spacer(Modifier.weight(1f))
                Icon(
                    MikaIcons.Close, stringResource(R.string.cancel), tint = colors.ink3,
                    modifier = Modifier.size(22.dp).clickable(onClick = onDismiss),
                )
            }
            ScreenRow(ui, onShareChoice)
            Heard(ui, talk, onOpenMika)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.weight(1f).clip(MikaShapes.Chip).background(colors.fill)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (ui.draft.isEmpty()) Text(stringResource(R.string.assistant_hint), style = MikaType.Body, color = colors.ink3)
                    BasicTextField(
                        ui.draft, { ui.draft = it },
                        textStyle = MikaType.Body.copy(color = colors.ink),
                        cursorBrush = SolidColor(colors.accent),
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).testTag("assistant-input"),
                    )
                }
                MicButton(talk, onMicTap, onHoldStart, onHoldEnd)
                val canSend = ui.draft.isNotBlank() || (ui.screen != null && ui.attach && ui.shareBlocked == null) || ui.collecting
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(if (canSend) colors.accent else colors.fill)
                        .clickable(enabled = canSend, onClick = onSend).testTag("assistant-send"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MikaIcons.Up, stringResource(R.string.chat_send), tint = if (canSend) colors.onAccent else colors.ink3, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun ScreenRow(ui: AssistantUi, onShareChoice: (Int) -> Unit) {
    val colors = MikaTheme.colors
    if (ui.collecting) {
        Text(stringResource(R.string.assistant_screen_reading), style = MikaType.Caption, color = colors.ink3)
        return
    }
    val screen = ui.screen ?: return
    val app = screen.shot.screen.app
    ui.shareBlocked?.let { (_, label) ->
        Text(stringResource(R.string.assistant_share_blocked, label), style = MikaType.Caption, color = colors.ink2)
        Row {
            TextButton({ onShareChoice(1) }) { Text(stringResource(R.string.appaccess_share_allow)) }
            TextButton({ onShareChoice(2) }) { Text(stringResource(R.string.appaccess_share_unblock)) }
        }
        return
    }
    if (screen.shot.screen.blocked) {
        Text(stringResource(R.string.assistant_screen_blocked, app), style = MikaType.Caption, color = colors.ink3)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        screen.thumb?.let {
            Image(
                it, null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 36.dp, height = 64.dp).clip(MikaShapes.Micro)
                    .background(colors.fill),
                alpha = if (ui.attach) 1f else 0.35f,
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            stringResource(if (ui.attach) R.string.assistant_screen_of else R.string.assistant_screen_dropped, app),
            style = MikaType.Caption, color = if (ui.attach) colors.ink2 else colors.ink3,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        TextButton({ ui.attach = !ui.attach }) {
            Text(stringResource(if (ui.attach) R.string.assistant_screen_remove else R.string.assistant_screen_add))
        }
    }
}

/** The words you are listening to (press and hold to speak, click to dictate are all displayed here), or a prompt.*/
@Composable
private fun Heard(ui: AssistantUi, talk: CapsuleTalk, onOpenMika: () -> Unit) {
    val colors = MikaTheme.colors
    val state by talk.hold.state.collectAsState()
    when (val s = state) {
        is HoldToTalk.State.Listening -> Text(
            (s.stable + s.tail).ifBlank { stringResource(R.string.voice_listening) + "…" },
            style = MikaType.Body, color = colors.ink, maxLines = 4, overflow = TextOverflow.Ellipsis,
        )
        HoldToTalk.State.Converting -> Text(stringResource(R.string.voice_converting), style = MikaType.Caption, color = colors.ink3)
        else -> ui.note?.let {
            Text(
                it, style = MikaType.Caption, color = colors.warn,
                modifier = if (ui.noteOpensMika) Modifier.clickable(onClick = onOpenMika) else Modifier,
            )
        }
    }
}

/** Microphone: press and hold to speak, release to speak; click once to start dictation, click again to end (words enter the input box).*/
@Composable
private fun MicButton(talk: CapsuleTalk, onTap: () -> Unit, onHoldStart: () -> Unit, onHoldEnd: () -> Unit) {
    val colors = MikaTheme.colors
    val listening = talk.active && !talk.released
    val desc = stringResource(R.string.assistant_mic)
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (listening) colors.accent else colors.fill)
            .semantics { contentDescription = desc }
            .testTag("assistant-mic")
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    // null: The press is full but not released yet; true: Clicked once; false: The gesture was taken away elsewhere.
                    val tapped = withTimeoutOrNull(HOLD_MS) { waitForUpOrCancellation() != null }
                    if (tapped != null) {
                        if (tapped) onTap()
                        return@awaitEachGesture
                    }
                    onHoldStart()
                    do {
                        val e = awaitPointerEvent()
                    } while (e.changes.any { it.pressed })
                    onHoldEnd()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(MikaIcons.Mic, null, tint = if (listening) colors.onAccent else colors.ink2, modifier = Modifier.size(20.dp))
    }
}
