package com.wangzan101.mika.diag

/**
 * Cold start measurement: record the time of each step on the main thread in [com.wangzan101.mika.MikaApp.onCreate], and leave a [StartupReport] at the end
 * for diagnostics (total time and the slowest steps). Measure only, don't change: which step should move to the background is decided once we have real-device data.
 *
 * [nanoTime] is the clock used for timing; tests swap in a controllable one.
 */
class StartupTimer(private val nanoTime: () -> Long = System::nanoTime) {
    private val began = nanoTime()
    private val steps = mutableListOf<StartupReport.Step>()

    /** Measure one step; on error still record the time, then rethrow. */
    fun <T> step(name: String, block: () -> T): T {
        val start = nanoTime()
        try {
            return block()
        } finally {
            steps += StartupReport.Step(name, (nanoTime() - start) / 1_000_000)
        }
    }

    /** Finish: [sinceProcessStartMs] is the time from process start until now (null if unavailable). */
    fun finish(sinceProcessStartMs: Long? = null): StartupReport =
        StartupReport((nanoTime() - began) / 1_000_000, sinceProcessStartMs, steps.toList())
}

/** One cold start: total onCreate time, time from process start to the end of onCreate, and the steps in order. */
data class StartupReport(val onCreateMs: Long, val sinceProcessStartMs: Long?, val steps: List<Step>) {
    data class Step(val name: String, val ms: Long)

    /** The slowest [n] steps, slowest first. */
    fun slowest(n: Int = SLOWEST): List<Step> = steps.sortedByDescending { it.ms }.take(n)

    /** One-line summary (for logs). */
    fun summary(): String = "cold start: onCreate ${onCreateMs} ms" +
        (sinceProcessStartMs?.let { ", since process start $it ms" } ?: "") +
        "; slowest: " + slowest().joinToString { "${it.name} ${it.ms} ms" }

    companion object {
        const val SLOWEST = 5

        /** The one for this process; null until onCreate has finished. */
        @Volatile var last: StartupReport? = null
    }
}
