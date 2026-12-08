package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.ui.models.reasoningLabel
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/** The current gear written on the right side of the "Thinking Level" line in the "+" panel: When following settings, write "Default · Gear in Settings".*/
@Composable
internal fun thinkingLevelText(ui: MainModelUi): String = when (val effort = ui.effort) {
    null -> stringResource(R.string.chat_model_chip_follow) + (ui.globalEffort?.let { " · " + reasoningLabel(it) } ?: "")
    else -> reasoningLabel(effort)
}

/** The thinking gear of this dialogue: "Default" follows the gear of the main model in the settings, and the rest are the gears that can be selected by the current main model.*/
@Composable
internal fun ThinkingLevelDialog(ui: MainModelUi, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_thinking_title)) },
        text = {
            val c = MikaTheme.colors
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth().clip(MikaShapes.Button).background(c.fill)) {
                    val follow = stringResource(R.string.chat_model_chip_follow) +
                        (ui.globalEffort?.let { " · " + reasoningLabel(it) } ?: "")
                    (listOf<String?>(null) + ui.efforts).forEachIndexed { i, effort ->
                        RadioRow(effort?.let { reasoningLabel(it) } ?: follow, ui.effort == effort, {
                            onPick(effort)
                            onDismiss()
                        }, first = i == 0, modifier = Modifier.testTag("thinking-option-${effort ?: "default"}"))
                    }
                }
                if (ui.effort != null && ui.effort !in ui.efforts) {
                    Text(stringResource(R.string.model_reasoning_unavailable), style = MikaType.Hint, color = c.warn)
                }
                Text(stringResource(R.string.chat_thinking_note), style = MikaType.Hint, color = c.ink3)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
