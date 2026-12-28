package com.wangzan101.mika.record

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.wangzan101.mika.core.run.record.Redactor
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunMetrics
import com.wangzan101.mika.core.run.record.RunMetricsStore
import com.wangzan101.mika.core.run.record.RunRecords
import com.wangzan101.mika.core.run.record.RunSink
import com.wangzan101.mika.core.run.record.RunSummary
import com.wangzan101.mika.core.run.trace.TraceStore
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.core.workspace.DirQuota
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val TAG = "RunRecordStore"
private const val MAX_WIDTH = 720
private const val JPEG_QUALITY = 70

/**
 * Run records on disk: under `files/runs/<yyyyMMdd-HHmmss>-<6 chars>/` there are run.json (summary), events.jsonl (one event per line),
 * screens/NNNN.jpg (screen reading frames). Keep everything within [keepDays] days, and at least the most recent [keep] runs; delete anything outside both,
 * then delete from the oldest by the total byte cap [maxBytes] (same quota as detailed tracing, see [DirQuota]). Disk write errors are only logged and do not affect the task.
 * Per-run metrics ([RunMetrics]) are stored separately in `files/run-metrics.jsonl` ([metrics]) and are not removed along with the records.
 * Only one instance per process (held by MikaApp): both the live set and the directory size cache live on this instance.
 */
