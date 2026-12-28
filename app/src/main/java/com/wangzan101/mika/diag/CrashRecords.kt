package com.wangzan101.mika.diag

import com.wangzan101.mika.core.model.takeWhole
import java.io.File
import java.time.Instant

/**
 *Crash record under `files/crash/`: One file crashes `<time in milliseconds>-<category>.txt` at a time, leaving at most [MAX_FILES]。
 *There are two sources: exceptions not caught in the process (the global handler is written on the spot), and the last time the process exited recorded by the system (ANR, native crash, low memory). Kill,
 * Supplementary recording at startup; [importExits] is recorded according to time. The same exit is only recorded once.)。
 *The same record is also used to count "continuous crashes in a short period of time" ([inCrashLoop]): when a continuous crash occurs, the background does not automatically pull up channels and active abilities.。
 */
class CrashRecords(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {

    enum class Kind(val id: String, val countsAsLoop: Boolean) {
        Crash("crash", true),
        Anr("anr", true),
        Native("native", true),
        /** The system memory was tight and was killed: it was not Claire's own fault, it was just recorded, not a continuous crash.*/
        LowMemory("lowmemory", false),
    }

    data class Entry(val atMs: Long, val kind: Kind, val process: String, val headline: String, val file: File)

    /** A process exit recorded by the system (only the categories that need to be recorded); [trace] reads the thread stack of the ANR at that time.*/
    data class Exit(val atMs: Long, val kind: Kind, val process: String, val description: String, val details: String, val trace: () -> String? = { null })

    fun record(kind: Kind, atMs: Long, process: String, headline: String, body: String): File? = runCatching {
        dir.mkdirs()
        var f = File(dir, "$atMs-${kind.id}.txt")
        if (f.exists()) f = File(dir, "$atMs-${kind.id}-${System.nanoTime() % 1000}.txt")
        f.writeText(
            "kind: ${kind.id}\nprocess: $process\nat: ${Instant.ofEpochMilli(atMs)}\nheadline: ${headline.lineSequence().firstOrNull().orEmpty().takeWhole(MAX_HEADLINE)}\n\n$body",
        )
        prune()
        f
    }.getOrNull()

    /** Uncaught exception: The class name and message (plus the innermost reason) are used as a line title, and the entire stack is used as the body.*/
    fun recordUncaught(thread: Thread, error: Throwable, process: String): File? =
        record(Kind.Crash, clock(), process, headline(error), "thread: ${thread.name}\n\n${error.stackTraceToString()}")

    /** New first.*/
    fun list(): List<Entry> = files().mapNotNull(::parse).sortedByDescending { it.atMs }

    /** There have been [LOOP_THRESHOLD] crashes with errors recently in [LOOP_WINDOW_MS].*/
    fun inCrashLoop(): Boolean {
        val now = clock()
        return list().count { it.kind.countsAsLoop && now - it.atMs in 0..LOOP_WINDOW_MS } >= LOOP_THRESHOLD
    }

    /** Exit and fill up the record recorded by the system: only the time after the last fill-in is recorded, and the time is pushed forward after the fill-in. Returned and made a few new notes.*/
    fun importExits(exits: List<Exit>): Int {
        if (exits.isEmpty()) return 0
        val mark = File(dir, SEEN_FILE)
        val seen = runCatching { mark.readText().trim().toLong() }.getOrDefault(0L)
        val fresh = exits.filter { it.atMs > seen }.sortedBy { it.atMs }
        fresh.forEach { e ->
            val trace = runCatching { e.trace() }.getOrNull()
            record(e.kind, e.atMs, e.process, e.description.ifBlank { e.kind.id }, e.details + (trace?.let { "\n\n$it" }.orEmpty()))
        }
        runCatching {
            dir.mkdirs()
            mark.writeText(maxOf(seen, exits.maxOf { it.atMs }).toString())
        }
        return fresh.size
    }

    private fun files(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty().toList()

    private fun prune() {
        files().sortedByDescending { it.name.substringBefore('-').toLongOrNull() ?: 0L }.drop(MAX_FILES).forEach { it.delete() }
    }

    private fun parse(f: File): Entry? = runCatching {
        val at = f.name.substringBefore('-').toLong()
        val kindId = f.name.removeSuffix(".txt").split('-').getOrNull(1)
        val kind = Kind.entries.firstOrNull { it.id == kindId } ?: return null
        val head = f.bufferedReader().useLines { lines -> lines.take(5).toList() }
        fun field(name: String) = head.firstOrNull { it.startsWith("$name: ") }?.substringAfter(": ").orEmpty()
        Entry(at, kind, field("process"), field("headline"), f)
    }.getOrNull()

    companion object {
        const val MAX_FILES = 20
        const val LOOP_WINDOW_MS = 10 * 60_000L
        const val LOOP_THRESHOLD = 3
        private const val MAX_HEADLINE = 300
        private const val SEEN_FILE = "exits-seen"

        fun headline(error: Throwable): String {
            val root = generateSequence(error) { it.cause.takeIf { c -> c !== it } }.take(20).last()
            fun one(t: Throwable) = t.javaClass.name + (t.message?.lineSequence()?.firstOrNull()?.let { ": $it" }.orEmpty())
            return one(error) + if (root !== error) " (caused by ${one(root)})" else ""
        }
    }
}
