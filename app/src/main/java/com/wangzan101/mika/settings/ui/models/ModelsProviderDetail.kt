package com.wangzan101.mika.settings.ui.models

import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.i18n.tr
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.core.model.ApiKeyText
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.OpenAiServiceTier
import com.wangzan101.mika.core.net.LocalHosts
import com.wangzan101.mika.settings.BaseUrlUpdate
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.ProviderHttpHeader
import com.wangzan101.mika.settings.ProviderHttpHeaders
import com.wangzan101.mika.settings.canEditBaseUrl
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.FieldClearButton
import com.wangzan101.mika.ui.components.FoldRow
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.components.ValueTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.voice.model.VoiceModelRef

class ProviderDetailActions(
    val refresh: () -> Unit = {},
    val changeKey: (String) -> Unit = {},
    val addKey: (String) -> Unit = {},
    val removeKey: (String) -> Unit = {},
    /** Let Keys rejected by the upstream rejoin rotation. */
    val reactivateKeys: () -> Unit = {},
    val remove: () -> Unit = {},
    /**
     * Use one of this provider's models for a role (tapped in the "Use as" sheet); the last parameter is called after saving. The main model is test-called first,
     * with progress and the reason in [ModelSetupUi.manualPick].
     */
    val use: (ModelRole, String, () -> Unit) -> Unit = { _, _, _ -> },
    /** Clears the previous save or test-call result (when the "Use as" sheet opens). */
    val clearPick: () -> Unit = {},
    /** Whether the user says one of this provider's models can see images (the switch in the "Use as" sheet). */
    val setVision: (String, Boolean) -> Unit = { _, _ -> },
    val setServiceTier: (String, OpenAiServiceTier?) -> Boolean = { _, _ -> false },
    val showAll: () -> Unit = {},
    /** Test the model the user confirmed. */
    val retestModel: (String) -> Unit = {},
    /** Voice-model capability references under this provider; previews which voice models would be deleted along with it. */
    val voiceUsage: (String) -> List<VoiceModelRef> = { emptyList() },
    /** Account-signed-in providers (ChatGPT, xAI, OpenCode Go, OpenRouter): sign in again, sign out, open that provider's usage or account page. */
    val signIn: () -> Unit = {},
    val signOut: () -> Unit = {},
    val manageUsage: () -> Unit = {},
    /** Set this provider's default model as the main model (the row in account sign-in details). */
    val useAsMain: () -> Unit = {},
    /** Change this provider's nickname; null removes the nickname. */
    val rename: (String?) -> Unit = {},
    /**Change the interface address of this company on the spot.*/
    val updateBaseUrl: (String) -> BaseUrlUpdate = { BaseUrlUpdate.Unchanged },
    val saveHeaders: (List<ProviderHttpHeader>, (Boolean) -> Unit) -> Unit = { _, done -> done(false) },
)