class RunRecordStore internal constructor(
    filesDir: File,
    private val externalDir: () -> File?,
    private val keep: Int,
    private val clock: () -> Long,
    private val keepDays: Int = KEEP_DAYS,
    private val maxBytes: Long = TraceStore.DEFAULT_LIMIT_MIB * TraceStore.MIB,
    private val encode: (ByteArray) -> ByteArray?,
) {
    constructor(context: Context, keep: Int = 30) : this(
        context.applicationContext.filesDir,
        { context.applicationContext.getExternalFilesDir(null) },
        keep,
        System::currentTimeMillis,
        encode = { png -> toJpeg(png) },
    )

    init { require(keep > 0) { "keep must be positive" } }

    private val root = File(filesDir, "runs")

    /** Live set and directory size cache for each runs/ directory (one internal, one external mirror). */
    private class DirState {
        val live = mutableSetOf<String>()
        val sizes = mutableMapOf<String, Long>()
    }

    private val dirStates = mutableMapOf<File, DirState>()

    private fun stateOf(parent: File): DirState = synchronized(dirStates) { dirStates.getOrPut(parent) { DirState() } }

    private fun clearSizes(parent: File) {
        val state = synchronized(dirStates) { dirStates[parent] } ?: return
        synchronized(state.sizes) { state.sizes.clear() }
    }

    private fun invalidateSize(parent: File, runId: String) {
        val state = synchronized(dirStates) { dirStates[parent] } ?: return
        synchronized(state.sizes) { state.sizes.remove(runId) }
    }

    /** Per-run metrics; recorded by the writer thread when the run record is closed (see [RunHandle]). */
    val metrics = RunMetricsStore(File(filesDir, RunMetricsStore.FILE_NAME))

    fun open(goal: String): RunHandle {
        val start = clock()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(start))
        val suffix = (1..6).map { ALPHABET[Random.nextInt(ALPHABET.length)] }.joinToString("")
        val id = "$stamp-$suffix"
        val dir = File(root, id)
        dir.mkdirs()
        val state = stateOf(root)
        synchronized(state.live) { state.live += id }
        val handle = RunHandle(id, dir, RunSummary(id = id, goal = Redactor.text(goal), startedAtMs = start), encode, metrics::append) {
            synchronized(state.live) { state.live -= id }
        }
        prune(root, runDirs())
        return handle
    }

    /** Newest first. */
    fun list(): List<RunSummary> = runDirs().reversed().mapNotNull { d ->
        runCatching { RunEvent.json.decodeFromString(RunSummary.serializer(), File(d, RUN_JSON).readText()) }.getOrNull()
    }

    /** The summary of one run; null when the record has already been cleaned up or cannot be read. */
    fun summary(runId: String): RunSummary? = dirOf(runId)?.let { d ->
        runCatching { RunEvent.json.decodeFromString(RunSummary.serializer(), File(d, RUN_JSON).readText()) }.getOrNull()
    }

    /** Hands a read-only view to the core (to look up the records of earlier turns of this conversation, see history_read); reads on the IO thread. */
    fun reader(): RunRecords = object : RunRecords {
        override suspend fun summary(runId: String) = withContext(Dispatchers.IO) { this@RunRecordStore.summary(runId) }
        override suspend fun events(runId: String) = withContext(Dispatchers.IO) { this@RunRecordStore.events(runId) }
    }

    fun events(runId: String): List<RunEvent> {
        val f = File(dirOf(runId) ?: return emptyList(), EVENTS)
        if (!f.isFile) return emptyList()
        return f.readLines().filter { it.isNotBlank() }.mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() }
    }

    /** Extracts the usage fields from the existing JSONL in their original order. Nulls in old records, multiple replies of the same step, and compressed events without a step number are preserved as they are. */
    fun usageLog(runId: String): String {
        val dir = dirOf(runId) ?: throw FileNotFoundException("Run is unavailable")
        return File(dir, EVENTS).useLines { lines ->
            buildString {
                for ((index, line) in lines.withIndex()) {
                    if (line.isBlank()) continue
                    val event = try {
                        RunEvent.json.parseToJsonElement(line) as? JsonObject
                    } catch (_: SerializationException) { null }
                    val type = event?.get("type") as? JsonPrimitive
                    if (event == null || type == null) {
                        // A process interruption may leave a partially written line. Mark the gap and keep the remaining events.
                        appendLine("""{"type":"unreadable_event","line":${index + 1}}""")
                        continue
                    }
                    val fields = USAGE_FIELDS[type.content] ?: continue
                    val metadata = event.filter { (key, value) ->
                        value is JsonPrimitive && (key == "type" || key == "atMs" || key in fields)
                    }
                    appendLine(JsonObject(metadata).toString())
                }
            }.ifEmpty { throw IOException("No run usage events") }
        }
    }

    /**
     * Records one further event after the run record has been closed (the outcome judged after the answer was handed over): appended to events.jsonl and counted into the run.json summary.
     * If the record has already been cleaned up or the write fails, it is only logged and does not affect the task.
     */
    @Synchronized
    fun append(runId: String, e: RunEvent) {
        val dir = dirOf(runId) ?: return
        runCatching {
            File(dir, EVENTS).appendText(RunEvent.encode(e) + "\n")
            val summaryFile = File(dir, RUN_JSON)
            val summary = RunEvent.json.decodeFromString(RunSummary.serializer(), summaryFile.readText()).with(e)
            val text = RunEvent.json.encodeToString(RunSummary.serializer(), summary)
            if (!AtomicFiles.write(summaryFile, text, durable = false, move = AtomicFiles.Move.Rename)) error("rename failed")
            invalidateSize(root, runId)
            if (e is RunEvent.OutcomeJudged) metrics.update(runId) { it.copy(judged = e.outcome) }
        }.onFailure { runCatching { MikaLog.w(TAG, "could not append to run $runId", it) } }
    }

    fun screen(runId: String, id: Int): File? = dirOf(runId)?.let { File(it, screenPath(id)) }?.takeIf { it.isFile }

    /** Copied to runs/ under the external files dir so it can be pulled to a dev machine (for debug builds and evaluation); retention there follows the same rules. */
    fun mirrorToExternal(runId: String) {
        val ext = File(externalDir() ?: return, "runs")
        if (copyTo(runId, File(ext, runId))) runCatching { prune(ext, dirsIn(ext)) }
    }

    /** Copies the whole directory of one run to [dest] (evaluation puts each task's records under its own result directory). */
    fun copyTo(runId: String, dest: File): Boolean {
        val src = dirOf(runId) ?: return false
        return runCatching { src.copyRecursively(dest, overwrite = true) }
            .onFailure { runCatching { MikaLog.w(TAG, "could not copy run $runId", it) } }
            .getOrDefault(false)
    }

    /** Accepts only runs that actually exist under this directory, to prevent other paths from being assembled. */
    private fun dirOf(runId: String): File? =
        File(root, runId).takeIf { ID_RE.matches(runId) && it.isDirectory }

    /** Delete screen-reading frames from all run records, keeping events and summaries (used when "Save operation screenshots" is off). */
    fun clearScreens() {
        clearSizes(root)
        runDirs().forEach { File(it, "screens").deleteRecursively() }
        clearSizes(root)
        externalDir()?.let { external ->
            val ext = File(external, "runs")
            clearSizes(ext)
            dirsIn(ext).forEach { File(it, "screens").deleteRecursively() }
            clearSizes(ext)
        }
    }

    private fun runDirs(): List<File> = dirsIn(root)

    private fun dirsIn(parent: File): List<File> =
        parent.listFiles { f -> f.isDirectory && ID_RE.matches(f.name) }.orEmpty().sortedBy { it.name }

    /** Run start time: taken from the timestamp in the directory name (local time, same naming as [open]); falls back to the directory time if unparseable. */
    private fun startedAt(dir: File): Long =
        runCatching { SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(dir.name.takeWhole(15))?.time }.getOrNull() ?: dir.lastModified()

    /** [dirs] oldest to newest: first delete those neither within [keepDays] days nor among the latest [keep] runs; then, if the rest exceed [maxBytes], delete from the oldest. Runs still being written are not deleted. */
    private fun prune(parent: File, dirs: List<File>) {
        val state = stateOf(parent)
        val running = synchronized(state.live) { state.live.toSet() }
        val cutoff = clock() - keepDays * DAY_MS
        val recent = dirs.takeLast(keep).toSet()
        val (kept, expired) = dirs.partition { it.name in running || it in recent || startedAt(it) >= cutoff }
        expired.forEach { it.deleteRecursively() }
        val keptNames = kept.mapTo(HashSet()) { it.name }
        val measured = synchronized(state.sizes) {
            state.sizes.keys.retainAll(keptNames)
            kept.associateWith { d -> if (d.name in running) DirQuota.sizeOf(d) else state.sizes.getOrPut(d.name) { DirQuota.sizeOf(d) } }
        }
        val over = measured.values.sum() - maxBytes
        if (over <= 0) return
        val evictable = kept.filter { it.name !in running }
        DirQuota.evict(evictable, measured, over)
        synchronized(state.sizes) { evictable.filterNot(File::exists).forEach { state.sizes.remove(it.name) } }
    }

    companion object {
        internal const val RUN_JSON = "run.json"
        internal const val EVENTS = "events.jsonl"
        private val USAGE_FIELDS = mapOf(
            "task_started" to setOf("model"),
            "model_reply" to setOf("step", "model", "role", "tool", "inputTokens", "cachedTokens",
                "outputTokens", "repliedAtMs", "latencyMs", "retryWaitMs"),
            "compressed" to setOf("foldedSteps"),
            "model_calls" to setOf("calls", "httpCalls", "unreported", "httpUnreported", "inputTokens", "cachedTokens", "outputTokens"),
            "task_ended" to setOf("outcome", "kind"),
        )
        /** Keep all run records for at least this many days. */
        const val KEEP_DAYS = 7
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
        private val ID_RE = Regex("""\d{8}-\d{6}-[a-z0-9]{6}""")

        internal fun screenPath(id: Int) = "screens/%04d.jpg".format(Locale.US, id)
    }
}

