package com.wangzan101.mika.mcp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.McpServerConfig
import com.wangzan101.mika.ui.components.FoldRow
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.ValueTone
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/** Parse the left icon and brand background of the MCP server row.*/
internal fun mcpServerIcon(server: McpServerConfig, logos: McpLogos): Pair<ImageVector, Color?> {
    val icon = server.presetId?.let { logos.logo(it) }
        ?: if (server.transport == "stdio") MikaIcons.Terminal else MikaIcons.Link
    return icon to server.presetId?.let { logos.tile(it) }
}

/**
 * Unified MCP form input items: The outer package [Box] takes over the container margins and weights to avoid directly passing the margins to
 *[MikaTextField] causes internal [BasicTextField] to be mislabeled。
 */
@Composable
internal fun McpFieldBox(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    containerModifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    placeholder: String? = null,
    secret: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    isError: Boolean = false,
    enabled: Boolean = true,
) {
    Box(containerModifier) {
        MikaTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.keepsKeyboard().then(fieldModifier),
            enabled = enabled,
            label = { Text(label) },
            placeholder = placeholder?.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
            isError = isError,
            keyboardOptions = keyboardOptions,
            singleLine = true,
            secret = secret,
        )
    }
}

/** Expandable tool list card: Gives clear feedback in four states: loading, failure, empty tool, and normal list.*/
@Composable
internal fun McpToolsFoldCard(
    expanded: Boolean,
    onToggle: () -> Unit,
    tools: List<String>?,
    loading: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    val c = MikaTheme.colors
    val trailingText = when {
        loading -> stringResource(R.string.mcp_servers_testing)
        error == null && tools != null -> tools.size.toString()
        else -> null
    }
    val trailingTone = if (!loading && error == null && tools != null) ValueTone.Ok else ValueTone.Plain

    GroupCard {
        FoldRow(
            title = stringResource(R.string.mcp_connect_view_tools),
            expanded = expanded,
            onToggle = onToggle,
            icon = MikaIcons.ListChecks,
            trailingText = trailingText,
            trailingTone = trailingTone,
            first = true,
        ) {
            Hairline(start = 0.dp)
            when {
                loading -> Text(
                    stringResource(R.string.mcp_servers_testing),
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MikaType.Caption,
                    color = c.ink3,
                )
                error != null -> {
                    Text(
                        stringResource(R.string.mcp_servers_status_fail, error),
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        style = MikaType.Caption,
                        color = c.bad,
                    )
                    if (onRetry != null) {
                        ListRow(
                            MikaIcons.Refresh,
                            stringResource(R.string.mcp_connect_retry),
                            titleColor = c.accent,
                            onClick = onRetry,
                        )
                    }
                }
                tools.isNullOrEmpty() -> Text(
                    stringResource(R.string.mcp_connect_success_tools, 0),
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MikaType.Caption,
                    color = c.ink3,
                )
                else -> tools.forEachIndexed { i, tool ->
                    if (i > 0) Hairline(start = 16.dp)
                    Text(
                        tool,
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        style = MikaType.Body,
                        fontFamily = FontFamily.Monospace,
                        color = c.ink,
                    )
                }
            }
        }
    }
}

/** Remove the unified confirmation pop-up window in front of the MCP server.*/
@Composable
internal fun McpDeleteDialog(
    serverName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(serverName) },
        text = { Text(stringResource(R.string.mcp_manage_delete_note)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.mcp_servers_delete), color = MikaTheme.colors.bad)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
