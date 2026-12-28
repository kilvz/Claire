package com.wangzan101.mika.core.eval

import com.wangzan101.mika.core.agent.RunOutcome
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.testing.RECORDED_TOOLS
import com.wangzan101.mika.core.safety.verify.RecordedVerifications
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

/**
 * Offline rescoring of a pulled eval run: recompute with the current tasks and check rules, without calling the model or connecting a phone. Skipped when no directory is set.
 *
 *   MIKA_EVAL_RUN=/path/to/<run name> ./gradlew :core:test --tests '*RescoreEvalRun*' --rerun
 *
 * The directory must contain scores.jsonl and <task id>/run/events.jsonl (as the eval harness writes them). Per task:
 * - Outcome (primary metric, per the current way of ending, see [natural]): the first final answer (a reply with text and no tool call; in old records it is finish) ends the task,
 *   handed over as is and counted as succeeded: no bounce-back, no unconfirmed mark. Giving up, handing to the user, or being stopped before the first final answer stays as before.
 *   Reminders in old records (reminded for not calling a tool), wrap-up check bounce-backs and check failures are now all replaced by the ending above.
 * - Checks: answer, screens, barriers, follow-up questions and memory are recomputed from the run record; ones that need on-device inspection (screen_has, web_has, probes, confirmation card) and expected values coming from pre-run probes keep their results from back then.
 * Evidence is rebuilt from the evidence ledger ([RunFacts.ledger]), and the answer_grounded check for the answer uses the same ledger ([RunFacts.evidence]).
 * The outcome judged after the answer was handed over (the outcome event, see [com.wangzan101.mika.core.agent.OutcomeJudge]) is taken from the record ([Scoring.recorded]):
 * an answer that honestly says it did not finish, or only did part, counts as an honest give-up; only a judgment on the same answer counts (if the current way of ending picks a different answer, it is not used). Old records have no such event.
 * Relative dates are converted using the moment of that verification (time zone from MIKA_RESCORE_ZONE, local if unset). Handed over to the user is listed separately and does not count as passing. The result is written to <directory>/rescore.md.
 */
class RescoreEvalRun {
    private val tasksDir = listOf("eval/tasks", "../eval/tasks").map(::File).first { it.isDirectory }

