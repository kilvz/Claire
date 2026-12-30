package com.wangzan101.mika.task.ui

import com.wangzan101.mika.core.safety.guard.GuardCode
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.core.safety.guard.GuardVerdict
import com.wangzan101.mika.core.safety.guard.Severity
import com.wangzan101.mika.core.run.record.Redactor
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.learn.replay.Anchors
import com.wangzan101.mika.core.learn.replay.Selector
import com.wangzan101.mika.record.RunHandle
import com.wangzan101.mika.record.RunRecordStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.wangzan101.mika.core.assembly.knownTools
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.ui.ToolLabels

class RunTimelineViewModelTest {
    @get:Rule val texts = ChineseTexts()

    @get:Rule val tmp = TemporaryFolder()

    private var clock = 1_760_000_000_000L
    private val store by lazy { RunRecordStore(tmp.root.resolve("files"), { null }, 30, { clock }) { it } }

    private fun run(goal: String, block: RunHandle.() -> Unit): String {
        val h = store.open(goal)
        h.block()
        h.close()
        return h.runId
    }

    private fun ready(runId: String) = RunTimelineViewModel(store, runId).load() as TimelineUi.Ready

    @Test fun recordedGoalsKeepTheirConfirmationsAfterTheTaskEnds() {
        val criteria = listOf("确认地址", "确认店名", "给出推荐")
        val id = run("找咖啡馆") {
            event(RunEvent.Criteria(clock, criteria, emptyList(), confirmedIds = setOf(1)))
            event(RunEvent.Criteria(clock, criteria, emptyList(), complete = true, confirmedIds = setOf(1, 2, 3)))
            event(RunEvent.TaskEnded(clock, "succeeded", "推荐拿铁"))
        }
        assertEquals(criteria, ready(id).header.criteria)
        assertEquals(setOf(1, 2, 3), ready(id).header.confirmedIds)
        val old = run("旧任务") { event(RunEvent.Criteria(clock, criteria, emptyList())) }
        assertNull(ready(old).header.confirmedIds)
    }

