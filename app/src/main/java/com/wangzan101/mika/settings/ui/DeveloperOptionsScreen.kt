package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.wangzan101.mika.core.agent.SpeedFlags
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.task.ui.RunMetricsCopy
import com.wangzan101.mika.task.ui.TraceSettingsRows

/** An engineering switch: [id] is used as a test tag, and [change] computes the whole set of switches after toggling this one. */
data class DevSwitch(
    val id: String, val title: String, val subtitle: String, val checked: Boolean, val change: (Boolean) -> SpeedFlags,
)

/**
 * Switches in the developer options "Experiments" group that are not settled yet (off by default); for values and storage see [SpeedFlags].
 */
object DeveloperSwitches {
    fun experimental(flags: SpeedFlags): List<DevSwitch> = listOf(
        DevSwitch("deep-links", tr(R.string.dev_deep_links), tr(R.string.dev_deep_links_sub), flags.deepLinks) { flags.copy(deepLinks = it) },
    )
}

/** The "vision grounding verified" flag of the current vision model: [model] is its model name. */
data class GroundingSetting(val model: String, val verified: Boolean)

object GroundingCopy {
    val TITLE: String get() = tr(R.string.dev_grounding)

    fun subtitle(model: String) = tr(R.string.dev_grounding_sub, model)
}

/**
 * Settings › Advanced › Developer options, grouped by "what it is": Experiments (opens the page directly; with a vision model there is also "Vision grounding verified", hidden when [grounding] is null),
 * Run records (detailed Trace, storage limit, run stats, read notification diagnostics), Tools (mini app library self-test). Only shown in debug and performance test builds.
 * Each switch's description is squeezed into one line under the title, no paragraphs piled under the card.
 * [scrollState] is passed in by whoever switches pages, so returning from "Run stats" stays at the original position.
 */
@Composable
fun DeveloperOptionsScreen(
    speed: SpeedFlags,
    onSpeed: (SpeedFlags) -> Unit,
    onBack: () -> Unit,
    grounding: GroundingSetting? = null,
    onGrounding: (Boolean) -> Unit = {},
    onOpenRunStats: (() -> Unit)? = null,
    /** "Read notification diagnostics"; hidden when null. */
    onOpenProactiveDiag: (() -> Unit)? = null,
    /**"Mini Application Library Self-Test": Returns failed items. If empty, it means all passed; if it is null, this line will not be displayed.*/
    onMiniAppSelfTest: (suspend () -> List<String>)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    val scope = rememberCoroutineScope()
    var selfTest by remember { mutableStateOf<String?>(null) }
    PageScaffold(tr(R.string.settings_developer), onBack, scrollState = scrollState) {
        GroupLabel(tr(R.string.dev_experiments))
        GroupCard {
            DeveloperSwitches.experimental(speed).forEachIndexed { i, s ->
                // The whole row is clickable: the switch is small, the row is big
                ListRow(null, s.title, s.subtitle, first = i == 0, onClick = { onSpeed(s.change(!s.checked)) }) {
                    MikaSwitch(s.checked, { onSpeed(s.change(it)) }, Modifier.testTag("dev-${s.id}"))
                }
            }
            if (grounding != null) {
                ListRow(null, GroundingCopy.TITLE, GroundingCopy.subtitle(grounding.model), onClick = { onGrounding(!grounding.verified) }) {
                    MikaSwitch(grounding.verified, onGrounding, Modifier.testTag("dev-grounding-verified"))
                }
            }
        }
        GroupLabel(tr(R.string.dev_run_log))
        GroupCard {
            TraceSettingsRows()
            if (onOpenRunStats != null) {
                ListRow(null, RunMetricsCopy.STATS_TITLE, onClick = onOpenRunStats) { RowChevron() }
            }
            if (onOpenProactiveDiag != null) {
                ListRow(null, tr(R.string.proactive_diag_title), onClick = onOpenProactiveDiag, modifier = Modifier.testTag("dev-proactive-diag")) { RowChevron() }
            }
        }
        if (onMiniAppSelfTest != null) {
            GroupLabel(tr(R.string.dev_tools))
            GroupCard {
                if (onMiniAppSelfTest != null) {
                    val running = tr(R.string.dev_miniapp_selftest_running)
                    val passed = tr(R.string.dev_miniapp_selftest_passed)
                    val failed = tr(R.string.dev_miniapp_selftest_failed)
                    ListRow(
                        null, tr(R.string.dev_miniapp_selftest), selfTest ?: tr(R.string.dev_miniapp_selftest_sub), first = true,
                        onClick = {
                            if (selfTest != running) {
                                selfTest = running
                                scope.launch {
                                    val fails = runCatching { onMiniAppSelfTest() }.getOrElse { listOf("self-test crashed: $it") }
                                    selfTest = if (fails.isEmpty()) passed else failed.format(fails.size, fails.joinToString("; "))
                                }
                            }
                        },
                        modifier = Modifier.testTag("dev-miniapp-selftest"),
                    ) { RowChevron() }
                }
            }
        }
    }
}