@Composable
private fun ProviderHeadersSection(
    provider: Provider, saved: List<ProviderHttpHeader>, actions: ProviderDetailActions,
) {
    val c = MikaTheme.colors
    var expanded by remember { mutableStateOf(false) }
    var draft by remember(saved) { mutableStateOf(saved) }
    var saving by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf<Boolean?>(null) }
    val normalized = ProviderHttpHeaders.normalize(draft)
    val problems = normalized.map { ProviderHttpHeaders.problem(normalized, it) }

    fun edit(rows: List<ProviderHttpHeader>) {
        success = null
        draft = rows
    }

    GroupCard {
        FoldRow(
            title = stringResource(R.string.provider_custom_headers),
            icon = MikaIcons.Sliders, first = true, expanded = expanded, onToggle = { expanded = !expanded },
            trailingText = saved.size.takeIf { it > 0 }?.toString(),
        ) {
            if (provider.kind in ProviderConfig.Kind.withApiKey) {
                FooterNote(stringResource(R.string.provider_custom_headers_hint))
            }
            draft.forEachIndexed { index, header ->
                key(header.id) {
                    val problem = problems[index]
                    fun update(row: ProviderHttpHeader) = edit(draft.map { if (it.id == row.id) row else it })
                    Hairline(start = 16.dp)
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MikaTextField(
                                header.name, { update(header.copy(name = it)) }, Modifier.weight(1f),
                                label = { Text(stringResource(R.string.mcp_custom_header_name)) },
                                enabled = !saving, singleLine = true,
                                isError = problem != null && problem != ProviderHttpHeaders.Problem.Value,
                            )
                            BarIconButton(
                                MikaIcons.Trash, stringResource(R.string.provider_custom_header_delete),
                                { edit(draft.filterNot { it.id == header.id }) }, enabled = !saving, tint = c.bad,
                            )
                        }
                        MikaTextField(
                            header.value, { update(header.copy(value = it)) }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.mcp_custom_header_value)) },
                            enabled = !saving, singleLine = true, secret = true,
                            isError = problem == ProviderHttpHeaders.Problem.Value,
                        )
                        if (problem != null) {
                            val message = when (problem) {
                                ProviderHttpHeaders.Problem.Name -> R.string.provider_header_invalid_name
                                ProviderHttpHeaders.Problem.Duplicate -> R.string.provider_header_duplicate
                                ProviderHttpHeaders.Problem.Value -> R.string.provider_header_invalid_value
                            }
                            Text(stringResource(message), style = MikaType.Caption, color = c.bad)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val label = stringResource(R.string.provider_custom_header_enabled)
                            Text(label, Modifier.weight(1f), style = MikaType.Body)
                            MikaSwitch(
                                header.enabled, { update(header.copy(enabled = it)) },
                                Modifier.semantics { contentDescription = label }, enabled = !saving,
                            )
                        }
                    }
                }
            }
            ListRow(
                MikaIcons.Plus, stringResource(R.string.mcp_custom_add_header), first = draft.isEmpty(),
                onClick = if (saving) null else ({ edit(draft + ProviderHttpHeader("", "")) }),
            )
            if (draft != saved) {
                MikaButton(
                    ModelsCopy.SAVE, {
                        saving = true
                        actions.saveHeaders(normalized) { ok ->
                            saving = false
                            success = ok
                            if (ok) draft = normalized
                        }
                    },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    enabled = !saving && problems.all { it == null }, kind = ButtonKind.Secondary, size = ButtonSize.Medium,
                )
            }
            success?.let { ok ->
                FooterNote(
                    stringResource(if (ok) R.string.provider_custom_headers_saved else R.string.provider_custom_headers_failed),
                    color = if (ok) c.ok else c.bad,
                )
            }
        }
    }
}

/**
 * Key section of the key pool: the title reflects the number of Keys in the pool, one row per Key (each can be removed individually when there are several), and an "Add" button is always at the end.
 * [keys] are the raw Keys in the pool; they are shown in plain text only when [showKeys] is true.
 * [rejected] are the Keys among them that the upstream rejected (401/403) and that no longer take part in rotation in this run: the row end is marked "Rejected", and the title row offers "Re-enable".
 * Shared by the provider detail page and the decision model settings page (the few Keys entered by hand); when [onRemove] and [onAdd] are null, only the status is shown and nothing can be added or removed here
 * (the decision model's Keys are edited in the input field above).
 */