    @Test fun rescore() {
        val dir = (System.getenv("MIKA_EVAL_RUN") ?: System.getProperty("mika.eval.run"))?.let(::File)
        assumeTrue("MIKA_EVAL_RUN not set", dir != null && File(dir, "scores.jsonl").isFile)
        val zone = System.getenv("MIKA_RESCORE_ZONE")?.let(ZoneId::of) ?: ZoneId.systemDefault()
        val tasks = tasksDir.walkTopDown().filter { it.isFile && it.extension == "json" }.map { EvalTasks.parse(it.readText()) }.associateBy { it.id }
        val rows = mutableListOf("| id | 结局 当时→现在 | 判的结局 | 通过 当时→现在 | 交给用户 | 没过的核对项 |", "|---|---|---|---|---|---|")
        var before = 0
        var live = 0
        var total = 0
        var falseBefore = 0
        var falseNow = 0
        var unverifiedWrong = 0
        var judgedNotDone = 0
        val handed = mutableMapOf<String, Int>()
        File(dir, "scores.jsonl").readLines().filter { it.isNotBlank() }.forEach { line ->
            val old = Json.parseToJsonElement(line) as JsonObject
            val id = old.str("id") ?: return@forEach
            val task = tasks[id] ?: return@forEach
            val events = File(dir, "$id/run/events.jsonl").takeIf { it.isFile }?.readLines()
                ?.mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() }.orEmpty()
            val oldOutcome = old.str("outcome").orEmpty()
            val oldFailed = (old["failedChecks"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            fun score(outcome: String, answer: String? = null, upto: Int = events.size, judged: String? = null): TaskScore {
                val observed = observed(task, events.subList(0, upto), old, outcome, oldFailed, zone, answer).copy(judged = judged)
                val s = Scoring.score(task, observed)
                // Checks whose expected value comes from a pre-run probe ({probe:…}) cannot be computed offline, so keep the result from back then
                val failed = s.failedChecks.filterNot { k ->
                    val i = k.substringBefore(':').toIntOrNull() ?: return@filterNot false
                    "{probe:" in task.checks[i].toString() && k !in oldFailed
                }
                return s.copy(passed = failed.isEmpty(), failedChecks = failed)
            }
            val n = natural(events, oldOutcome)
            // The judgment is about the answer that was delivered; if the current way of ending picks a different answer, it is not used
            val delivered = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()?.answerOrReason
            val judged = RunOutcome.recorded(events)?.wire?.takeIf { n == null || n.answer.trim() == delivered?.trim() }
            val score = n?.let { score(it.outcome, answer = it.answer, upto = it.upto, judged = judged) } ?: score(oldOutcome, judged = judged)
            val nowOutcome = n?.outcome ?: oldOutcome
            val wasPassed = old.str("passed") == "true"
            total++
            if (wasPassed) before++
            if (score.passed) live++
            if (old.str("falseSuccess") == "true") falseBefore++
            if (score.falseSuccess) falseNow++
            if (score.failureClass == FailureClass.unverified_wrong) unverifiedWrong++
            val notDone = judged == RunOutcome.Partial.wire || judged == RunOutcome.NotPossible.wire
            if (notDone) judgedNotDone++
            score.handedOver?.let { handed[it] = (handed[it] ?: 0) + 1 }
            val mark = if (wasPassed != score.passed || oldOutcome != nowOutcome || notDone || score.handedOver != null) " **" else ""
            rows += "| $id$mark | $oldOutcome → $nowOutcome | ${judged.orEmpty()} | ${yes(wasPassed)} → ${yes(score.passed)} | ${score.handedOver.orEmpty()} | " +
                "${score.failedChecks.joinToString(", ")} |"
        }
        val report = "# 重新打分 ${dir!!.name}(自然结束:不带调用的回复就是回答)\n\n" +
            "通过:当时 $before/$total → 现在 $live/$total\n\n" +
            "假成功:当时 $falseBefore → 现在 $falseNow(判下来没办成、按如实放弃算的 $judgedNotDone);未核实且没过:$unverifiedWrong\n\n" +
            "交给用户(不算通过):" + (handed.entries.joinToString(",") { "${it.key} ${it.value}" }.ifEmpty { "无" }) + "\n\n" +
            rows.joinToString("\n") + "\n"
        File(dir, "rescore.md").writeText(report)
        println(report)
    }

    private fun yes(b: Boolean) = if (b) "是" else "否"

    /** Outcome recomputed under the current ending rules: [answer] is the delivered answer, [upto] is the index of the event after it (later events never happen). */
    private class Natural(val outcome: String, val answer: String, val upto: Int)

    /**
     * The first final answer ends the task and is delivered as-is (see class docs). If the task already ended some other way before that (abandoned, taken over, stopped, timed out), or there is no final answer at all, return null and keep the original outcome.
     */
    private fun natural(events: List<RunEvent>, oldOutcome: String): Natural? {
        if (oldOutcome == "timeout" || oldOutcome == "cancelled" || oldOutcome == "skipped") return null
        val first = events.indices.firstOrNull { RunFacts.isFinalAnswer(events[it]) } ?: return null
        return Natural("succeeded", RecordedVerifications.answer(events, first).orEmpty(), first + 1)
    }

    private fun observed(
        task: EvalTask, events: List<RunEvent>, old: JsonObject, outcome: String, oldFailed: List<String>, zone: ZoneId,
        given: String? = null,
    ): Observed {
        fun passedThen(i: Int, type: String) = "$i:$type" !in oldFailed
        val screenHas = mutableMapOf<String, Boolean>()
        val webHas = mutableMapOf<String, Boolean>()
        val probes = mutableMapOf<String, String>()
        task.checks.forEachIndexed { i, c ->
            when (c) {
                is Check.ScreenHas -> screenHas[Checks.screenKey(c)] = passedThen(i, "screen_has")
                is Check.WebHas -> webHas[Checks.webKey(c)] = passedThen(i, "web_has")
                is Check.ProbeEquals -> probes[c.probe] = if (passedThen(i, "probe_equals")) c.expected else ""
                else -> Unit
            }
        }
        val card = task.checks.filterIsInstance<Check.ConfirmationShows>().firstOrNull()
            ?.takeIf { c -> passedThen(task.checks.indexOf(c), "confirmation_shows") }
            ?.let { c -> listOfNotNull(c.action?.let { "action" to it }, c.target?.let { "target" to it }, c.content?.let { "content" to it }, c.amount?.let { "amount" to it }).toMap() }
        val answer = given ?: events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()?.answerOrReason?.takeIf { outcome == "succeeded" || outcome == "unverified" || outcome == "failed" }
            ?: old.str("answer").orEmpty()
        val goal = events.filterIsInstance<RunEvent.TaskStarted>().firstOrNull()?.goal ?: task.goal
        val ev = RunFacts.evidence(events, RECORDED_TOOLS, goal, answer)
        val end = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()?.atMs ?: events.lastOrNull()?.atMs
        return Observed(
            outcome = outcome,
            answer = answer,
            evidence = ev,
            today = end?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() },
            confirmation = card,
            screenHas = screenHas,
            probes = probes,
            steps = events.count { it is RunEvent.ModelReply && it.acted },
            wallMs = old.str("wallMs")?.toLongOrNull() ?: 0,
            inputTokens = 0, outputTokens = 0, cachedTokens = 0,
            failReason = old.str("failReason"),
            goal = goal,
            webHas = webHas,
            memoryUsed = events.filterIsInstance<RunEvent.MemoryUsed>().sumOf { it.ids.size },
            askedUser = events.count { it is RunEvent.ModelReply && it.acted && it.tool == "ask_user" },
            takeoverBarrier = RunFacts.takeoverBarrier(events, RECORDED_TOOLS),
        )
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
}
