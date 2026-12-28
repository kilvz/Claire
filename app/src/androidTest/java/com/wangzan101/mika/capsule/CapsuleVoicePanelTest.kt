package com.wangzan101.mika.capsule

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.HoldToTalk
import com.wangzan101.mika.voice.SpeechEngineSpec
import com.wangzan101.mika.voice.SpeechEvent
import com.wangzan101.mika.voice.SpeechSession
import com.wangzan101.mika.voice.VoiceSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Voice panel ([CapsuleVoicePanel]): the fan-shaped "Speak" has no finger pressing it; the panel shows a tappable "Cancel" — tapping it discards this segment and does not send it;
 * During push-to-talk, "Cancel" and "Revise" are only drop targets for dragging and cannot be tapped. Uses a fake voice source: no microphone, no permission requests.
 */
@RunWith(AndroidJUnit4::class)
class CapsuleVoicePanelTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class FakeSession : SpeechSession {
        val out = Channel<SpeechEvent>(Channel.UNLIMITED)
        override val events: Flow<SpeechEvent> = out.receiveAsFlow()
        override val live = true
        @Volatile var released = 0
        @Volatile var cancelled = 0
        override fun release() { released++ }
        override fun cancel() { cancelled++; out.close() }
    }

    private val sessions = mutableListOf<FakeSession>()
    private val voice = object : VoiceSource {
        override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
        override fun start(language: String?): SpeechSession = FakeSession().also { sessions += it }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val results = mutableListOf<Pair<CapsuleVoice.Drop, HoldToTalk.State>>()
    private lateinit var talk: CapsuleTalk

    @After fun tearDown() {
        compose.runOnUiThread { talk.abort() }
        scope.cancel()
    }

    /** Starts a speaking session ([byTouch] false means the fan-shaped "Speak"), draws the panel; [onCancel] is invoked when "Cancel" is tapped on the panel. */
    private fun show(byTouch: Boolean, onCancel: (() -> Unit)?) {
        compose.runOnUiThread {
            talk = CapsuleTalk(compose.activity, { voice }, scope, onResult = { d, s -> results += d to s }, micGranted = { true })
            assertEquals(CapsuleTalk.Begin.Started, talk.begin("在听", byTouch))
        }
        compose.setContent {
            MikaTheme(dark = false, reduceMotion = true) {
                CapsuleVoicePanel(talk, 900, 1000, 0, 0, tapSends = onCancel != null, onCancel = onCancel)
            }
        }
        compose.waitForIdle()
    }

    @Test fun arcTalkHasATappableCancelThatDropsTheTake() {
        var cancels = 0
        show(byTouch = false) {
            cancels++
            talk.finish(CapsuleVoice.Drop.Cancel)
        }
        compose.onNodeWithTag("capsule-voice-cancel", useUnmergedTree = true).assertIsDisplayed()
        // No finger to drag, so "Edit" does not appear
        compose.onNodeWithText("改一改").assertDoesNotExist()
        compose.onNodeWithText("取消").assertHasClickAction().performClick()
        compose.waitForIdle()
        assertEquals(1, cancels)
        assertFalse("取消后面板收起", talk.active)
        assertTrue("取消不发出: $results", results.isEmpty())
        assertEquals(1, sessions.single().cancelled)
        assertEquals(0, sessions.single().released)
        compose.onNodeWithTag("capsule-voice").assertDoesNotExist()
    }

    @Test fun holdToTalkTargetsAreDropSpotsNotButtons() {
        show(byTouch = true, onCancel = null)
        compose.onNodeWithText("改一改").assertExists()
        compose.onNodeWithText("取消").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }
}
