package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.i18n.trPlural
import com.wangzan101.mika.R
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.wangzan101.mika.settings.DeviceAccessSettings
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.ui.components.MikaSwitch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.core.cap.phone.OperatingPace
import com.wangzan101.mika.core.model.usage.TokenBudgetLimits
import com.wangzan101.mika.device.ui.DeviceAccessSection

/**
 *Settings › Task running: Autonomous mode is off by default; the screen is always on and the operated app is silent by default, and can be turned off; [parallel] is the number of tasks operating the phone at the same time (phone seat)。
 *The following group is the operating rhythm: fast (default) / standard / human-like, it will take effect after selecting the next task。
 *[deviceAccess] When it is not empty, hang up the "Run local tasks when the screen is locked" group: it has no influence on the remote switch of "Connect to computer" and is shared with the credential editing area.。
 *[scrollState] comes in from the page cutting side, and stops at the original position after returning from the "operation rhythm"。
 */
@Composable
fun DuringWorkScreen(
    keepScreenOn: Boolean, onKeepScreenOn: (Boolean) -> Unit,
    muteTarget: Boolean, onMuteTarget: (Boolean) -> Unit,
    parallel: ParallelSetting, onParallelMax: (Int) -> Unit, onBack: () -> Unit,
    pocketGuard: Boolean = false, onPocketGuard: (Boolean) -> Unit = {},
    pocketCompletionLock: Boolean = false, onPocketCompletionLock: (Boolean) -> Unit = {},
    autonomous: Boolean = false, onAutonomous: (Boolean) -> Unit = {},
    animationsOff: Boolean = false, onAnimationsOff: (Boolean) -> Unit = {},
    operatingPace: OperatingPace = OperatingPace.DEFAULT, onOperatingPace: (OperatingPace) -> Unit = {},
    onOpenAppPace: () -> Unit = {},
    selfConfig: Boolean = false, onSelfConfig: (Boolean) -> Unit = {},
    selfOperate: Boolean = false, onSelfOperate: (Boolean) -> Unit = {},
    pipOperate: Boolean = false, onPipOperate: (Boolean) -> Unit = {},
    externalSchedule: Boolean = false, onExternalSchedule: (Boolean) -> Unit = {},
    stepLimit: Int? = null, onStepLimit: (Int?) -> Unit = {},
    triggerRunMinutes: Int? = null, onTriggerRunMinutes: (Int?) -> Unit = {},
    sandboxBudgetMinutes: Int = 30, onSandboxBudgetMinutes: (Int) -> Unit = {},
    attachmentMaxMb: Int = 200, onAttachmentMaxMb: (Int) -> Unit = {},
    workspaceMaxGb: Int = 4, onWorkspaceMaxGb: (Int) -> Unit = {},
    tokenBudget: Long? = null, onTokenBudget: (Long?) -> Unit = {},
    showTaskCost: Boolean = false, onShowTaskCost: (Boolean) -> Unit = {},
    deviceAccess: DeviceAccessSettings? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    val context = LocalContext.current
    var editingLimit by remember { mutableStateOf(false) }
    var editingTriggerLimit by remember { mutableStateOf(false) }
    var customLimit by remember { mutableStateOf("") }
    var editingTokenBudget by remember { mutableStateOf(false) }
    var customTokenBudget by remember { mutableStateOf("") }
    PageScaffold(stringResource(R.string.settings_during_work), onBack, scrollState = scrollState) {
        GroupLabel(AutonomyCopy.GROUP)
        GroupCard(note = AutonomyCopy.SUBTITLE) {
            ListRow(
                null, AutonomyCopy.TITLE, first = true,
                onClick = { onAutonomous(!autonomous) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.AUTONOMOUS),
            ) {
                MikaSwitch(autonomous, onAutonomous, Modifier.testTag("work-autonomous"))
            }
        }
        GroupCard {
            ListRow(
                MikaIcons.Sun, stringResource(R.string.settings_keep_on), first = true,
                onClick = { onKeepScreenOn(!keepScreenOn) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.KEEP_SCREEN_ON),
            ) {
                MikaSwitch(keepScreenOn, onKeepScreenOn, Modifier.testTag("work-keep-screen-on"))
            }
            val pocketAvailable = remember { com.wangzan101.mika.pocket.PocketGuardManager.sensorsAvailable(context) }
            ListRow(
                MikaIcons.Shield, stringResource(R.string.pocket_guard_title),
                note = stringResource(if (pocketAvailable) R.string.pocket_guard_summary else R.string.pocket_guard_unavailable),
                onClick = { if (pocketAvailable || pocketGuard) onPocketGuard(!pocketGuard) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.POCKET_GUARD),
            ) {
                MikaSwitch(pocketGuard, onPocketGuard, Modifier.testTag("work-pocket-guard"), enabled = pocketAvailable || pocketGuard)
            }
            ListRow(
                MikaIcons.Lock, stringResource(R.string.pocket_completion_lock_title),
                note = stringResource(if (pocketAvailable) R.string.pocket_completion_lock_summary else R.string.pocket_guard_unavailable),
                onClick = { if (pocketAvailable || pocketCompletionLock) onPocketCompletionLock(!pocketCompletionLock) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.POCKET_COMPLETION_LOCK),
            ) {
                MikaSwitch(pocketCompletionLock, onPocketCompletionLock, Modifier.testTag("work-pocket-completion-lock"), enabled = pocketAvailable || pocketCompletionLock)
            }
            ListRow(
                MikaIcons.Mute, stringResource(R.string.settings_mute),
                onClick = { onMuteTarget(!muteTarget) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.MUTE_TARGET),
            ) {
                MikaSwitch(muteTarget, onMuteTarget, Modifier.testTag("work-mute-target"))
            }
            ListRow(
                MikaIcons.Spark, stringResource(R.string.settings_animations_off),
                note = stringResource(R.string.settings_animations_off_summary),
                onClick = { onAnimationsOff(!animationsOff) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.ANIMATIONS_OFF),
            ) {
                MikaSwitch(animationsOff, onAnimationsOff, Modifier.testTag("work-animations-off"))
            }
            ListRow(
                MikaIcons.Clock, stringResource(R.string.settings_step_limit),
                onClick = { customLimit = stepLimit?.takeIf { it !in STEP_LIMIT_PRESETS }?.toString().orEmpty(); editingLimit = true },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.STEP_LIMIT),
            ) {
                RowValue(stepLimit?.let { trPlural(R.plurals.chat_steps_n, it) } ?: stringResource(R.string.settings_step_limit_off))
                RowChevron()
            }
            ListRow(
                MikaIcons.Clock, stringResource(R.string.settings_trigger_run_limit),
                onClick = { editingTriggerLimit = true },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.TRIGGER_RUN_LIMIT),
            ) {
                RowValue(triggerRunMinutes?.let { trPlural(R.plurals.settings_trigger_run_minutes_n, it) } ?: stringResource(R.string.settings_step_limit_off))
                RowChevron()
            }
            TierSettingRow(R.string.settings_sandbox_budget, R.string.settings_sandbox_budget_sub, FeatureFlags.SANDBOX_BUDGET_MINUTES,
                R.plurals.settings_sandbox_budget_minutes_n, sandboxBudgetMinutes, onSandboxBudgetMinutes,
                Modifier.focusHighlightTarget(SettingsFocusKey.SANDBOX_BUDGET))
            TierSettingRow(R.string.settings_attachment_file_limit, R.string.settings_attachment_file_limit_sub, FeatureFlags.ATTACHMENT_FILE_LIMIT_MB,
                R.plurals.settings_attachment_file_limit_mb_n, attachmentMaxMb, onAttachmentMaxMb,
                Modifier.focusHighlightTarget(SettingsFocusKey.ATTACHMENT_LIMIT))
            TierSettingRow(R.string.settings_workspace_size_limit, R.string.settings_workspace_size_limit_sub, FeatureFlags.WORKSPACE_LIMIT_GB,
                R.plurals.settings_workspace_size_limit_gb_n, workspaceMaxGb, onWorkspaceMaxGb,
                Modifier.focusHighlightTarget(SettingsFocusKey.WORKSPACE_LIMIT))
            ListRow(
                MikaIcons.Clock, stringResource(R.string.settings_task_token_budget),
                onClick = {
                    customTokenBudget = tokenBudget?.takeIf { it !in TokenBudgetLimits.PRESETS }?.toString().orEmpty()
                    editingTokenBudget = true
                },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.TOKEN_BUDGET),
            ) {
                RowValue(tokenBudget?.let(::tokenBudgetNumber) ?: stringResource(R.string.settings_token_budget_unlimited))
                RowChevron()
            }
            ListRow(
                null, stringResource(R.string.settings_show_task_cost),
                onClick = { onShowTaskCost(!showTaskCost) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SHOW_TASK_COST),
            ) {
                MikaSwitch(showTaskCost, onShowTaskCost, Modifier.testTag("work-show-task-cost"))
            }
            ParallelRow(parallel, onParallelMax, Modifier.focusHighlightTarget(SettingsFocusKey.PARALLEL_TASKS))
        }
        // Run local tasks while locked: a separate switch plus the shared lock-screen credential editor (the group name/footnote make clear it does not affect the remote switch)
        deviceAccess?.let { DeviceAccessSection(it, localTasks = true) }
        if (editingLimit) StepLimitDialog(
            current = stepLimit,
            custom = customLimit,
            onCustom = { customLimit = it.filter(Char::isDigit).take(3) },
            onPick = { onStepLimit(it); editingLimit = false },
            onDismiss = { editingLimit = false },
        )
        if (editingTriggerLimit) TriggerRunLimitDialog(
            current = triggerRunMinutes,
            onPick = { onTriggerRunMinutes(it); editingTriggerLimit = false },
            onDismiss = { editingTriggerLimit = false },
        )
        if (editingTokenBudget) TokenBudgetDialog(
            title = stringResource(R.string.settings_task_token_budget),
            description = stringResource(R.string.settings_task_token_budget_sub),
            current = tokenBudget,
            custom = customTokenBudget,
            onCustom = { customTokenBudget = it.filter(Char::isDigit).take(9) },
            onPick = { onTokenBudget(it); editingTokenBudget = false },
            onDismiss = { editingTokenBudget = false },
        )
        //Allow Mika to change its own settings: off by default, only settings_list and settings_set will be available in the task after turning it on.
        GroupCard(note = stringResource(R.string.settings_self_config_sub)) {
            ListRow(
                MikaIcons.Spark, stringResource(R.string.settings_self_config),
                first = true,
                onClick = { onSelfConfig(!selfConfig) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SELF_CONFIG),
            ) {
                MikaSwitch(selfConfig, onSelfConfig, Modifier.testTag("work-self-config"))
            }
        }
        //Allow Mika to operate its own interface: off by default; mika_open_screen/open_file/notify/copy is only available in the task after it is turned on.
        GroupCard(note = stringResource(R.string.settings_self_operate_sub)) {
            ListRow(
                MikaIcons.Screens, stringResource(R.string.settings_self_operate),
                first = true,
                onClick = { onSelfOperate(!selfOperate) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SELF_OPERATE),
            ) {
                MikaSwitch(selfOperate, onSelfOperate, Modifier.testTag("work-self-operate"))
            }
        }
        // Allow operating the virtual screen directly from the mini window in the conversation (tap/swipe/back); off by default, and when on the mini window can be tapped directly once expanded
        GroupCard {
            ListRow(
                MikaIcons.Back, stringResource(R.string.settings_pip_operate),
                first = true,
                onClick = { onPipOperate(!pipOperate) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.PIP_OPERATE),
            ) {
                MikaSwitch(pipOperate, onPipOperate, Modifier.testTag("work-pip-operate"))
            }
        }
        //Allows external scripts to create scheduled tasks through broadcasting; it is off by default. When it is on, it is still subject to per-minute traffic limits and the source is marked.
        GroupCard(note = stringResource(R.string.settings_external_schedule_sub)) {
            ListRow(
                MikaIcons.Code, stringResource(R.string.settings_external_schedule),
                first = true,
                onClick = { onExternalSchedule(!externalSchedule) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.EXTERNAL_SCHEDULE),
            ) {
                MikaSwitch(externalSchedule, onExternalSchedule, Modifier.testTag("work-external-schedule"))
            }
        }
        GroupLabel(stringResource(R.string.settings_pace))
        GroupCard(note = stringResource(R.string.settings_pace_foot)) {
            Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.OPERATING_PACE)) {
                OperatingPace.entries.forEachIndexed { i, p ->
                    RadioRow(paceLabel(p), selected = p == operatingPace, onClick = { onOperatingPace(p) }, note = paceDetail(p), first = i == 0)
                }
            }
            // Per-app overrides: set the pace for individual apps; the rest follow the global pace selected above
            ListRow(
                null, stringResource(R.string.settings_pace_per_app), note = stringResource(R.string.settings_pace_per_app_sub),
                onClick = onOpenAppPace,
            )
        }
    }
}

