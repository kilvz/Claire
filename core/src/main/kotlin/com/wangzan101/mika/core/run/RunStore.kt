package com.wangzan101.mika.core.run

/** Minimal persisted record of a run's state. After an interruption a run is only reported and allowed to be re-run, never resumed from the middle of the screen. */
data class StoredRun(
    val id: RunId,
    val threadId: String,
    val goal: String,
    val phase: RunPhase,
    val reply: String? = null,
    val deliveryId: String? = null,
    val roundInProgress: Boolean = false,
    val triggerWindowKey: String? = null,
    val runSucceeded: Boolean? = null,
    /** Reply address and inbound id for a non-local task; when an old record lacks them it is still restored as a local task. */
    val channelPeer: ChannelPeer? = null,
    val channelMessageId: String? = null,
    /** The user's own words shown to people and recorded in the conversation; for a condition-check run [goal] is the generated check goal, while this stores the original condition text the user wrote. */
    val userText: String? = null,
    /** The id of the persisted queue entry; on recovery it is used to prevent a run that is already registered from being enqueued and executed again. */
    val followUpId: String? = null,
    /** The id of the detailed run record; after a process interruption it is only read to produce an account, never to replay tool calls. */
    val recordId: String? = null,
    /**
     *The persistence generation of this conversation when the run was created (enqueued) (see the epoch of the app module ConversationStore)。
     *Once the conversation is deleted, the generation number is increased by one. Check it when finishing and restoring the write-back: the deleted conversation will no longer be written back in the round of writing after the expiration date.。
     *Old records do not have this item and are treated as 0 (conversations that have never been deleted are also 0)。
     */
    val epoch: Long = 0,
)

interface RunStore {
    /**
     * Save a record. All implementations follow the "takeover" convention (always via [putTakingOver]): a newly registered scheduled run (not yet in the ledger, with a triggerWindowKey)
     * replaces, in the same write, records for the same window that never started ([neverStartedScheduled]) — i.e. handoff records left before dispatch, old runs queued before a restart.
     * Both land together: if killed midway, the ledger either still holds the old one (re-dispatched as queued on recovery) or already holds the new run — never neither.
     */
    fun save(record: StoredRun)
    fun get(id: RunId): StoredRun?
    fun all(): List<StoredRun>

    /**
     * On process restart or task service destruction, mark each as interrupted; tool calls must not be silently re-run. [live] holds runs still running right now — leave them alone.
     * Scheduled runs that never started ([neverStartedScheduled]) are left alone too: they did nothing, so the scheduling side re-dispatches them for the original window or reports "failed to start".
     * Both moments (restart cleanup, task service destruction) go through here; the rule lives in one place only.
     */
    fun interruptUnfinished(live: Set<RunId> = emptySet()): List<StoredRun> {
        val interrupted = all().filter {
            it.phase != RunPhase.Ended && it.phase != RunPhase.Interrupted && it.id !in live && !it.neverStartedScheduled
        }
        interrupted.forEach { save(it.copy(phase = RunPhase.Interrupted)) }
        return interrupted
    }
}

/**
 * This scheduled task was only queued and never started executing before the process was reclaimed or restarted.
 * It did nothing: on restart it is not counted as "interrupted", no pending-result prompt, and the scheduling side re-dispatches it for the original window.
 */
val StoredRun.neverStartedScheduled: Boolean
    get() = phase == RunPhase.Queued && triggerWindowKey != null

/**
 * Takeover convention for [RunStore.save]: when [record] is a newly registered scheduled run, first drop records for the same window that never started, then put [record] in.
 * The replaced record did nothing and has no reply; keeping it only clutters the ledger, so drop it. Each implementation calls this within its own single write.
 */
fun MutableMap<RunId, StoredRun>.putTakingOver(record: StoredRun) {
    val key = record.triggerWindowKey
    if (key != null && record.id !in this) values.removeAll { it.triggerWindowKey == key && it.neverStartedScheduled }
    this[record.id] = record
}

class MemoryRunStore : RunStore {
    private val records = linkedMapOf<RunId, StoredRun>()
    @Synchronized override fun save(record: StoredRun) { records.putTakingOver(record) }
    @Synchronized override fun get(id: RunId): StoredRun? = records[id]
    @Synchronized override fun all(): List<StoredRun> = records.values.toList()
}