@Composable
internal fun KeyPoolSection(
    keys: List<String>, showKeys: Boolean,
    onToggleShow: () -> Unit, onRemove: ((String) -> Unit)?, onAdd: (() -> Unit)?,
    rejected: Set<String> = emptySet(), onReactivate: () -> Unit = {},
) {
    val c = MikaTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        GroupLabel(KeyPoolCopy.sectionTitle(keys.size), Modifier.weight(1f))
        if (keys.isNotEmpty()) {
            Text(
                stringResource(if (showKeys) R.string.model_keys_hide else R.string.model_keys_show),
                color = c.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable(onClick = onToggleShow)
                    .padding(end = 4.dp, top = 8.dp, bottom = 4.dp)
                    .testTag("toggle-show-keys"),
            )
        }
        if (rejected.isNotEmpty()) {
            Text(
                stringResource(R.string.model_key_reactivate),
                color = c.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable(onClick = onReactivate)
                    .padding(end = 4.dp, top = 8.dp, bottom = 4.dp)
                    .testTag("reactivate-keys"),
            )
        }
    }
    GroupCard(note = KeyPoolCopy.footerNote(keys.size)) {
        if (keys.isEmpty()) {
            ListRow(
                null, stringResource(R.string.model_key_not_configured),
                subtitle = stringResource(R.string.model_key_not_configured_hint), first = true,
            ) { RowValue(stringResource(R.string.model_key_required), ValueTone.Bad) }
        } else {
            keys.forEachIndexed { i, k ->
                val displayKey = if (showKeys) k else when {
                    k.length > 14 -> "${k.takeWhole(8)}…${k.takeLast(4)}"
                    k.length > 8  -> "${k.takeWhole(4)}…${k.takeLast(4)}"
                    else          -> "••••••••"
                }
                ListRow(null, stringResource(R.string.model_key_number, i + 1), subtitle = displayKey, first = i == 0) {
                    if (k in rejected) RowValue(stringResource(R.string.model_key_rejected), ValueTone.Bad)
                    else RowValue(stringResource(R.string.model_key_active), ValueTone.Ok)
                    if (keys.size > 1 && onRemove != null) {
                        Text(
                            stringResource(R.string.model_key_remove),
                            color = c.bad,
                            style = MikaType.Caption,
                            modifier = Modifier
                                .clickable { onRemove(k) }
                                .padding(start = 12.dp, top = 2.dp, bottom = 2.dp)
                                .testTag("remove-key-$i"),
                        )
                    }
                }
            }
        }
        if (onAdd != null) ListRow(
            icon = MikaIcons.Plus,
            title = stringResource(R.string.model_key_add),
            subtitle = stringResource(if (keys.isEmpty()) R.string.model_key_add_first_hint else R.string.model_key_add_another_hint),
            first = keys.isEmpty(),
            onClick = onAdd,
        ) { RowChevron() }
    }
}

/**
 * One provider: connection (status, interface, address, replaceable Key), a few models (in-use ones first, at most [MODEL_PREVIEW], the rest via "View all"), and delete.
 * Tapping a model pops up "Use as" from the bottom. Page length is basically fixed, so no matter how many models there are, delete is not pushed far away.
 */
