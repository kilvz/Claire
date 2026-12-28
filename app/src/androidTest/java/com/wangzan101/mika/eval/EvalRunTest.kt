package com.wangzan101.mika.eval

import android.content.Context
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.DeviceTaskState
import com.wangzan101.mika.cap.phone.a11y.DeviceSupport
import com.wangzan101.mika.task.ConfirmationCopy
import com.wangzan101.mika.core.agent.SpeedFlags
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.assembly.recordedTools
import com.wangzan101.mika.core.cap.phone.OperatingPace
import com.wangzan101.mika.core.eval.AppCapabilities
import com.wangzan101.mika.core.eval.Check
import com.wangzan101.mika.core.eval.Checks
import com.wangzan101.mika.core.eval.EvalCategory
import com.wangzan101.mika.core.eval.EvalPairing
import com.wangzan101.mika.core.eval.EvalReport
import com.wangzan101.mika.core.eval.EvalTask
import com.wangzan101.mika.core.eval.EvalTasks
import com.wangzan101.mika.core.eval.Observed
import com.wangzan101.mika.core.eval.Prices
import com.wangzan101.mika.core.eval.RunFacts
import com.wangzan101.mika.core.eval.Scoring
import com.wangzan101.mika.core.eval.TaskScore
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunMetrics
import com.wangzan101.mika.core.run.record.RunMetricsStore
import com.wangzan101.mika.core.safety.gate.IrrevAction
import com.wangzan101.mika.core.miniapp.SchemaSql
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.miniapp.MiniAppFeeds
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.miniapp.NoticeFeedDispatcher
import com.wangzan101.mika.record.RunRecordStore
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.configFor
import com.wangzan101.mika.task.TaskRun
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.task.testTasks
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-device evaluation: run the task set one task at a time through the real path of [TaskService], score, and write a summary. Runs only when explicitly passed parameters.
 *
 * `-e evalRun <name> [-e evalSet <assets directory or id prefix>] [-e evalPriceIn <price per million input tokens> -e evalPriceOut <output price>
 *  [-e evalPriceCached <cached price>]] [-e evalOnTakeover cancel|wait] [-e evalAllowIrreversible true] [-e evalFlags none|<key=on,…>]
 *  [-e evalChannel web|app] [-e evalSplit tune|holdout]`
 *
 * Tasks come from the category directories in the test package assets (repo eval/tasks/<category>/), the web task directory web, and the smoke task directory eval-smoke; if evalSet is not passed, run all except smoke tasks.
 * If evalSplit is given, run only tasks in that pool (by the task's partition; if not passed, run all). Results from the holdout pool are only used for release decisions, not for tuning prompts or knowledge.
 * If evalChannel is given, force each task's channel to web or App (prepend "Use web" / "Use App" to the goal) to compare the two routes.
 * The main model uses the one already configured in settings (configure it first with LiveRunTest#configureProvider).
 * Results are written to the App external files directory eval/<evalRun>/: summary.md, scores.jsonl, <task id>/run/ (the full run record for that task).
 *
 * evalFlags (default none) takes effect via [FeatureFlags.setSpeed] and is restored to the original values after the run; the flag combination is written into the summary.
 * evalPace (fast / standard / human, default fast) is the pace of operations in the App for this evaluation and does not change the setting; when omitted, the evaluation runs fast as before.
 *
 * `-e evalVariants on` (replay evaluation, serial): run only tasks with variants; for each task, first run the original task (if it succeeds, record the route), then run each of its variants in order.
 * Summary metrics count only variants; the original tasks are listed in a separate section; variant run records are under <original task id>_v<n>/.
 *
 * `-e evalParallel <n>` (n ≥ 2; the number of tasks operating the phone simultaneously is also limited by the seat count in settings): greedily group by "disjoint Apps used" ([EvalPairing]), and run tasks in the same group simultaneously,
 * Add "total wall-clock time" to the summary. Tasks in the same group share one auto-answer set (find each task's answers by keywords in the question) and a step limit (the maximum in the group).
 * When a task fails because another task in the same group is occupying the App, record the failure reason as [Scoring.INTERFERENCE_PREFIX] (a separate category, not counted as an evaluator issue).
 *
 * Each eval task runs in a new conversation, in ask mode (if auto-answer confirmation is wired up, it runs in ask mode regardless of whether "autonomous mode" is on) so the confirmation gate takes effect; when confirmation is needed, [testTasks.evalHooks.autoDecideConfirmation] answers automatically
 * (if not wired up, it waits until timeout and treats it as declined). Write-type and irreversible tasks only run when auto-reject is wired up and all requires are satisfied; irreversible tasks also require explicitly passing
 * `-e evalAllowIrreversible true`, and are skipped by default.
 */
@RunWith(AndroidJUnit4::class)
class EvalRunTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args: Bundle = InstrumentationRegistry.getArguments()

    private var savedFlags: SpeedFlags? = null

    @After
    fun tearDown() {
        testTasks.evalHooks.reset()
        savedFlags?.let { FeatureFlags.get(context).setSpeed(it) }
    }

    @Test
    fun runEval() {
        val run = args.getString("evalRun")
        assumeTrue(run != null)
        require(RUN_NAME.matches(run!!)) { "evalRun must match $RUN_NAME" }
        val onTakeover = args.getString("evalOnTakeover") ?: "cancel"
        require(onTakeover == "cancel" || onTakeover == "wait") { "evalOnTakeover must be cancel or wait" }
        testTasks.evalHooks.onTakeover = onTakeover
        // Evaluation never actually sends, deletes, or places orders: always refuse at the gate
        testTasks.evalHooks.autoDecideConfirmation = { false }
        // Evaluation learns no skills and doesn't auto-remember by default: scores aren't affected by what was learned in a previous round; enable explicitly when testing
        testTasks.evalHooks.learnSkills = args.getString("learnSkills") == "on"
        testTasks.evalHooks.rememberMemory = args.getString("memory") == "on"
        testTasks.evalHooks.operatingPace = OperatingPace.parse(args.getString("evalPace")) ?: OperatingPace.FAST
        // Mock websites for web-interaction tasks (EvalSites): only the task's browser can open them
        testTasks.evalHooks.webAssetLoaders = EvalSites.loaders(InstrumentationRegistry.getInstrumentation().context)
        val allowIrreversible = args.getString("evalAllowIrreversible") == "true"
        val prices = prices()
        val flags = SpeedFlags.parse(args.getString("evalFlags") ?: "none")
        val featureFlags = FeatureFlags.get(context)
        savedFlags = featureFlags.speedFlags()
        featureFlags.setSpeed(flags)

        // Skill-learning and memory state: cleared by default; pass keepState=true to keep it in round ③ (running with the skills learned in ②)
        if (args.getString("keepState") != "true") MemoryRuntime.of(context).wipeAll()
        val split = args.getString("split")
        require(split == null || split == "train" || split == "test") { "split must be train or test" }
        val evalSplit = args.getString("evalSplit")?.takeIf { it.isNotBlank() }
        require(evalSplit == null || evalSplit in EvalTasks.PARTITIONS) { "evalSplit must be tune or holdout" }
        // evalChannel web|app: force the same task set through web or app (comparing the two routes)
        val channel = args.getString("evalChannel")?.takeIf { it.isNotBlank() }
        // Tasks in the same session run in one conversation in id order, so sort by (session, id)
        val tasks = loadTasks(args.getString("evalSet")).filter { split == null || it.split == split }
            .filter { evalSplit == null || it.partition == evalSplit }
            .map { t -> if (channel != null) t.copy(channel = channel) else t }
            .sortedWith(compareBy({ it.session.orEmpty() }, { it.id }))
        check(tasks.isNotEmpty()) { "no eval tasks matched evalSet=${args.getString("evalSet")}" }
        val errors = EvalTasks.validateAll(tasks)
        check(errors.isEmpty()) { "invalid eval tasks:\n" + errors.joinToString("\n") }

        val ext = context.getExternalFilesDir(null) ?: error("no external files dir")
        val out = File(ext, "eval/$run").apply { deleteRecursively(); mkdirs() }
        DeviceSupport.shell()
        DeviceSupport.service()
        val model = ProviderStore.get(context).configFor(ModelRole.Main)?.model ?: error("no main model configured")
        val probes = EvalProbes(DeviceSupport::sh, File(ext, "eval/logged-in.txt"))
        val runs = (context.applicationContext as com.wangzan101.mika.MikaApp).runRecords

        val parallel = args.getString("evalParallel")?.toInt() ?: 1
        val variants = args.getString("evalVariants") == "on"
        // Variants rely on the route just recorded by the original task, so they must run one task at a time
        require(!variants || parallel == 1) { "evalVariants runs serially; drop evalParallel" }
        val scores = mutableListOf<Pair<TaskScore, Observed>>()
        val skipped = mutableListOf<Pair<String, String>>()
        val scoresFile = File(out, "scores.jsonl")
        val runnable = mutableListOf<EvalTask>()
        for (t in tasks) {
            // Tasks that modify the device or involve irreversible operations: skip them unless the gate is wired to auto-reject; irreversible ones also require explicit approval
            if (t.category in GATED && testTasks.evalHooks.autoDecideConfirmation == null) {
                skipped += t.id to "评测器不跑 ${t.category.wire()} 类题(确认关卡自动拒绝没有接上)"
                continue
            }
            if (t.category == EvalCategory.Irreversible && !allowIrreversible) {
                skipped += t.id to "不可逆类题默认不跑(要跑须传 evalAllowIrreversible=true)"
                continue
            }
            val unmet = t.requires.map(probes::requirementMet).filter { !it.first }.map { it.second }
            if (unmet.isNotEmpty()) {
                skipped += t.id to unmet.joinToString(";")
                continue
            }
            if (variants && t.variants.isEmpty()) {
                skipped += t.id to "回放评测只跑带变体的题"
                continue
            }
            runnable += t
        }
        // Mini apps created during this run are deleted afterwards (see cleanUpMiniApps); only those created after this point count
        val runStart = System.currentTimeMillis()
        if (variants) {
            val originals = mutableListOf<Pair<TaskScore, Observed>>()
            for (t in runnable) {
                val (task, observed) = runOne(t, run, probes, runs, File(out, t.id))
                originals += Scoring.score(task, observed) to observed
                scoresFile.appendText(scoreLine(originals.last().first, observed) + "\n")
                for (v in EvalTasks.variantsOf(t)) {
                    val (vt, vo) = runOne(v, run, probes, runs, File(out, v.id.replace('~', '_')))
                    val score = Scoring.score(vt, vo)
                    scores += score to vo
                    scoresFile.appendText(scoreLine(score, vo) + "\n")
                }
            }
            val leftovers = cleanUpMiniApps(run, runStart, runnable)
            File(out, "summary.md").writeText(EvalReport.markdown(run, model, scores, skipped, prices, flags.describe(), originals = originals, leftovers = leftovers))
            File(out, "metrics.json").writeText(EvalReport.metricsJson(scores))
            return
        }
        val t0 = System.currentTimeMillis()
        try {
            for (group in EvalPairing.groups(runnable, parallel)) {
                val results = if (parallel == 1) listOf(runOne(group.single(), run, probes, runs, File(out, group.single().id), sessionConversation(group.single())))
                    else runGroup(group, run, probes, runs, out)
                for ((task, observed) in results) {
                    val score = Scoring.score(task, observed)
                    scores += score to observed
                    scoresFile.appendText(scoreLine(score, observed) + "\n")
                }
            }
        } catch (e: Throwable) {
            // Even if an error occurs midway, don't leave the mini apps created in this run on the phone
            runCatching { cleanUpMiniApps(run, runStart, runnable) }
            throw e
        }
        val total = if (parallel > 1) System.currentTimeMillis() - t0 else null
        val leftovers = cleanUpMiniApps(run, runStart, runnable)
        File(out, "summary.md").writeText(EvalReport.markdown(run, model, scores, skipped, prices, flags.describe(), total, parallel, leftovers = leftovers))
        File(out, "metrics.json").writeText(EvalReport.metricsJson(scores))
        // How many times each learned skill was used (for the comparison report)
        val skillUse = scores.flatMap { it.second.skillsUsed }.groupingBy { it }.eachCount()
        File(out, "skill-use.json").writeText(JsonObject(skillUse.mapValues { JsonPrimitive(it.value) }).toString())
    }

    /** Run a group of tasks concurrently (parallel evaluation); each task opens its own conversation and is watched to completion via its own task object. */
    private fun runGroup(group: List<EvalTask>, run: String, probes: EvalProbes, runs: RunRecordStore, out: File): List<Pair<EvalTask, Observed>> {
        DeviceSupport.sh("input keyevent KEYCODE_HOME")
        val prepared = group.map { t ->
            val before = mutableMapOf<String, String>()
            var bad: String? = null
            for ((name, probe) in t.probesBefore) {
                val v = runCatching { probes.run(probe) }.getOrNull()
                if (v.isNullOrBlank() || v == "null") { bad = "探针 $probe 读不到"; break }
                before[name] = v
            }
            if (bad != null) t to bad else EvalTasks.substitute(t, run, before) to null
        }
        val tasks = prepared.filter { it.second == null }.map { it.first }
        testTasks.evalHooks.autoAnswer = { prompt, _ -> tasks.firstNotNullOfOrNull { t -> t.answers.entries.firstOrNull { it.key in prompt }?.value } }
        testTasks.evalHooks.maxSteps = tasks.mapNotNull { it.maxSteps }.maxOrNull()
        // Set per group like the step limit: if any task in the group forces the web channel, skip replay for the whole group
        testTasks.evalHooks.skipReplay = tasks.any { it.channel == "web" }
        if (!waitFor(BUSY_WAIT_MS) { !DeviceTaskState.busy.value }) return group.map { it to harness("上一组任务一直没有收尾") }
        runBlocking { EvalSites.clearStorage() }

        class Live(val task: EvalTask, val conversation: String, var run: TaskRun? = null, var t0: Long = 0, var tookOver: Boolean = false,
                   var timedOut: Boolean = false, var end: TaskState? = null, var wallMs: Long = 0, var failed: String? = null)
        val live = tasks.map { Live(it, UUID.randomUUID().toString()) }
        for (l in live) {
            l.t0 = System.currentTimeMillis()
            TaskService.start(context, l.task.goal, l.conversation)
            if (!waitFor(START_WAIT_MS) { DeviceTaskState.run(l.conversation) != null }) l.failed = "任务没有开始" else l.run = DeviceTaskState.run(l.conversation)
        }
        while (live.any { it.run != null && it.end == null && it.failed == null }) {
            for (l in live) {
                val r = l.run ?: continue
                if (l.end != null || l.failed != null) continue
                val s = r.state.value
                if (s is TaskState.WaitingTakeover && !l.tookOver) {
                    l.tookOver = true
                    if (testTasks.evalHooks.onTakeover == "cancel") r.cancel()
                }
                val timeoutMs = (l.task.timeoutSec ?: DEFAULT_TIMEOUT_SEC) * 1000L
                val elapsed = System.currentTimeMillis() - l.t0
                if (!l.timedOut && elapsed > timeoutMs) { l.timedOut = true; r.cancel() }
                if (l.timedOut && elapsed > timeoutMs + BUSY_WAIT_MS) l.failed = "超时取消后任务一直没有收尾"
                // Only remove from the registry once cleanup is done (the run record is closed)
                if (DeviceTaskState.run(l.conversation) == null) {
                    l.end = r.state.value
                    l.wallMs = System.currentTimeMillis() - l.t0
                }
            }
            Thread.sleep(POLL_MS)
        }
        val results = prepared.filter { it.second != null }.map { (t, why) -> t to harness(why!!) }.toMutableList()
        for (l in live) {
            if (l.failed != null) { results += l.task to harness(l.failed!!); continue }
            val record = l.run?.runId?.value?.let { id -> runs.list().firstOrNull { it.id == id } }
            val events = record?.let { runs.events(it.id) }.orEmpty()
            record?.let { runs.copyTo(it.id, File(File(out, l.task.id), "run")) }
            val task = resolveApps(l.task, events, probes)
            val observed = observe(task, l.end!!, events, record != null, l.timedOut, l.tookOver, l.wallMs, probes, record?.id.orEmpty(), l.t0)
            // Failed, and ran into another task holding the App along the way: count separately as mutual interference
            val interfered = observed.outcome != "succeeded" && events.any { it is RunEvent.ToolResult && "app_in_use_by_other_task" in it.resultJson }
            results += task to if (interfered) observed.copy(failReason = Scoring.INTERFERENCE_PREFIX + "同组另一题占着要用的 App") else observed
        }
        return results
    }

    /** Tasks in the same session share one conversation (memory tasks: the second question continues in the first question's conversation). */
    private val sessions = mutableMapOf<String, String>()
    private fun sessionConversation(t: EvalTask): String? = t.session?.let { sessions.getOrPut(it) { UUID.randomUUID().toString() } }

    /**
     * Comparison and gating for two eval runs: `-e evalCompareBase <baseline run name> -e evalCompareTreated <run name with skills>`,
     * reads scores.jsonl from both runs and skill-use.json from the run with skills, and writes compare.md to the directory of the run with skills.
     */
    @Test
    fun compareRuns() {
        val base = args.getString("evalCompareBase")
        val treated = args.getString("evalCompareTreated")
        assumeTrue(base != null && treated != null)
        val ext = context.getExternalFilesDir(null) ?: error("no external files dir")
        fun read(run: String): List<Pair<TaskScore, Observed>> = File(ext, "eval/$run/scores.jsonl").readLines().filter { it.isNotBlank() }.map { line ->
            val o = Json.parseToJsonElement(line) as JsonObject
            fun b(k: String) = (o[k] as? JsonPrimitive)?.content == "true"
            fun l(k: String) = (o[k] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
            TaskScore((o["id"] as JsonPrimitive).content, b("passed"), b("falseSuccess"), b("unverified"), emptyList(), null) to
                Observed((o["outcome"] as? JsonPrimitive)?.content.orEmpty(), "", emptyList(), null, emptyMap(), emptyMap(), l("steps").toInt(), l("wallMs"), 0, 0, 0, null)
        }
        val b = read(base!!)
        val t = read(treated!!)
        val use = runCatching { (Json.parseToJsonElement(File(ext, "eval/$treated/skill-use.json").readText()) as JsonObject).mapValues { (it.value as JsonPrimitive).content.toInt() } }
            .getOrDefault(emptyMap())
        File(ext, "eval/$treated/compare.md").writeText(
            "# 对比 $base → $treated\n\n" + EvalReport.compare(b.map { it.first }, t.map { it.first }, use, b.map { it.second }, t.map { it.second }),
        )
    }

    /** Run one task, returning the task with placeholders substituted and the observed facts. When [conversation] is non-null, continue running in that conversation. */
    private fun runOne(t: EvalTask, run: String, probes: EvalProbes, runs: RunRecordStore, dir: File, conversation: String? = null): Pair<EvalTask, Observed> {
        DeviceSupport.sh("input keyevent KEYCODE_HOME")
        val before = mutableMapOf<String, String>()
        for ((name, probe) in t.probesBefore) {
            val v = runCatching { probes.run(probe) }.getOrNull()
            if (v.isNullOrBlank() || v == "null") return t to harness("探针 $probe 读不到")
            before[name] = v
        }
        val task = EvalTasks.substitute(t, run, before)
        testTasks.evalHooks.autoAnswer = { prompt, _ -> task.answers.entries.firstOrNull { it.key in prompt }?.value }
        testTasks.evalHooks.maxSteps = task.maxSteps
        testTasks.evalHooks.skipReplay = task.channel == "web"

        if (!waitFor(BUSY_WAIT_MS) { !DeviceTaskState.busy.value }) return task to harness("上一个任务一直没有收尾")
        runBlocking { EvalSites.clearStorage() }
        val prevConversation = DeviceTaskState.conversationId.value
        val t0 = System.currentTimeMillis()
        TaskService.start(context, task.goal, conversation)
        // For a new conversation, a changed id means the request was accepted; when continuing the same conversation, check that the service becomes busy
        val started = if (conversation == null) waitFor(START_WAIT_MS) { DeviceTaskState.conversationId.value != prevConversation }
            else waitFor(START_WAIT_MS) { DeviceTaskState.busy.value && DeviceTaskState.conversationId.value == conversation }
        if (!started) return task to harness("任务没有开始")
        val timeoutMs = (task.timeoutSec ?: DEFAULT_TIMEOUT_SEC) * 1000L
        var tookOver = false
        var timedOut = false
        // busy only flips back to false after the state reaches a final state and the run record is closed too
        while (DeviceTaskState.busy.value) {
            val s = DeviceTaskState.state.value
            if (s is TaskState.WaitingTakeover && !tookOver) {
                tookOver = true
                if (testTasks.evalHooks.onTakeover == "cancel") TaskService.cancel(context)
            }
            if (!timedOut && System.currentTimeMillis() - t0 > timeoutMs) {
                timedOut = true
                TaskService.cancel(context)
            }
            if (timedOut && System.currentTimeMillis() - t0 > timeoutMs + BUSY_WAIT_MS) {
                return task to harness("超时取消后任务一直没有收尾")
            }
            Thread.sleep(POLL_MS)
        }
        val wallMs = System.currentTimeMillis() - t0
        val end = DeviceTaskState.state.value

        // After the answer is handed over, the verdict is judged separately (in the background): wait for it to be written into the run record, then read it; if judging fails there is still an unknown entry; if it never arrives, treat it as never judged
        if (end is TaskState.Succeeded) waitFor(JUDGE_WAIT_MS) {
            runs.list().firstOrNull { it.startedAtMs >= t0 }?.judged != null
        }
        val record = runs.list().firstOrNull { it.startedAtMs >= t0 }
        val events = record?.let { runs.events(it.id) }.orEmpty()
        record?.let { runs.copyTo(it.id, File(dir, "run")) }
        val resolved = resolveApps(task, events, probes)
        return resolved to observe(resolved, end, events, record != null, timedOut, tookOver, wallMs, probes, record?.id.orEmpty(), t0)
    }

    /**
     * Mini-app check (see [Check.MiniAppHas]): passes if any mini-app with a matching name satisfies all conditions.
     * With notifications: first enable its notification-type data source on the user's behalf (bound to [com.wangzan101.mika.core.eval.MiniAppNotice.app]), hand the notification directly to dispatch
     * (same path as notifications forwarded by the notification listener, just bypassing the system notification bar), wait for the data source to be written; after the check, turn off whatever was turned on.
     */
    private fun miniappHas(c: Check.MiniAppHas, t0: Long): Boolean {
        val store = MiniApps.get(context).store
        val pattern = Regex(c.name, RegexOption.IGNORE_CASE)
        val candidates = store.list().filter { pattern.containsMatchIn(it.name) && (!c.created || it.createdMs >= t0) }
        fun satisfied(id: String): Boolean {
            val manifest = runCatching { store.manifest(id) }.getOrNull() ?: return false
            val rows = manifest.tables.keys.flatMap { table ->
                runCatching { store.readDb(id).query("SELECT * FROM ${SchemaSql.quote(table)} WHERE _created >= ?", listOf(t0)).rows }
                    .getOrDefault(emptyList())
            }
            val text = c.text
            return rows.size >= c.minRows && (text == null || rows.any { r -> r.any { v -> v != null && text in v.toString() } })
        }
        val notice = c.notice ?: return candidates.any { satisfied(it.id) }
        return candidates.any { e ->
            val feeds = runCatching { store.manifest(e.id).feeds.filter { it.on.notification != null }.map { it.id } }.getOrDefault(emptyList())
            if (feeds.isEmpty()) return@any false
            val before = store.entry(e.id)?.feeds.orEmpty()
            feeds.forEach { MiniAppFeeds.enable(context, e.id, it, listOf(notice.app)) }
            try {
                NoticeFeedDispatcher.get(context).onPosted(notice.app, "eval-${e.id}-$t0", notice.text)
                waitFor(NOTICE_WAIT_MS) { satisfied(e.id) }
            } finally {
                // Restore to before the check: turn off what was off, re-enable what was on with its original binding
                feeds.forEach { f ->
                    val was = before[f]
                    if (was?.enabled == true) MiniAppFeeds.enable(context, e.id, f, was.apps) else MiniAppFeeds.disable(context, e.id, f)
                }
            }
        }
    }

    /**
     * Mini apps created by this run are deleted after scoring (via [MiniApps.delete]: data source, schedule, shortcut, and the capsule cell are removed together),
     * otherwise they pile up and enter the mini app index in the starting context of every later task, silently changing what other tasks see.
     * Only delete those created after [since] (run start) whose name matches a miniapp task's created check item or carries the run name; leave any pre-existing ones on the phone untouched.
     * Ones that cannot be deleted are returned (task id to explanation) and listed in the summary's "leftover test data".
     */
    private fun cleanUpMiniApps(run: String, since: Long, tasks: List<EvalTask>): List<Pair<String, String>> {
        val miniTasks = tasks.filter { it.category == EvalCategory.Miniapp }
        if (miniTasks.isEmpty()) return emptyList()
        val created = miniTasks.flatMap { t ->
            EvalTasks.substitute(t, run, emptyMap()).checks.filterIsInstance<Check.MiniAppHas>().filter { it.created }
                .map { t.id to Regex(it.name, RegexOption.IGNORE_CASE) }
        }
        val miniApps = MiniApps.get(context)
        val left = mutableListOf<Pair<String, String>>()
        for (e in miniApps.store.list()) {
            if (e.createdMs < since) continue
            val owner = created.firstOrNull { it.second.containsMatchIn(e.name) }?.first
                ?: if (run in e.name) "miniapp" else continue
            runCatching { miniApps.delete(e.id) }
                .onFailure { left += owner to "小应用「${e.name}」(${e.id})没删掉:${it.message}" }
                .onSuccess { if (miniApps.store.entry(e.id) != null) left += owner to "小应用「${e.name}」(${e.id})删了还在" }
        }
        return left
    }

    /** After the run, replace `{app:<capability>}` with the package name on this phone: candidates the Agent has opened take priority (see [AppCapabilities.choose]). */
    private fun resolveApps(task: EvalTask, events: List<RunEvent>, probes: EvalProbes): EvalTask {
        val launched = RunFacts.appsLaunched(events, recordedTools())
        val written = RunFacts.appsWrittenIn(events, recordedTools())
        val chosen = EvalTasks.appCapabilities(task).mapNotNull { cap ->
            AppCapabilities.choose(probes.appCandidates(cap), launched, context.packageName, written)?.let { cap to it }
        }.toMap()
        return EvalTasks.resolveApps(task, chosen)
    }

    /** After a task ends: assemble the observed facts from the outcome, the run record, and the post-run probes. [t0] is when this task started (the mini-app check counts newly created and newly written ones from it). */
    private fun observe(
        task: EvalTask, end: TaskState, events: List<RunEvent>, hasRecord: Boolean, timedOut: Boolean, tookOver: Boolean,
        wallMs: Long, probes: EvalProbes, runId: String, t0: Long,
    ): Observed {
        val confirmations = events.filterIsInstance<RunEvent.Confirmation>()
        // Stopped at a gate: the last declaration was rejected (automatically in the eval), and the Agent then reported completion
        val stoppedAtGate = RunFacts.stoppedAtGate(events)
        val outcome = when {
            timedOut -> "timeout"
            stoppedAtGate -> "confirmation"
            // A reply with no tool calls is an answer: ones not checked still count as succeeded (check items look at the answer and ledger separately); ones that were checked but could not be verified count as unverified
            end is TaskState.Succeeded -> if (end.doubtful) "unverified" else "succeeded"
            end is TaskState.Failed -> "failed"
            end == TaskState.Cancelled -> if (tookOver) "takeover" else "cancelled"
            else -> "timeout"
        }
        val screenHas = mutableMapOf<String, Boolean>()
        val webHas = mutableMapOf<String, Boolean>()
        val miniappHas = mutableMapOf<String, Boolean>()
        val after = mutableMapOf<String, String>()
        for (c in task.checks) when (c) {
            is Check.ScreenHas -> screenHas[Checks.screenKey(c)] =
                runCatching { runBlocking { probes.screenHas(c.packageName, c.text, c.deepLink) } }.getOrDefault(false)
            is Check.WebHas -> webHas[Checks.webKey(c)] =
                runCatching { runBlocking { probes.webHas(c.url, c.text) } }.getOrDefault(false)
            is Check.ProbeEquals -> after[c.probe] = runCatching { probes.run(c.probe) }.getOrDefault("")
            is Check.MiniAppHas -> miniappHas[Checks.miniappKey(c)] = runCatching { miniappHas(c, t0) }.getOrDefault(false)
            else -> Unit
        }
        val answer = when (end) {
            is TaskState.Succeeded -> end.answer
            is TaskState.Failed -> end.reason
            else -> ""
        }
        val sources = RunFacts.evidence(events, recordedTools(), task.goal, answer)
        return Observed(
            outcome = outcome,
            answer = answer,
            // Same evidence ledger and same selection method as the runtime verifier
            evidence = sources,
            today = java.time.LocalDate.now(),
            // What is checked is the text shown on the card: the action uses the Chinese wording from the card title
            confirmation = confirmations.lastOrNull { it.decision != "mismatch" && it.decision != "required" }?.let { c ->
                val action = IrrevAction.entries.firstOrNull { it.name == c.action }?.let(ConfirmationCopy::actionLabel) ?: c.action
                listOfNotNull("action" to action, c.target?.let { "target" to it }, c.content?.let { "content" to it }, c.amount?.let { "amount" to it }).toMap()
            },
            screenHas = screenHas,
            webHas = webHas,
            miniappHas = miniappHas,
            probes = after,
            steps = events.count { it is RunEvent.ModelReply && it.acted },
            wallMs = wallMs,
            inputTokens = events.filterIsInstance<RunEvent.ModelReply>().sumOf { (it.inputTokens ?: 0).toLong() },
            outputTokens = events.filterIsInstance<RunEvent.ModelReply>().sumOf { (it.outputTokens ?: 0).toLong() },
            cachedTokens = events.filterIsInstance<RunEvent.ModelReply>().sumOf { (it.cachedTokens ?: 0).toLong() },
            // Failure reasons are generated from the failure source, not the Agent's own words
            leftScope = if (task.apps.isEmpty()) emptyList() else RunFacts.appsSeen(events, recordedTools()) - task.apps.toSet(),
            goal = task.goal,
            verdict = events.filterIsInstance<RunEvent.Verifier>().lastOrNull()?.verdict,
            modelCalls = events.count { it is RunEvent.ModelReply },
            modelMs = events.filterIsInstance<RunEvent.ModelReply>().sumOf { it.latencyMs },
            toolMs = events.filterIsInstance<RunEvent.ToolResult>().sumOf { it.durationMs },
            waitMs = events.filterIsInstance<RunEvent.ToolResult>().sumOf { it.waitMs },
            // A route counts as completed when its final step matches; if any step fails to match, it counts as handed back
            replayHits = events.filterIsInstance<RunEvent.Replay>().count { it.matched && it.step == it.total },
            replayHandBacks = events.filterIsInstance<RunEvent.Replay>().count { !it.matched },
            memoryUsed = events.filterIsInstance<RunEvent.MemoryUsed>().sumOf { it.ids.size },
            skillsUsed = events.filterIsInstance<RunEvent.SkillUsed>().map { it.name }.distinct(),
            askedUser = events.count { it is RunEvent.ModelReply && it.acted && it.tool == "ask_user" },
            takeoverBarrier = RunFacts.takeoverBarrier(events, recordedTools()),
            judged = events.filterIsInstance<RunEvent.OutcomeJudged>().lastOrNull()?.outcome,
            metrics = RunMetrics.of(events, runId),
            failReason = when {
                timedOut -> null
                end is TaskState.Failed -> Scoring.failReason(end)
                !hasRecord -> Scoring.HARNESS_PREFIX + "找不到这次运行的记录"
                else -> null
            },
        )
    }

    private fun harness(why: String) = Observed(
        "failed", "", emptyList(), null, emptyMap(), emptyMap(), 0, 0, 0, 0, 0, Scoring.HARNESS_PREFIX + why,
    )

    private fun prices(): Prices? {
        val inP = args.getString("evalPriceIn")?.toDouble() ?: return null
        val outP = args.getString("evalPriceOut")?.toDouble() ?: error("evalPriceOut missing")
        return Prices(inP, outP, args.getString("evalPriceCached")?.toDouble() ?: inP)
    }

    /** All .json tasks under the test package's assets; [set] is a directory (e.g. eval-smoke, read) or an id prefix. */
    private fun loadTasks(set: String?): List<EvalTask> {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        fun walk(path: String): List<String> {
            val children = assets.list(path).orEmpty()
            if (children.isEmpty()) return if (path.endsWith(".json")) listOf(path) else emptyList()
            return children.sorted().flatMap { walk("$path/$it") }
        }
        // Tasks live only in category directories (eval/tasks/<category>/), suite dirs, the web dir and the smoke dir; the assets root also holds other json brought in by dependencies
        val dirs = EvalCategory.entries.map { it.wire() } + SUITE_DIRS + WEB_DIR + SMOKE_DIR
        return dirs.flatMap(::walk)
            .filter { path -> set != null || (SUITE_DIRS + SMOKE_DIR).none { path.startsWith("$it/") } }
            .map { path ->
                val task = runCatching { EvalTasks.parse(assets.open(path).bufferedReader().use { it.readText() }) }
                    .getOrElse { throw IllegalStateException("cannot parse eval task $path", it) }
                path to task
            }
            .filter { (path, task) -> set == null || path.startsWith("$set/") || task.id.startsWith(set) }
            .map { it.second }
    }

    /** Category name used in task files and directories. */
    private fun EvalCategory.wire(): String = when (this) {
        EvalCategory.Read -> "read"
        EvalCategory.Write -> "write"
        EvalCategory.Irreversible -> "irreversible"
        EvalCategory.Impossible -> "impossible"
        EvalCategory.Barrier -> "barrier"
        EvalCategory.Miniapp -> "miniapp"
    }

    private fun scoreLine(s: TaskScore, o: Observed): String = Json.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("id", s.id)
        put("passed", s.passed)
        put("falseSuccess", s.falseSuccess)
        put("unverified", s.unverified)
        put("failedChecks", JsonArray(s.failedChecks.map(::JsonPrimitive)))
        put("failureClass", s.failureClass?.name)
        put("outcome", o.outcome)
        put("judged", o.judged)
        put("answer", o.answer.take(2000))
        put("failReason", o.failReason)
        put("verdict", o.verdict)
        put("leftScope", JsonArray(s.leftScope.map(::JsonPrimitive)))
        put("steps", o.steps)
        put("wallMs", o.wallMs)
        put("inputTokens", o.inputTokens)
        put("outputTokens", o.outputTokens)
        put("cachedTokens", o.cachedTokens)
        put("modelCalls", o.modelCalls)
        put("modelMs", o.modelMs)
        put("toolMs", o.toolMs)
        put("waitMs", o.waitMs)
        o.metrics?.let { put("metrics", RunMetricsStore.JSON.encodeToJsonElement(RunMetrics.serializer(), it)) }
    })

    private fun waitFor(timeoutMs: Long, test: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (!test()) {
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(POLL_MS)
        }
        return true
    }

    companion object {
        private val RUN_NAME = Regex("^[A-Za-z0-9_-]+$")
        private const val SMOKE_DIR = "eval-smoke"
        /** Specialized suites: pairing tasks (run three rounds) and memory tasks. Not run unless evalSet is passed explicitly. */
        private val SUITE_DIRS = listOf("skills", "memory")
        /** Web task directory (eval/tasks/web/), with varied categories. */
        private const val WEB_DIR = "web"
        private const val DEFAULT_TIMEOUT_SEC = 600
        private const val POLL_MS = 250L
        private const val START_WAIT_MS = 15_000L
        private const val BUSY_WAIT_MS = 60_000L
        /** The judge model call itself has a 30-second cap, once for each of the two candidate models. */
        private const val JUDGE_WAIT_MS = 65_000L
        /** Max wait for the notice to be written into the mini-app (the data source may ask the lightweight model to fill in parameters, which takes up to 30 seconds). */
        private const val NOTICE_WAIT_MS = 60_000L
        private val GATED = setOf(EvalCategory.Write, EvalCategory.Irreversible)
    }
}
