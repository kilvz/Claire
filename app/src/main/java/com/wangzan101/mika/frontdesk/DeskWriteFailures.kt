package com.wangzan101.mika.frontdesk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Write failure records for external entry points. Failures are keyed by (caller, conversation, runId); only the most recent 64 ids are kept, with no body text or exception details.
 *
 * Semantics:
 * - send waited for its own task to finish: a failed run is reported directly by [Write.failed], and the record with the same runId is cleared from the shared table.
 * - The task fails only after send's wait times out: the failure stays in the shared table. The next read takes any record for that conversation, or the next send takes the old run before starting a new
 *   run; whoever gets it first reports it. A reader that finds a failure rejects, no longer treating a turn whose conversation was not saved as saved successfully.
 * - Before a new send for the same conversation starts, it takes the old failure and rejects, so an old failure does not surface in read only after the new conversation succeeded.
 */
internal class DeskWriteFailures {
    private data class Failure(val caller: String, val conversation: String, val run: String)
    private val failures = MutableStateFlow<List<Failure>>(emptyList())

    /** One write task: [job] is awaited for completion, [failed] is its own failure flag (unaffected by the shared table being taken first by another caller). */
    class Write internal constructor(val job: Job, private val failedFlag: AtomicBoolean) {
        val failed: Boolean get() = failedFlag.get()
    }

    fun launch(scope: CoroutineScope, caller: String, conversation: String, run: String, block: suspend () -> Unit): Write {
        val failed = AtomicBoolean(false)
        val job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.set(true)
                failures.update { (it + Failure(caller, conversation, run)).takeLast(64) }
            }
        }
        return Write(job, failed)
    }

    /** Take one failure record; when [run] is null, take any record of that caller in that conversation (in record order). */
    fun take(caller: String, conversation: String, run: String? = null): Boolean {
        var taken = false
        failures.update { current ->
            val index = current.indexOfFirst {
                it.caller == caller && it.conversation == conversation && (run == null || it.run == run)
            }
            if (index < 0) {
                taken = false
                current
            } else {
                taken = true
                current - current[index]
            }
        }
        return taken
    }

    fun changes(caller: String, conversation: String) =
        failures.filter { list -> list.any { it.caller == caller && it.conversation == conversation } }.map { }
}