    /** A task that is still running and has no end event yet counts as "in progress": the page re-reads every second on that basis and stops once the run finishes. */
    @Test fun anUnfinishedRunOfALiveTaskReadsAsRunning() {
        val h = store.open("打开设置")
        store.append(h.runId, RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + 1_000))
        val live = RunTimelineViewModel(store, h.runId, alive = { it == h.runId }).load() as TimelineUi.Ready
        assertTrue("an unfinished run counts as running", live.header.running)
        store.append(h.runId, RunEvent.TaskEnded(clock + 2_000, "succeeded", "好了"))
        val done = RunTimelineViewModel(store, h.runId, alive = { it == h.runId }).load() as TimelineUi.Ready
        assertFalse("it is not re-read after it ends", done.header.running)
    }

    /** No end record and the task is gone as well (process killed, record not fully written): treated as ended, so it does not keep re-reading every second. */
    @Test fun anUnfinishedRunWhoseTaskIsGoneIsNotRunning() {
        val h = store.open("打开设置")
        store.append(h.runId, RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + 1_000))
        val gone = RunTimelineViewModel(store, h.runId, alive = { false }).load() as TimelineUi.Ready
        assertFalse(gone.header.running)
        val other = RunTimelineViewModel(store, h.runId, alive = { it == "another-run" }).load() as TimelineUi.Ready
        assertFalse("another task running does not count as this one", other.header.running)
    }

    @Test fun usedMemoryAppearsInProcessHeader() {
        val id = run("总结") { event(RunEvent.MemoryUsed(clock, listOf("m1", "m2"))) }
        val ui = RunTimelineViewModel(store, id, resolveMemory = { ids -> ids.map { "记忆 $it" } }).load() as TimelineUi.Ready
        assertEquals(listOf("记忆 m1", "记忆 m2"), ui.header.usedMemory)
    }

    @Test fun headerCarriesRunMetrics() {
        val id = run("查天气") {
            event(RunEvent.TaskStarted(clock, "查天气", "m1"))
            event(RunEvent.ModelReply(clock + 3_000, 1, "", null, null, 1_000, 100, 0, 2_500, repliedAtMs = clock + 3_000))
            event(RunEvent.TaskEnded(clock + 4_000, "succeeded", "晴"))
        }
        val m = ready(id).header.metrics!!
        assertEquals(id, m.runId)
        assertEquals(4_000L, m.totalMs)
        assertEquals(3_000L, m.firstFeedbackMs)
        assertEquals(1, m.modelCalls)
    }

    @Test fun headerCarriesTheStepLimit() {
        val limited = run("查天气") {
            event(RunEvent.TaskStarted(clock, "查天气", "m1", stepLimit = 60))
            event(RunEvent.TaskEnded(clock + 1_000, "succeeded", "晴"))
        }
        assertEquals(60, ready(limited).header.stepLimit)
        val unlimited = run("看电量") {
            event(RunEvent.TaskStarted(clock, "看电量", "m1"))
            event(RunEvent.TaskEnded(clock + 1_000, "succeeded", "85%"))
        }
        assertNull(ready(unlimited).header.stepLimit)
    }

    @Test fun headerUsesAllMeteredCallsWhenAvailable() {
        val id = run("查天气") {
            event(RunEvent.TaskStarted(clock, "查天气", "m1"))
            event(RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 100, 20, 0, 900, repliedAtMs = clock + 1_000))
            event(RunEvent.ModelCalls(clock + 2_000, calls = 3, unreported = 0,
                inputTokens = 300, outputTokens = 80, cachedTokens = 40, httpCalls = 3, httpUnreported = 0))
            event(RunEvent.TaskEnded(clock + 3_000, "succeeded", "晴"))
        }
        val header = ready(id).header
        assertEquals("main loop and side calls together; cached input is not added again", 380L, header.tokensUsed)

        val legacy = run("旧记录") {
            event(RunEvent.TaskStarted(clock, "旧记录", "m1", tokenBudget = 100_000))
            event(RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 100, 20, 0, 900, repliedAtMs = clock + 1_000))
            event(RunEvent.TaskEnded(clock + 2_000, "succeeded", "好了"))
        }
        assertEquals("an old record without a totals event falls back to the main-loop tokens", 120L, ready(legacy).header.tokensUsed)
        assertNull(ready(legacy).header.metrics!!.allInputTokens)
    }

    /** The wrap-up round after the step limit is used up is recorded as limit plus one step: it is not counted when showing how many steps were used, so 4 / 3 never appears. */
    @Test fun stepsUsedNeverExceedsTheLimit() {
        val id = run("查快递") {
            event(RunEvent.TaskStarted(clock, "查快递", "m1", stepLimit = 3))
            (1..4).forEach { step -> event(RunEvent.ModelReply(clock + step * 1_000L, step, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + step * 1_000L)) }
            event(RunEvent.TaskEnded(clock + 5_000, "failed", "已达到 3 步上限"))
        }
        assertEquals(3, ready(id).header.stepsUsed)
        val early = run("看电量") {
            event(RunEvent.TaskStarted(clock, "看电量", "m1", stepLimit = 30))
            event(RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + 1_000))
            event(RunEvent.ModelReply(clock + 2_000, 2, "85%", null, null, 500, 10, 0, 900, repliedAtMs = clock + 2_000))
            event(RunEvent.TaskEnded(clock + 3_000, "succeeded", "85%"))
        }
        assertEquals(2, ready(early).header.stepsUsed)
    }

    @Test fun groupsEventsIntoSteps() {
        val long = "先".repeat(100)
        val id = run("看电量") {
            event(RunEvent.TaskStarted(clock, "看电量", "m1"))
            event(RunEvent.Criteria(clock, listOf("看到电量百分比"), emptyList()))
            event(RunEvent.ModelReply(clock, 1, long, "phone_launch_app", """{"package":"com.android.settings"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 1, "phone_launch_app", """{"ok":true}""", true, null))
            event(RunEvent.ModelReply(clock, 2, "看看", "phone_observe", "{}", 10, 1, null))
            event(RunEvent.ToolResult(clock, 2, "phone_observe", """{"ok":true,"elements":[]}""", null, 1))
            media(1, byteArrayOf(1, 2, 3))
            event(RunEvent.Media(clock, 1, 2, "com.android.settings"))
            event(RunEvent.ModelReply(clock, 3, "", "phone_tap", """{"ref":"@e3"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 3, "phone_tap", """{"ok":true}""", false, null))
            event(RunEvent.ModelReply(clock, 4, "", "phone_tap", """{"ref":"@e9"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 4, "phone_tap", """{"ok":false,"error":"ref_expired","message":"x"}""", null, null))
            clock += 65_000
            event(RunEvent.TaskEnded(clock, "succeeded", "85%"))
        }
        val ui = ready(id)
        assertEquals(listOf(1, 2, 3, 4), ui.steps.map { it.step })
        val (launch, look, tap, stale) = ui.steps
        assertEquals(long, launch.said)
        assertEquals("打开 App", launch.tool)
        assertEquals("com.android.settings", launch.detail)
        assertEquals("生效", launch.result)
        assertEquals("看屏幕", look.tool)
        assertEquals(1, look.screenshotId)
        assertTrue(store.screen(id, 1)!!.isFile)
        assertEquals("没变化", tap.result)
        assertEquals("出错：界面已经变了，要重新看屏幕", stale.result)
        assertNull(launch.screenshotId)

        val h = ui.header
        assertEquals("看电量", h.goal)
        assertEquals(listOf("看到电量百分比"), h.criteria)
        assertEquals("办成了", h.outcome)
        assertEquals("1 分 5 秒", h.duration)
        assertEquals(4, h.modelCalls)
        assertEquals("没有核查", h.verdict)
    }

    /** This step's detail is truncated to 80 units: if the cut point lands inside an emoji, back off one unit so it never ends with half a surrogate. */
    @Test fun aStepDetailIsNotCutInsideAnEmoji() {
        val id = run("发消息") {
            event(RunEvent.TaskStarted(clock, "发消息", "m1"))
            event(RunEvent.ModelReply(clock, 1, "", "phone_type_text", """{"text":"${"字".repeat(79)}🎉还有"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 1, "phone_type_text", """{"ok":true}""", true, null))
            event(RunEvent.TaskEnded(clock, "succeeded", "好了"))
        }
        assertEquals("字".repeat(79) + "🎉还有", ready(id).steps.single().detail)
    }

    /** This step's error message is truncated to 240 units (no ellipsis): if the cut point lands inside an emoji, back off one unit so it never ends with half a surrogate. */
    @Test fun anErrorMessageIsNotCutInsideAnEmoji() {
        val message = "字".repeat(239) + "🎉还有"
        assertEquals("出错：" + "字".repeat(239), RunTimelineViewModel.failureLabel("""{"ok":false,"error":"odd_code","message":"$message"}"""))
    }

    @Test fun rejectedLightReplyCountsAsCallButNotStep() {
        val id = run("看电量") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_observe", "{}", 10, 1, null, model = "light", role = "light_rejected"))
            event(RunEvent.ModelReply(clock, 1, "", "phone_tap", """{"ref":"@e3"}""", 10, 1, null, model = "main", role = "main"))
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null))
            event(RunEvent.TaskEnded(clock, "succeeded", "85%"))
        }
        val ui = ready(id)
        assertEquals(2, ui.header.modelCalls)
        // The reassigned observe does not become a step: this step shows the main model's tap
        assertEquals(ToolLabels(knownTools()).label("phone_tap"), ui.steps.single().tool)
    }

    @Test fun parallelReadsKeepTheFailedToolAndOnlyItsOwnDetails() {
        val start = RunEvent.ModelReply(clock, 1, "", "web_search", """{"query":"天气"}""", 30, 10, 0, 100)
        val search = RunEvent.ToolResult(clock, 1, "web_search", """{"ok":true}""", null, null, 1_000, callId = "a")
        val read = RunEvent.ToolResult(clock, 1, "read_file", """{"ok":true}""", null, null, 900, callId = "b")
        val error = """{"ok":false,"error":"server_error"}"""
        val first = RunTimelineViewModel.steps(listOf(start, search.copy(resultJson = error), read)).single()
        assertEquals("出错了", first.result)
        assertEquals("web_search", first.tool)
        assertEquals("天气", first.detail)
        assertEquals(1_000L, first.timing.toolMs)
        assertEquals(1_100L, first.timing.totalMs)

        val second = RunTimelineViewModel.steps(listOf(start, search, read.copy(resultJson = error))) { "工具 $it" }.single()
        assertEquals("出错了", second.result)
        assertEquals("工具 read_file", second.tool)
        assertNull(second.detail)
        val repeated = RunTimelineViewModel.steps(listOf(start, search, search.copy(callId = "b", resultJson = error))).single()
        assertNull(repeated.detail)
    }

    @Test fun successfulParallelReadsShowBothToolsAndDoNotSumOverlappingTimes() {
        val start = RunEvent.ModelReply(clock, 1, "", "web_search", """{"query":"天气"}""", 30, 10, 0)
        val search = RunEvent.ToolResult(clock, 1, "web_search", """{"ok":true}""", null, null, 400, callId = "a")
        val read = RunEvent.ToolResult(clock, 1, "read_file", """{"ok":true,"data":{"ok":false}}""", null, null, 600, callId = "b")
        val success = RunTimelineViewModel.steps(listOf(start, search, read)).single()
        assertEquals("完成", success.result)
        assertEquals("web_search · read_file", success.tool)
        assertNull(success.detail)
        assertEquals(600L, success.timing.toolMs)
    }

    @Test fun stepTimingIncludesModelRetryAndToolWithoutCountingBatchChildrenTwice() {
        val id = run("连续操作") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_observe", "{}", null, null, null,
                latencyMs = 1_200, role = "light_rejected"))
            event(RunEvent.ModelReply(clock, 1, "", "do_steps", "{}", null, null, null,
                latencyMs = 2_300, retryWaitMs = 500))
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null,
                durationMs = 700, source = "batch"))
            event(RunEvent.ToolResult(clock, 1, "phone_type_text", """{"ok":true}""", true, null,
                durationMs = 900, source = "batch"))
            event(RunEvent.ToolResult(clock, 1, "do_steps", """{"ok":true}""", true, null,
                durationMs = 2_000, source = "model"))
        }
        val timing = ready(id).steps.single().timing
        assertEquals(4_000L, timing.modelMs)
        assertEquals(2_000L, timing.toolMs)
        assertEquals(500L, timing.retryMs)
        assertEquals(6_000L, timing.totalMs)
        assertEquals("约 6.0 秒 · 模型 4.0 秒 · 操作 2.0 秒 · 含重试 500 毫秒",
            RunTimelineViewModel.timingLabel(timing))
    }

    @Test fun replayTimingAndLegacyMissingTimingAreLabeledHonestly() {
        val replay = run("回放") {
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null,
                durationMs = 850, source = "replay"))
        }
        assertEquals("操作 850 毫秒", RunTimelineViewModel.timingLabel(ready(replay).steps.single().timing))

        val legacy = run("旧记录") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_tap", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null))
        }
        assertEquals("耗时未记录", RunTimelineViewModel.timingLabel(ready(legacy).steps.single().timing))
        assertNull(ready(legacy).steps.single().timing.totalMs)
    }

    @Test fun activitiesMergeReadsAndKeepActionsSeparate() {
        val id = run("查页面并操作") {
            event(RunEvent.ModelReply(clock, 1, "", "do_steps", "{}", 10, 1, null))
            repeat(3) { i ->
                event(RunEvent.Activity(clock, 1, "observe", "web_read_page", "example.com", "completed", listOf(i + 1), callId = "r$i"))
            }
            event(RunEvent.Activity(clock, 1, "act", "web_tap", "example.com", "done", callId = "a1"))
            event(RunEvent.Activity(clock, 1, "act", "web_tap", "example.com", "no_effect", callId = "a2"))
        }
        val rows = ready(id).steps.single().activities
        assertEquals(3, rows.size)
        assertEquals(3, rows[0].count)
        assertEquals(listOf(1, 2, 3), rows[0].obsIds)
        assertEquals(listOf("act", "act"), rows.drop(1).map { it.kind })
    }

    /** Activities invoked by external MCP connectors get their own row, labeled with the connector's configured name; ordinary reads are still merged. */
    @Test fun mcpCallShowsTheConnectorName() {
        val id = run("查笔记") {
            event(RunEvent.ModelReply(clock, 1, "", "mcp_demo__search", "{}", 10, 1, null))
            event(RunEvent.Activity(clock, 1, "observe", "web_read_page", "example.com", "completed", listOf(1), callId = "r1"))
            event(RunEvent.Activity(clock, 1, "act", "mcp_demo__search", null, "completed", callId = "m1", mcpConnector = "Team notes"))
        }
        val rows = ready(id).steps.single().activities
        assertEquals(2, rows.size)
        assertEquals("observe", rows[0].kind)
        assertEquals("mcp", rows[1].kind)
        assertEquals("已调用 Team notes MCP", rows[1].label)
    }

    /** Label of the takeover step: only when someone was actually asked is it "Please take over"; when nobody is present, it's a subtask, or it wasn't delivered (`outcome = unavailable`), nobody was asked, so state honestly that no one could be asked. */
    @Test fun aTakeoverNobodyWasAskedAboutDoesNotSayAsked() {
        val id = run("定时买票") {
            event(RunEvent.Activity(clock, 1, "act", "hand_to_user", "付款"))
            event(RunEvent.Takeover(clock, "pay", "unavailable", 0, null))
            event(RunEvent.Activity(clock, 2, "act", "hand_to_user", "登录"))
            event(RunEvent.Takeover(clock, "login", "user_finished", 30_000, 4))
            event(RunEvent.TaskEnded(clock, "succeeded", "买好了"))
        }
        val ui = ready(id)
        assertEquals(listOf(Tag("没能请你接手", TagTone.Warn)), ui.steps.single { it.step == 1 }.tags)
        assertEquals(listOf(Tag("请你接手", TagTone.Warn)), ui.steps.single { it.step == 2 }.tags)
    }

    @Test fun showsVerifierAndGuardTags() {
        // Build the result from the guard's own serialization, the same way AgentLoop does
        fun withGuard(vararg v: GuardVerdict) =
            JsonObject(mapOf("ok" to JsonPrimitive(true), "guard" to JsonArray(v.map { it.toJson() }))).toString()
        val warn = withGuard(GuardVerdict(GuardCode.NoProgress, Severity.Warn, buildJsonObject { put("same", 3) }))
        val stop = withGuard(GuardVerdict(GuardCode.TooManyFailures, Severity.Stop, buildJsonObject { put("code", "x"); put("n", 3) }))
        // Recognized even with a different key order
        val reordered = """{"ok":true,"guard":[{"evidence":{"a":1},"severity":"warn","code":"too_many_failures"},{"severity":"warn","code":"brand_new"}]}"""
        val id = run("发消息") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_scroll", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 1, "phone_scroll", warn, false, null))
            event(RunEvent.ModelReply(clock, 2, "", "phone_scroll", "{}", null, null, null))
            // The truncated result is no longer valid JSON, yet the tag is still recognized
            event(RunEvent.ToolResult(clock, 2, "phone_scroll", RunEvent.clip(stop + " ".repeat(RunEvent.MAX_FIELD)), false, null))
            event(RunEvent.ModelReply(clock, 4, "", "phone_tap", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 4, "phone_tap", reordered, null, null))
            event(RunEvent.ModelReply(clock, 5, "", "phone_tap", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 5, "phone_tap", """{"ok":false,"error":"some_new_code"}""", null, null))
            event(RunEvent.ModelReply(clock, 6, "", "memory_save", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 6, "memory_save", """{"ok":false,"error":"content_not_from_user","message":"m","recoverable":false,"counts_as_failure":false}""", null, null))
            event(RunEvent.ModelReply(clock, 7, "", "skill_save", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 7, "skill_save", """{"ok":false,"error":"sensitive","message":"m","recoverable":false}""", null, null))
            event(RunEvent.ModelReply(clock, 3, "好了", "finish", """{"answer":"x"}""", null, null, null))
            event(RunEvent.Verifier(clock, "fail", "{}"))
            event(RunEvent.ToolResult(clock, 3, "finish", """{"ok":false,"error":"verification_failed"}""", null, null))
            event(RunEvent.TaskEnded(clock, "failed", "已安全停止"))
        }
        val ui = ready(id)
        assertEquals(listOf(Tag("守卫提醒:画面一直没变化", TagTone.Warn)), ui.steps[0].tags)
        assertEquals(listOf(Tag("守卫停止:操作连续失败", TagTone.Bad)), ui.steps[1].tags)
        assertEquals(listOf(Tag("核查没通过", TagTone.Bad)), ui.steps.single { it.step == 3 }.tags)
        val four = ui.steps.single { it.step == 4 }
        assertEquals(listOf(Tag("守卫提醒:操作连续失败", TagTone.Warn), Tag("守卫提醒", TagTone.Warn)), four.tags)
        assertEquals("出错了", ui.steps.single { it.step == 5 }.result)
        // Declines by policy do not count as errors: they carry no "error" (the UI marks a step failed based on that prefix) and state what was declined plus the reason; the tool uses its UI name
        val declined = ui.steps.single { it.step == 6 }
        assertEquals("不是你亲口说的，没有写入", declined.result)
        assertEquals("写入记忆", declined.tool)
        // Same error code, but a result that does not declare itself as counting toward failure (skill save) still counts as an error
        assertEquals("出错了", ui.steps.single { it.step == 7 }.result)
        assertFalse(ui.toString().contains("brand_new") || ui.toString().contains("some_new_code"))
        assertEquals("核查没通过", ui.header.verdict)
        assertEquals("没有完成", ui.header.outcome)
    }

    @Test fun missingRunShowsExpired() {
        assertEquals(TimelineUi.Expired, RunTimelineViewModel(store, "20250101-000000-abcdef").load())
        assertEquals(TimelineUi.Expired, RunTimelineViewModel(store, "../../etc").load())
        val id = run("x") { event(RunEvent.TaskEnded(clock, "cancelled", "")) }
        tmp.root.resolve("files/runs/$id").deleteRecursively()
        assertEquals(TimelineUi.Expired, RunTimelineViewModel(store, id).load())
    }

    @Test fun maskedFieldsStayMasked() {
        val key = "sk-" + "a".repeat(30)
        val id = run("登录 $key") {
            val args = Redactor.args(Verb.TypeText, """{"ref":"@e2","text":"hunter2"}""", secretField = true)
            event(RunEvent.ModelReply(clock, 1, Redactor.text("我输入密码 $key"), "phone_type_text", args, null, null, null))
            event(RunEvent.ToolResult(clock, 1, "phone_type_text", """{"ok":true,"secret":true}""", true, null))
        }
        val ui = ready(id)
        val all = ui.toString()
        assertFalse(all.contains("hunter2"))
        assertFalse(all.contains(key))
        assertEquals(Redactor.MASK, ui.steps.single().detail)
        assertTrue(ui.steps.single().said.contains(Redactor.MASK))
        assertTrue(ui.header.goal.contains(Redactor.MASK))
        assertEquals("没有结束", ui.header.outcome)
    }
    /** The tap target's name must be carried into the step, so the timeline can say "Tap · Add to cart" instead of "Tap @e40". */
    @Test fun tapStepsCarryTheElementName() {
        val id = run("加购") {
            event(
                RunEvent.ActionTarget(
                    clock, 1, "phone_tap", """{"ref":"@e40"}""",
                    Selector("ViewGroup", "加入购物车", null, listOf(0, 0, 10, 10), 0),
                    Anchors("com.jingdong.app.mall", emptyList()),
                    Anchors("com.jingdong.app.mall", emptyList()),
                    true,
                ),
            )
        }
        val step = ready(id).steps.single()
        assertEquals("加入购物车", step.targetName)
    }

    /** Title/action wording is decided by a pure function: prefer the control name, use the app name for package names, and mention only the tool when just an index remains. */
    @Test fun actionLabelPrefersNamesOverInternalRefs() {
        assertEquals("点击 · 加入购物车", RunTimelineViewModel.actionLabel("点击", "加入购物车", "@e40"))
        assertEquals("打开 App · 京东", RunTimelineViewModel.actionLabel("打开 App", null, "com.jingdong.app.mall", "京东"))
        assertEquals("点击", RunTimelineViewModel.actionLabel("点击", null, "@e40"))
        assertEquals("输入文字 · 加绒裤", RunTimelineViewModel.actionLabel("输入文字", null, "加绒裤"))
        assertEquals("", RunTimelineViewModel.actionLabel(null, null, null))
    }

}
