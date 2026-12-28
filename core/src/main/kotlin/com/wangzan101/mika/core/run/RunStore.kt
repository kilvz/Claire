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
     * 存一条记录。所有实现都守「接手」约定(写法统一用 [putTakingOver]):新登记的定时运行(账本里还没有这个编号、带 triggerWindowKey)
     * 在同一次写入里替下同一时段还没开始过的记录([neverStartedScheduled]),即派发前留下的交接记录、重启前排着队的旧运行。
     * 两件事一起落盘:中途被杀,账本里要么还是旧的那条(恢复时按排队重派),要么已是新运行,不会一条都没有。
     */
    fun save(record: StoredRun)
    fun get(id: RunId): StoredRun?
    fun all(): List<StoredRun>

    /**
     * 进程重启或任务服务销毁时逐个标记中断，不能静默把工具调用再跑一遍。[live] 里是此刻还在跑的运行,不动它们。
     * 还没开始执行的定时运行([neverStartedScheduled])也不动:它什么都没做过,交给定时一侧按原时段重新派发或交代「未能启动」。
     * 两个时机(重启善后、任务服务销毁)都经这里,规则只写这一处。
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
 * 定时任务这一次只是排上了队、还一次都没开始执行,进程就在它开始之前被回收或重启了。
 * 它什么都没做过:重启时不算「中断」,不提示结果待确认,由定时一侧按原来的时段重新派发。
 */
val StoredRun.neverStartedScheduled: Boolean
    get() = phase == RunPhase.Queued && triggerWindowKey != null

/**
 * [RunStore.save] 的接手约定:[record] 是新登记的定时运行时,先去掉同一时段还没开始过的记录,再放进 [record]。
 * 被替下的记录什么都没做过、也没有回复,留着只占账本,所以直接去掉。各实现在自己的一次写入里调用它。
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