@Composable
fun ProviderDetailContent(ui: ModelSetupUi, p: Provider, actions: ProviderDetailActions, onBack: () -> Unit) {
    val c = MikaTheme.colors
    var changingKey by remember { mutableStateOf(false) }
    var addingKey by remember { mutableStateOf(false) }
    var showKeys by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRetest by remember(p.id) { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var editingUrl by remember(p.id) { mutableStateOf(false) }
    var using by remember { mutableStateOf<String?>(null) }
    val state = ui.listing[p.id]
    val list = ui.sortedOptions(p)
    Page(ModelsCopy.providerName(p), onBack) {
        // ── Connection status ──────────────────────────────────────────────
        if (p.kind == ProviderConfig.Kind.ChatGpt) {
            GroupLabel(ModelsCopy.CONNECTION)
            ChatGptConnection(ui, state, actions)
        } else if (p.kind == ProviderConfig.Kind.Xai || p.kind == ProviderConfig.Kind.OpenCodeGo || p.signIn == ProviderStore.OPENROUTER_SIGN_IN) {
            GroupLabel(ModelsCopy.CONNECTION)
            AccountConnection(ui, p, state, actions)
        } else {
            // Status pill + endpoint at a glance
            GroupLabel(ModelsCopy.CONNECTION)
            GroupCard {
                ListRow(null, ModelsCopy.STATUS, first = true) {
                    when (state) {
                        ListState.Running -> RowValue(ModelsCopy.LISTING)
                        is ListState.Failed -> RowValue(ModelsCopy.LIST_FAILED, ValueTone.Bad)
                        else -> RowValue(ModelsCopy.CONNECTED, ValueTone.Ok)
                    }
                }
                ListRow(
                    null, ModelsCopy.BASE_URL, onClick = if (p.canEditBaseUrl) ({ editingUrl = true }) else null,
                    modifier = Modifier.testTag("provider-base-url"),
                ) {
                    RowValue(ModelsCopy.shortUrl(p.baseUrl))
                    if (p.canEditBaseUrl) RowChevron()
                }
                ListRow(
                    null, stringResource(R.string.provider_nickname_label), onClick = { renaming = true },
                    modifier = Modifier.testTag("provider-nickname"),
                ) {
                    RowValue(p.nickname ?: ModelsCopy.UNSET)
                    RowChevron()
                }
            }
            if (editingUrl) {
                ProviderBaseUrlDialog(
                    current = p.baseUrl,
                    onDismiss = { editingUrl = false },
                    onSave = actions.updateBaseUrl,
                )
            }
            if (renaming) {
                ProviderRenameDialog(
                    current = p.nickname,
                    onDismiss = { renaming = false },
                    onConfirm = { nickname -> actions.rename(nickname); renaming = false },
                )
            }
            (state as? ListState.Failed)?.let { FooterNote(ModelSetupCopy.failed(it.message), color = c.bad) }

            KeyPoolSection(
                ui.providerKeyMap[p.id].orEmpty(), showKeys,
                onToggleShow = { showKeys = !showKeys },
                onRemove = actions.removeKey,
                onAdd = { addingKey = true },
                rejected = ui.rejectedProviderKeys[p.id].orEmpty(),
                onReactivate = actions.reactivateKeys,
            )
        }

        key(p.id) { ProviderHeadersSection(p, ui.providerHeaders[p.id].orEmpty(), actions) }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GroupLabel(ModelsCopy.MODELS, Modifier.weight(1f))
            BarIconButton(MikaIcons.Refresh, ModelsCopy.REFRESH, actions.refresh, enabled = state != ListState.Running)
        }
        GroupCard(note = if (list.isNotEmpty()) ModelsCopy.MODELS_NOTE else null) {
            list.take(MODEL_PREVIEW).forEachIndexed { i, o ->
                ModelListRow(o, ui, p.id, first = i == 0) { using = o.id }
            }
            if (list.size > MODEL_PREVIEW) {
                ListRow(null, ModelsCopy.viewAll(list.size), titleColor = c.ink, onClick = actions.showAll) { RowChevron() }
            }
            ManualModel(p, state = null, first = list.isEmpty()) { using = it }
        }
        //Skip the test and save it directly: Make it clear that it has not been tested yet, don't say "this company does not provide a model list" - that statement is not true for it
        val untested = ui.untested(p)
        val unverified = ui.unverified(p)
        if (untested) {
            FooterNote(ModelsCopy.UNTESTED_NOTE, Modifier.testTag("provider-untested"), color = c.warn)
        } else if (unverified.isNotEmpty()) {
            FooterNote(ModelsCopy.unverifiedNote(unverified), Modifier.testTag("provider-unverified"), color = c.warn)
        }
        ui.usedChatModels(p).forEach { model ->
            val retest = ui.retest[p.id to model]
            MikaButton(
                if (retest == ListState.Running) ModelSetupCopy.TESTING else tr(R.string.models_retest_model, model),
                { confirmRetest = model },
                Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("provider-retest-${model}"),
                kind = ButtonKind.Secondary, size = ButtonSize.Medium, enabled = retest != ListState.Running,
            )
            (retest as? ListState.Failed)?.let { FooterNote(it.message, Modifier.testTag("provider-retest-failed"), color = c.bad) }
        }
        when {
            // No models were listed when this was saved skipping the test, so that must not count as evidence that "this provider offers no list"
            p.models?.isEmpty() == true && !untested -> FooterNote(ModelsCopy.NO_LIST_NOTE)
            p.models == null && list.isEmpty() && state != ListState.Running -> FooterNote(ModelsCopy.NOT_LISTED)
        }

        GroupCard(Modifier.padding(top = 8.dp)) {
            ListRow(MikaIcons.Trash, ModelsCopy.DELETE, titleColor = c.bad, tone = TileTone.Bad, first = true, onClick = { confirmDelete = true })
        }
    }

    confirmRetest?.let { model ->
        MikaDialog(
            onDismissRequest = { confirmRetest = null },
            title = { Text(tr(R.string.models_retest_confirm_title)) },
            text = { Text(tr(R.string.models_retest_confirm_body, model, ModelsCopy.providerName(p))) },
            confirmButton = {
                TextButton(
                    { confirmRetest = null; actions.retestModel(model) },
                    modifier = Modifier.testTag("provider-confirm-retest"),
                ) { Text(ModelsCopy.RETEST) }
            },
            dismissButton = { TextButton({ confirmRetest = null }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }

    using?.let { model -> UseAsSheet(ui, p, model, actions, onDismiss = { using = null }) }
    if (changingKey) {
        var key by remember { mutableStateOf("") }
        var notice by remember { mutableStateOf(ApiKeyText.Notice.None) }
        val blocked = notice == ApiKeyText.Notice.IllegalCharacters
        val parsedKeys = remember(key) { com.wangzan101.mika.core.model.KeyPoolManager.shared.parseKeys(key) }
        MikaDialog(
            onDismissRequest = { changingKey = false },
            title = { Text(ModelsCopy.CHANGE_KEY) },
            text = {
                KeyboardDismissArea {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().keepsKeyboard().background(c.fill, MikaShapes.Button)
                                .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) {
                                if (key.isEmpty()) Text(ModelSetupCopy.KEY_POOL_HINT, style = MikaType.Body, color = c.ink3)
                                BasicTextField(
                                    key,
                                    { raw ->
                                        val accepted = ApiKeyText.accept(raw)
                                        key = accepted.text
                                        notice = accepted.notice
                                    },
                                    Modifier.fillMaxWidth().testTag("new-key"), singleLine = false, maxLines = 4,
                                    textStyle = MikaType.Body.copy(color = c.ink), cursorBrush = SolidColor(c.accent),
                                    visualTransformation = PasswordVisualTransformation(),
                                )
                            }
                            if (key.isNotEmpty()) {
                                FieldClearButton(
                                    stringResource(R.string.model_key_clear),
                                    {
                                        val cleared = ApiKeyText.accept("")
                                        key = cleared.text
                                        notice = cleared.notice
                                    },
                                    Modifier.testTag("new-key-clear"),
                                )
                            }
                        }
                        if (parsedKeys.size > 1) {
                            Text(
                                KeyPoolCopy.detectedChange(parsedKeys.size),
                                style = MikaType.Caption,
                                color = c.ok,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        } else {
                            ApiKeyNoticeNote(notice, tag = "new-key-notice")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = com.wangzan101.mika.core.model.KeyPoolManager.shared.parseKeys(key.trim())
                        if (blocked || parsed.isEmpty() || !parsed.all { ApiKeyText.isHeaderLegal(it) }) return@TextButton
                        changingKey = false
                        actions.changeKey(key)
                    },
                    enabled = key.isNotBlank() && !blocked,
                ) { Text(ModelsCopy.SAVE) }
            },
            dismissButton = { TextButton({ changingKey = false }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }
    if (addingKey) {
        var newKeyText by remember { mutableStateOf("") }
        var showAddKey by remember { mutableStateOf(false) }
        var notice by remember { mutableStateOf(ApiKeyText.Notice.None) }
        val blocked = notice == ApiKeyText.Notice.IllegalCharacters
        val parsedAdding = remember(newKeyText) { com.wangzan101.mika.core.model.KeyPoolManager.shared.parseKeys(newKeyText) }
        MikaDialog(
            onDismissRequest = { addingKey = false },
            title = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.model_key_add), Modifier.weight(1f))
                    if (newKeyText.isNotEmpty()) {
                        Text(
                            stringResource(if (showAddKey) R.string.hide else R.string.show),
                            color = c.ink,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable { showAddKey = !showAddKey }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
            },
            text = {
                KeyboardDismissArea {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.model_key_add_note),
                            style = MikaType.Caption, color = c.ink2,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                        Box(
                            Modifier.fillMaxWidth().keepsKeyboard()
                                .background(c.fill, MikaShapes.Button)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            if (newKeyText.isEmpty()) {
                                Text(
                                    stringResource(R.string.model_key_hint),
                                    style = MikaType.Body, color = c.ink3,
                                )
                            }
                            BasicTextField(
                                newKeyText,
                                { raw ->
                                    val accepted = ApiKeyText.accept(raw)
                                    newKeyText = accepted.text
                                    notice = accepted.notice
                                },
                                Modifier.fillMaxWidth().testTag("add-key-input"),
                                singleLine = false,
                                maxLines = 5,
                                textStyle = MikaType.Body.copy(
                                    color = c.ink,
                                    fontFamily = if (showAddKey) FontFamily.Monospace else null,
                                ),
                                cursorBrush = SolidColor(c.accent),
                                visualTransformation = if (showAddKey) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                            )
                        }
                        // Live feedback
                        when {
                            parsedAdding.size > 1 -> Text(
                                KeyPoolCopy.detectedAdd(parsedAdding.size),
                                style = MikaType.Caption, color = c.ok,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            newKeyText.isNotBlank() && !blocked -> Text(
                                stringResource(R.string.model_key_one_ready),
                                style = MikaType.Caption, color = c.ok,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            else -> ApiKeyNoticeNote(notice, tag = "add-key-notice")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = com.wangzan101.mika.core.model.KeyPoolManager.shared.parseKeys(newKeyText.trim())
                        if (blocked || parsed.isEmpty() || !parsed.all { ApiKeyText.isHeaderLegal(it) }) return@TextButton
                        addingKey = false
                        actions.addKey(newKeyText.trim())
                    },
                    enabled = newKeyText.isNotBlank() && !blocked,
                ) { Text(KeyPoolCopy.addConfirm(parsedAdding.size, ModelsCopy.SAVE)) }
            },
            dismissButton = { TextButton({ addingKey = false }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }
    if (confirmDelete) {
        MikaDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(ModelsCopy.deleteTitle(ModelsCopy.providerName(p))) },
            text = { Text(ModelsCopy.deleteBody(ui.rolesOf(p), actions.voiceUsage(p.id), ui.usedForThink(p.id))) },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    actions.remove()
                }, Modifier.testTag("confirm-delete")) { Text(ModelsCopy.DELETE_CONFIRM, color = c.bad) }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }
}

/** Change the account nickname: saving empty removes the nickname. The length is truncated to [Provider.MAX_NICKNAME] while typing. */
@Composable
internal fun ProviderRenameDialog(current: String?, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    var text by remember { mutableStateOf(current.orEmpty()) }
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_rename_title)) },
        text = {
            MikaTextField(
                value = text,
                onValueChange = { text = nicknameInput(it) },
                modifier = Modifier.fillMaxWidth().testTag("provider-rename-input"),
                singleLine = true,
                label = { Text(stringResource(R.string.provider_nickname_label)) },
                placeholder = { Text(stringResource(R.string.provider_nickname_hint)) },
            )
        },
        confirmButton = {
            TextButton({ onConfirm(Provider.cleanNickname(text)) }, modifier = Modifier.testTag("provider-rename-save")) {
                Text(ModelsCopy.SAVE)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(ModelSetupCopy.CANCEL) } },
    )
}

/**Change the saved service provider's interface address locally; first perform local verification and close the pop-up window after successful saving.*/
@Composable
internal fun ProviderBaseUrlDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> BaseUrlUpdate) {
    val c = MikaTheme.colors
    var text by remember { mutableStateOf(current) }
    var saveError by remember { mutableStateOf<BaseUrlUpdate?>(null) }
    val problem = baseUrlProblem(text)
    val errorText = when {
        problem != null && text.isNotBlank() -> problem
        saveError == BaseUrlUpdate.Duplicate -> stringResource(R.string.provider_url_duplicate)
        saveError == BaseUrlUpdate.SaveFailed || saveError == BaseUrlUpdate.Unsupported -> stringResource(R.string.provider_url_save_failed)
        saveError == BaseUrlUpdate.Invalid -> stringResource(R.string.provider_url_invalid)
        else -> null
    }
    val warnUnencrypted = problem == null && LocalHosts.unencryptedRemote(text)
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_edit_url_title)) },
        text = {
            KeyboardDismissArea {
                Column(Modifier.fillMaxWidth()) {
                    MikaTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            saveError = null
                        },
                        modifier = Modifier.fillMaxWidth().keepsKeyboard().testTag("provider-url-input"),
                        singleLine = true,
                        isError = errorText != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        label = { Text(ModelsCopy.BASE_URL) },
                        placeholder = { Text(stringResource(R.string.provider_url_edit_hint)) },
                        trailingIcon = {
                            if (text.isNotEmpty()) {
                                FieldClearButton(stringResource(R.string.clear), { text = ""; saveError = null })
                            }
                        },
                        supportingText = errorText?.let { msg -> { Text(msg) } }
                            ?: if (warnUnencrypted) {
                                { Text(stringResource(R.string.model_url_unencrypted), color = c.warn) }
                            } else {
                                null
                            },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val result = onSave(text)
                    if (result == BaseUrlUpdate.Updated || result == BaseUrlUpdate.Unchanged) {
                        onDismiss()
                    } else {
                        saveError = result
                    }
                },
                enabled = problem == null,
                modifier = Modifier.testTag("provider-url-save"),
            ) {
                Text(ModelsCopy.SAVE)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(ModelSetupCopy.CANCEL) } },
    )
}
