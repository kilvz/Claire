package com.wangzan101.mika.assistant.ui

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.AssistantRole
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.theme.MikaIcons
import kotlinx.coroutines.launch

/**
 *In the "Set as Default Digital Assistant" group in the settings: Mika is the default digital assistant at this moment (recheck when you return to the page), click to go to the system;
 * When the built-in assistant is connected and has not been set up yet, there is an extra line "Use the built-in assistant to set up with one click.」。
 */
@Composable
fun AssistantRoleRow() {
    val context = LocalContext.current
    var held by remember { mutableStateOf(AssistantRole.held(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { held = AssistantRole.held(context) }
    val shell by remember { PhoneServices.of(context).shellControl.status }.collectAsState()
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    GroupCard {
        ListRow(
            MikaIcons.Mic, stringResource(R.string.assistant_role_title),
            subtitle = stringResource(if (held) R.string.assistant_role_on else R.string.assistant_role_off),
            first = true,
            onClick = { runCatching { context.startActivity(AssistantRole.settingsIntent(context)) } },
            modifier = Modifier.testTag("assistant-role"),
        ) { RowValue(stringResource(if (held) R.string.assistant_role_held else R.string.assistant_role_not_held)) }
        if (!held && shell == BuiltinShellStatus.Running) {
            ListRow(
                MikaIcons.Wrench, stringResource(R.string.assistant_role_set_now),
                onClick = {
                    if (busy) return@ListRow
                    busy = true
                    scope.launch {
                        held = AssistantRole.setByShell(context)
                        busy = false
                        if (!held) Toast.makeText(context, tr(R.string.assistant_role_set_failed), Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.testTag("assistant-role-shell"),
            )
        }
    }
}