/**
 * The record of one run; [close] it when the task ends.
 * Both writing to disk and compressing frames happen on one dedicated thread; [event]/[screen] only enqueue and never block the Agent loop; the metrics ([RunMetrics]) are also written and computed as it goes on this thread,
 * and once the last event is written they are handed to [finished] (only for runs that actually started);
 * when more than [MAX_PENDING_FRAMES] frames pile up, the oldest are dropped. [close] waits for the queue to be written out (at most [CLOSE_WAIT_MS]).
 */
class RunHandle internal constructor(
    val runId: String,
    private val dir: File,
    private var summary: RunSummary,
    private val encode: (ByteArray) -> ByteArray?,
    private val finished: (RunMetrics) -> Unit = {},
    private val drained: () -> Unit = {},
) : RunSink, Closeable {
    private val lock = Object()
    private val events = ArrayDeque<RunEvent>()
    private val frames = ArrayDeque<Pair<Int, ByteArray>>()
    private var closing = false
    private var sinceSummary = 0
    private val metrics = RunMetrics.Builder(runId)
    private val writer = Thread(::drain, "mika-run-$runId").apply { isDaemon = true }

    init {
        writeSummary()
        writer.start()
    }

    override fun event(e: RunEvent) {
        synchronized(lock) {
            if (closing) return
            events.addLast(e)
            lock.notifyAll()
        }
    }

    override fun media(mediaId: Int, png: ByteArray) {
        synchronized(lock) {
            if (closing) return
            if (frames.size >= MAX_PENDING_FRAMES) frames.removeFirst()
            frames.addLast(mediaId to png)
            lock.notifyAll()
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closing) return
            closing = true
            lock.notifyAll()
        }
        writer.join(CLOSE_WAIT_MS)
    }

    private fun drain() {
        while (true) {
            var batch: List<RunEvent> = emptyList()
            var frame: Pair<Int, ByteArray>? = null
            var done = false
            synchronized(lock) {
                while (events.isEmpty() && frames.isEmpty() && !closing) lock.wait()
                if (events.isEmpty() && frames.isEmpty()) {
                    writeSummary()
                    done = true
                } else {
                    batch = events.toList().also { events.clear() }
                    // Events take priority; frames go one at a time, checking back in between for new events
                    frame = if (batch.isEmpty()) frames.removeFirstOrNull() else null
                }
            }
            if (done) {
                // Metrics are built outside the lock: they go to a different file and do not hold up other threads
                metrics.build()?.let { m -> safely("metrics") { finished(m) } }
                safely("drained") { drained() }
                return
            }
            batch.forEach(::write)
            frame?.let { (id, png) -> writeFrame(id, png) }
        }
    }

    private fun write(e: RunEvent) {
        // Fold into the summary before appending, so the outcome reaches run.json even if the append fails
        summary = summary.with(e)
        metrics.add(e)
        safely("event") { File(dir, RunRecordStore.EVENTS).appendText(RunEvent.encode(e) + "\n") }
        sinceSummary += 1
        // Refresh the summary periodically so that run.json holds approximate step counts and usage if the process is killed
        if (e is RunEvent.TaskEnded || sinceSummary >= SUMMARY_EVERY) writeSummary()
    }

    private fun writeFrame(id: Int, png: ByteArray) {
        val jpg = safely("screen") { encode(png) } ?: return
        safely("screen") {
            val f = File(dir, RunRecordStore.screenPath(id))
            f.parentFile?.mkdirs()
            f.writeBytes(jpg)
        }
    }

    private fun writeSummary() {
        sinceSummary = 0
        safely("summary") {
            val text = RunEvent.json.encodeToString(RunSummary.serializer(), summary)
            if (!AtomicFiles.write(File(dir, RunRecordStore.RUN_JSON), text, durable = false, move = AtomicFiles.Move.Rename)) error("rename failed")
        }
    }

    private inline fun <T> safely(what: String, block: () -> T): T? = try {
        block()
    } catch (e: Throwable) {
        runCatching { MikaLog.w(TAG, "could not write run $what", e) }
        null
    }

    internal companion object {
        const val MAX_PENDING_FRAMES = 4
        const val SUMMARY_EVERY = 10
        const val CLOSE_WAIT_MS = 10_000L
    }
}

/** Reads only the dimensions first, decodes with power-of-two downsampling, then scales to width ≤ 720 at JPEG quality 70. */
private fun toJpeg(png: ByteArray): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(png, 0, png.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= MAX_WIDTH) sample *= 2
    val src = BitmapFactory.decodeByteArray(png, 0, png.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val scaled = if (src.width <= MAX_WIDTH) src
    else Bitmap.createScaledBitmap(src, MAX_WIDTH, (src.height.toLong() * MAX_WIDTH / src.width).toInt().coerceAtLeast(1), true)
    return try {
        ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
    } finally {
        if (scaled !== src) scaled.recycle()
        src.recycle()
    }
}
