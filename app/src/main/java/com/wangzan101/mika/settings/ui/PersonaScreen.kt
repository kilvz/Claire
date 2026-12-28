package com.wangzan101.mika.settings.ui

import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.ui.components.SegmentedControl
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.prompt.PersonaPrompt
import com.wangzan101.mika.core.prompt.PersonaStyle
import com.wangzan101.mika.settings.PersonaStore
import com.wangzan101.mika.settings.changesNothing
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.settings.ui.models.pick

/**
 * Settings › Persona. One page, all the way down, editing the set currently in use: options save as soon as tapped, nickname and prompt save when leaving the page (or the app goes to background),
 * and take effect for all conversations from the next message on. When nothing is in use yet the page shows all defaults; the first edit creates a set (named "My Style") and makes it active.
 * Only one set: if several were saved before, the rest stay in storage and are not shown.
 */
@Composable
fun PersonaScreen(store: PersonaStore, onBack: () -> Unit) {
    val c = MikaTheme.colors
    val active = remember { store.personas.value.firstOrNull { it.id == store.activeId.value } }
    val context = LocalContext.current
    val myStyle = stringResource(R.string.persona_my_style)
    val saveFailed = stringResource(R.string.persona_save_failed)

    // Values on the page: read once on entry, then changed only by this page. Not re-read from storage: the first edit creates a new set and the active id changes with it,
    // and re-reading would replace these states, so what gets saved on exit would be the old values from before the swap
    var style by remember { mutableStateOf(active?.style ?: PersonaStyle.DEFAULT) }
    var prompt by remember { mutableStateOf(active?.prompt.orEmpty()) }
    var nickname by remember { mutableStateOf(active?.nickname.orEmpty()) }

    val tooLong = prompt.length > PersonaPrompt.MAX_PROMPT_CHARS
    val nicknameOk = PersonaPrompt.nicknameAccepted(nickname)
    // Save the values on the page: if the prompt is too long or the nickname is invalid, that item is not saved (the stored one stays in use) and the page shows a hint
    fun persist() {
        val cur = store.personas.value.firstOrNull { it.id == store.activeId.value }
        val p = if (tooLong) cur?.prompt.orEmpty() else prompt.trim()
        val n = if (nicknameOk) nickname.trim() else cur?.nickname.orEmpty()
        if (cur != null && cur.style == style && cur.prompt == p && cur.nickname == n) return
        if (cur == null && style == PersonaStyle.DEFAULT && p.isEmpty() && n.isEmpty()) return
        if (store.editActive(myStyle) { it.copy(style = style, prompt = p, nickname = n) }.isFailure) {
            Toast.makeText(context, saveFailed, Toast.LENGTH_SHORT).show()
        }
    }
    val latestPersist by rememberUpdatedState(::persist)
    // Save nickname and prompt when leaving the page or going to background
    LifecycleResumeEffect(Unit) { onPauseOrDispose { latestPersist() } }

    PageScaffold(stringResource(R.string.persona_title), onBack) {
        //Title: Claire’s self-proclaimed name. If left blank, it will be Claire; only the characters that should be in the name will be accepted. Others will be prompted on the spot and will not be deleted quietly.
        GroupCard(
            note = if (nicknameOk) stringResource(R.string.persona_nickname_about)
            else stringResource(R.string.persona_nickname_invalid, PersonaPrompt.MAX_NICKNAME),
            noteColor = if (nicknameOk) Color.Unspecified else c.bad,
        ) {
            InputRow(
                stringResource(R.string.persona_nickname), nickname, { nickname = it.replace('\n', ' ') },
                placeholder = PersonaPrompt.DEFAULT_NICKNAME, first = true, modifier = Modifier.testTag("persona-nickname"),
            )
        }

        GroupLabel(stringResource(R.string.persona_style_base))
        GroupCard {
            PersonaStyle.Base.entries.forEachIndexed { i, base ->
                RadioRow(
                    title = stringResource(baseLabel(base)), selected = style.base == base,
                    onClick = { style = style.copy(base = base); persist() },
                    note = stringResource(baseAbout(base)), first = i == 0,
                )
            }
        }

        // Three levels: three tiers in place, save as soon as tapped
        GroupCard {
            levelOptions(style).forEachIndexed { i, o ->
                ListRow(null, stringResource(o.title), first = i == 0)
                SegmentedControl(
                    o.choices.map { stringResource(it) }, selected = o.selected,
                    onSelect = { style = o.pick(style, it); persist() },
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("persona-opt-${o.tag}"),
                )
            }
        }

        GroupLabel(stringResource(R.string.persona_prompt))
        //The card itself is the shape of the input box: inside is the input area without strokes (the same as the input row in the card), and there is no longer a layer of right-angled boxes.
        val nearLimit = prompt.length > PersonaPrompt.MAX_PROMPT_CHARS * 9 / 10
        val promptNote = listOfNotNull(
            if (tooLong) stringResource(R.string.persona_prompt_too_long, PersonaPrompt.MAX_PROMPT_CHARS)
            else if (nearLimit) stringResource(R.string.persona_counter, prompt.length) else null,
            stringResource(R.string.persona_applies_note),
        ).joinToString("\n")
        GroupCard(note = promptNote, noteColor = if (tooLong) c.bad else Color.Unspecified) {
            Box(Modifier.fillMaxWidth().heightIn(min = 132.dp).padding(horizontal = 16.dp, vertical = 14.dp)) {
                if (prompt.isEmpty()) Text(stringResource(R.string.persona_prompt_hint), style = MikaType.Body, color = c.ink3)
                BasicTextField(
                    prompt, { prompt = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp).keepsKeyboard().testTag("persona-prompt"),
                    textStyle = MikaType.Body.copy(color = c.ink, textDirection = TextDirection.Content),
                    cursorBrush = SolidColor(c.accent),
                )
            }
        }
    }
}

