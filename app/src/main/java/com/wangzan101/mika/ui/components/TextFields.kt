package com.wangzan101.mika.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ParentDataModifierNode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 *Unified input box in the app: light gray background, rounded corners, no stroke; label is above the box, description and error message are below the box。
 *The parameters and order are as follows: Material's OutlinedTextField, the caller can just change the name。
 *When [secret] is true, it is the key/password box: it is displayed as a dot by default, and a small eye ([SecretToggle]) at the end switches to plain text,
 *Use the password keyboard when the keyboard type is not specified (the input method does not remember words)。
 */
@Composable
fun MikaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    secret: Boolean = false,
) {
    var tfv by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(TextFieldValue(value)) }
    if (tfv.text != value) tfv = tfv.copy(text = value, selection = androidx.compose.ui.text.TextRange(value.length))
    MikaTextField(tfv, { tfv = it; if (it.text != value) onValueChange(it.text) }, modifier, enabled, readOnly, textStyle, label, placeholder,
        leadingIcon, trailingIcon, prefix, suffix, supportingText, isError, visualTransformation, keyboardOptions, keyboardActions,
        singleLine, maxLines, minLines, secret)
}

/** Version that takes a cursor position (when the caller controls the selection). */
@Composable
fun MikaTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    secret: Boolean = false,
) {
    val c = MikaTheme.colors
    var revealed by remember { mutableStateOf(false) }
    val visual = if (secret && !revealed) PasswordVisualTransformation() else visualTransformation
    val keyboard = if (secret && keyboardOptions.keyboardType == KeyboardType.Unspecified) {
        keyboardOptions.copy(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
    } else keyboardOptions
    val trailing: (@Composable () -> Unit)? = if (!secret) trailingIcon else ({
        Row(verticalAlignment = Alignment.CenterVertically) {
            trailingIcon?.invoke()
            SecretToggle(revealed, { revealed = !revealed }, enabled = enabled)
        }
    })
    val reduce = MikaTheme.reduceMotion
    val fieldBg by animateColorAsState(if (isError) c.badSoft else c.fill, MikaMotion.switch(reduce), label = "tf-bg")
    val labelColor by animateColorAsState(if (isError) c.bad else c.ink2, MikaMotion.switch(reduce), label = "tf-label")
    val supportColor by animateColorAsState(if (isError) c.bad else c.ink3, MikaMotion.switch(reduce), label = "tf-support")
    val base = MikaType.Body.merge(textStyle).let { it.copy(color = it.color.takeOrElse { c.ink }) }
    val (outer, field) = remember(modifier) { modifier.splitParentData() }
    Column(outer.alpha(if (enabled) 1f else 0.5f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) {
            CompositionLocalProvider(LocalContentColor provides labelColor, LocalTextStyle provides MikaType.Label) {
                Box(Modifier.padding(start = 4.dp)) { label() }
            }
        }
        BasicTextField(
            value, onValueChange, field.fillMaxWidth(),
            enabled = enabled, readOnly = readOnly, textStyle = base,
            keyboardOptions = keyboard, keyboardActions = keyboardActions,
            singleLine = singleLine, maxLines = maxLines, minLines = minLines,
            visualTransformation = visual, cursorBrush = SolidColor(c.accent),
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .background(fieldBg, MikaShapes.Button)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val adorn: @Composable (@Composable () -> Unit) -> Unit = { slot ->
                        CompositionLocalProvider(LocalContentColor provides c.ink3, LocalTextStyle provides base.copy(color = c.ink3)) { slot() }
                    }
                    leadingIcon?.let { adorn(it) }
                    prefix?.let { adorn(it) }
                    Box(Modifier.weight(1f)) {
                        if (value.text.isEmpty() && placeholder != null) adorn(placeholder)
                        inner()
                    }
                    suffix?.let { adorn(it) }
                    trailing?.let { adorn(it) }
                }
            },
        )
        AnimatedVisibility(
            visible = supportingText != null,
            enter = if (reduce) EnterTransition.None else expandVertically(tween(MikaMotion.SWITCH_MS, easing = MikaMotion.Decelerate)) + fadeIn(tween(MikaMotion.SWITCH_MS, easing = MikaMotion.Decelerate)),
            exit = if (reduce) ExitTransition.None else shrinkVertically(tween(MikaMotion.PAGE_MS, easing = MikaMotion.Decelerate)) + fadeOut(tween(MikaMotion.SWITCH_MS, easing = MikaMotion.Decelerate)),
        ) {
            if (supportingText != null) {
                CompositionLocalProvider(LocalContentColor provides supportColor, LocalTextStyle provides MikaType.Hint) {
                    Box(Modifier.padding(start = 4.dp)) { supportingText() }
                }
            }
        }
    }
}

/**
 * Modifiers read by the parent layout (Row/Column weight, align, Box align, layoutId...) only apply to the layer the parent measures directly,
 * so attach them to the outer Column; the rest (testTag, focus, height...) stay on the text field itself.
 * Otherwise `Modifier.weight(1f)` is read by the inner Column as a vertical weight and eats all remaining height of the column.
 */
private fun Modifier.splitParentData(): Pair<Modifier, Modifier> =
    foldIn(Modifier as Modifier to Modifier as Modifier) { (outer, field), e ->
        if (e is ParentDataModifier || (e as? ModifierNodeElement<*>)?.create() is ParentDataModifierNode) outer.then(e) to field
        else outer to field.then(e)
    }

/**
 *The little eye at the end of the key/password input box: click to switch between dots and plain text. [MikaTextField] `secret` comes with it,
 *Put this button directly in the input box of your own typesetting (underline style, input line in the card), and the status is recorded by the caller。
 */
@Composable
fun SecretToggle(revealed: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val label = stringResource(if (revealed) R.string.hide else R.string.show)
    Box(
        modifier.size(32.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (revealed) MikaIcons.EyeOff else MikaIcons.Eye, label, Modifier.size(18.dp), tint = MikaTheme.colors.ink3)
    }
}