/** The ready-made step limit options; other numbers are entered in the text field. */
private val STEP_LIMIT_PRESETS = listOf(30, 60, 120, 240)

/** Maximum runtime for scheduled tasks: unlimited or one of the minute tiers; picking one takes effect immediately. */
@Composable
private fun TriggerRunLimitDialog(current: Int?, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_trigger_run_limit)) },
        text = {
            Column {
                Text(stringResource(R.string.settings_trigger_run_limit_sub), Modifier.padding(bottom = 8.dp))
                RadioRow(stringResource(R.string.settings_step_limit_off), selected = current == null, onClick = { onPick(null) }, first = true)
                FeatureFlags.TRIGGER_RUN_MINUTES.forEach { m ->
                    RadioRow(trPlural(R.plurals.settings_trigger_run_minutes_n, m), selected = current == m, onClick = { onPick(m) })
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun StepLimitDialog(
    current: Int?,
    custom: String,
    onCustom: (String) -> Unit,
    onPick: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val customValue = custom.toIntOrNull()?.takeIf { it in 1..FeatureFlags.MAX_TASK_STEP_LIMIT }
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_step_limit)) },
        text = {
            Column {
                Text(stringResource(R.string.settings_step_limit_sub), Modifier.padding(bottom = 8.dp))
                RadioRow(stringResource(R.string.settings_step_limit_off), selected = current == null, onClick = { onPick(null) }, first = true)
                STEP_LIMIT_PRESETS.forEach { n ->
                    RadioRow(trPlural(R.plurals.chat_steps_n, n), selected = current == n, onClick = { onPick(n) })
                }
                MikaTextField(
                    value = custom, onValueChange = onCustom, singleLine = true,
                    label = { Text(stringResource(R.string.settings_step_limit_custom)) },
                    isError = custom.isNotEmpty() && customValue == null,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                if (custom.isNotEmpty() && customValue == null) {
                    Text(stringResource(R.string.settings_step_limit_invalid), Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { customValue?.let(onPick) }, enabled = customValue != null) {
                Text(stringResource(R.string.settings_step_limit_custom_apply))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun paceLabel(p: OperatingPace): String = stringResource(
    when (p) {
        OperatingPace.FAST -> R.string.settings_pace_fast
        OperatingPace.STANDARD -> R.string.settings_pace_standard
        OperatingPace.HUMAN -> R.string.settings_pace_human
    },
)

@Composable
private fun paceDetail(p: OperatingPace): String = stringResource(
    when (p) {
        OperatingPace.FAST -> R.string.settings_pace_fast_detail
        OperatingPace.STANDARD -> R.string.settings_pace_standard_detail
        OperatingPace.HUMAN -> R.string.settings_pace_human_detail
    },
)

/** How many tasks run at once: greyed out with the reason shown when the device does not support it, with the limit fixed at 1. */
@Composable
private fun ParallelRow(p: ParallelSetting, onMax: (Int) -> Unit, modifier: Modifier = Modifier) {
    val supported = p.limit.reason == null
    ListRow(
        MikaIcons.Phone, stringResource(R.string.settings_parallel),
        note = p.limit.reason ?: stringResource(R.string.settings_parallel_sub),
        titleColor = if (supported) MikaTheme.colors.ink else MikaTheme.colors.ink3,
        modifier = modifier,
    ) {
        if (!supported) {
            RowValue(trPlural(R.plurals.settings_count_tasks, 1))
            return@ListRow
        }
        Text(
            "−", Modifier.clickable(enabled = p.max > 1) { onMax(p.max - 1) }.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MikaType.Title, color = if (p.max > 1) MikaTheme.colors.accent else MikaTheme.colors.ink3,
        )
        RowValue(trPlural(R.plurals.settings_count_tasks, p.max))
        Text(
            "+", Modifier.clickable(enabled = p.max < 3) { onMax(p.max + 1) }.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MikaType.Title, color = if (p.max < 3) MikaTheme.colors.accent else MikaTheme.colors.ink3,
        )
    }
}

// ---------- Floating capsule ----------