/** Value at the end of the "Persona" row on the settings home page: Default / the name of the active persona when several are stored / the base style's name / Adjusted. */
@Composable
internal fun personaSummaryValue(store: PersonaStore): String {
    val personas by store.personas.collectAsState()
    val activeId by store.activeId.collectAsState()
    val active = personas.firstOrNull { it.id == activeId }
    return when {
        active == null || active.changesNothing -> stringResource(R.string.persona_default)
        active.style.base != PersonaStyle.Base.Default -> stringResource(baseLabel(active.style.base))
        else -> stringResource(R.string.persona_adjusted)
    }
}

/** What a three-level option looks like in the UI: a title, an optional one-line description, the labels for the three levels, which level is selected now, and the [PersonaStyle] resulting from picking level i. */
private class StyleOption(
    val tag: String,
    val title: Int,
    val about: Int?,
    val choices: List<Int>,
    val selected: Int,
    val pick: (PersonaStyle, Int) -> PersonaStyle,
)

/** The three three-level options: emoji, answer length and progress notes, placed in one card. */
private fun levelOptions(style: PersonaStyle): List<StyleOption> {
    val levels = PersonaStyle.Level.entries
    val scale = listOf(R.string.persona_level_less, R.string.persona_level_default, R.string.persona_level_more)
    fun level(
        tag: String, title: Int, about: Int?, value: PersonaStyle.Level, labels: List<Int> = scale,
        set: (PersonaStyle, PersonaStyle.Level) -> PersonaStyle,
    ) = StyleOption(tag, title, about, labels, levels.indexOf(value)) { s, i -> set(s, levels[i]) }
    return listOf(
        level("emoji", R.string.persona_opt_emoji, null, style.emoji) { s, v -> s.copy(emoji = v) },
        level(
            "length", R.string.persona_opt_length, R.string.persona_opt_length_about, style.length,
            listOf(R.string.persona_length_less, R.string.persona_level_default, R.string.persona_length_more),
        ) { s, v -> s.copy(length = v) },
        level(
            "progress", R.string.persona_opt_progress, R.string.persona_opt_progress_about, style.progress,
            listOf(R.string.persona_progress_less, R.string.persona_level_default, R.string.persona_progress_more),
        ) { s, v -> s.copy(progress = v) },
    )
}

private fun baseLabel(base: PersonaStyle.Base): Int = when (base) {
    PersonaStyle.Base.Default -> R.string.persona_level_default
    PersonaStyle.Base.Crisp -> R.string.persona_base_crisp
    PersonaStyle.Base.Warm -> R.string.persona_base_warm
    PersonaStyle.Base.Playful -> R.string.persona_base_playful
}

/** The description under each base style entry, written to match the sentence the model actually receives in style.md. */
private fun baseAbout(base: PersonaStyle.Base): Int = when (base) {
    PersonaStyle.Base.Default -> R.string.persona_default_sub
    PersonaStyle.Base.Crisp -> R.string.persona_base_crisp_sub
    PersonaStyle.Base.Warm -> R.string.persona_base_warm_sub
    PersonaStyle.Base.Playful -> R.string.persona_base_playful_sub
}
