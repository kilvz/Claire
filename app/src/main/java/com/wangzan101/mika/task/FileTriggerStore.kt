package com.wangzan101.mika.task

import com.wangzan101.mika.core.trigger.ConditionNotify
import com.wangzan101.mika.core.trigger.ExecutionWindow
import com.wangzan101.mika.core.trigger.MemoryTriggerStore
import com.wangzan101.mika.core.trigger.normalizedCallNumber
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerEdit
import com.wangzan101.mika.core.trigger.rescheduleEdit
import com.wangzan101.mika.core.trigger.TriggerSnapshot
import com.wangzan101.mika.core.trigger.TriggerSource
import com.wangzan101.mika.core.trigger.TriggerStore
import com.wangzan101.mika.core.trigger.TriggerWindow
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.core.trigger.normalizedCalendarTimes
import com.wangzan101.mika.core.trigger.isValidExecutionWindow
import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Extended schedule state is persisted separately; older versions can still read the primary file, and multiple calendar times degrade to the first one. */
@Serializable
private data class ConditionPlanState(
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    val cooldownMs: Long? = null,
    val lastValue: String? = null,
    val baselineValue: String? = null,
    val baselineAtMs: Long? = null,
    val lastFiredAtMs: Long? = null,
    val calendarTimes: List<String> = emptyList(),
    val source: TriggerSource = TriggerSource.Model,
    val executionWindowZone: String? = null,
    val executionWindows: List<ExecutionWindow> = emptyList(),
    val preauthorizedCallNumber: String? = null,
    /**Plan for arranging data sources of mini-applications (Design Draft §9.1): Mini-applications and data sources; the old version does not recognize these two keys and can only be placed here.*/
    val miniappId: String? = null,
    val miniappFeed: String? = null,
    /** Channel that created the plan; the old version doesn't recognize it, so it can only be placed here. */
    val channelPeer: com.wangzan101.mika.core.run.ChannelPeer? = null,
    /** Whether the local clock time and custom execution window time zones follow the device; old files lack these two keys, read as null, and are settled on the first time zone change. */
    val followsDevice: Boolean? = null,
    val executionWindowFollowsDevice: Boolean? = null,
    val calendarNotBeforeMs: Long? = null,
)

@Serializable
private data class ConditionPlanSnapshot(
    val states: Map<String, ConditionPlanState> = emptyMap(),
    val primaryHash: String? = null,
    val previous: ConditionPlanVersion? = null,
) {
    fun forPrimary(hash: String): Map<String, ConditionPlanState> = when {
        primaryHash == null || primaryHash == hash -> states
        previous?.primaryHash == hash -> previous.states
        else -> emptyMap()
    }
}

@Serializable
private data class ConditionPlanVersion(val primaryHash: String, val states: Map<String, ConditionPlanState>)

private val CONDITION_JSON = Json { ignoreUnknownKeys = true }

private fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

private fun TriggerDefinition.conditionState() = ConditionPlanState(
    notifyWhen, cooldownMs, lastValue, baselineValue, baselineAtMs, lastFiredAtMs, calendarTimes, source,
    executionWindowZone, executionWindows, preauthorizedCallNumber, miniappId, miniappFeed, channelPeer,
    followsDevice, executionWindowFollowsDevice, calendarNotBeforeMs,
)

private fun TriggerSnapshot.conditionStates(): Map<String, ConditionPlanState> =
    triggers.associate { it.id to it.conditionState() }

/** The primary file keeps the legacy schema; new fields may only go into the sidecar. */
private fun TriggerDefinition.legacy() = copy(
    notifyWhen = ConditionNotify.BecomesMet,
    cooldownMs = null,
    lastValue = null,
    baselineValue = null,
    baselineAtMs = null,
    lastFiredAtMs = null,
    calendarTimes = emptyList(),
    source = TriggerSource.Model,
    executionWindowZone = null,
    executionWindows = emptyList(),
    preauthorizedCallNumber = null,
    miniappId = null,
    miniappFeed = null,
    channelPeer = null,
    followsDevice = null,
    executionWindowFollowsDevice = null,
    calendarNotBeforeMs = null,
)

private fun TriggerDefinition.withConditionState(state: ConditionPlanState?): TriggerDefinition {
    if (state == null) return this
    // If an older version changed the first calendar time, or the extended list is corrupted, keep the primary file so the sidecar cannot corrupt the whole plan.
    val times = state.calendarTimes.takeIf { it.firstOrNull() == calendarTime &&
        runCatching { normalizedCalendarTimes(it) == it }.getOrDefault(false) }.orEmpty()
    val executionZone = state.executionWindowZone.takeIf { zone ->
        state.executionWindows.isNotEmpty() && state.executionWindows.all(::isValidExecutionWindow) &&
            runCatching { java.time.ZoneId.of(zone) }.isSuccess
    }
    val plan = copy(
        source = state.source,
        calendarTimes = times,
        executionWindowZone = executionZone,
        executionWindows = if (executionZone == null) emptyList() else state.executionWindows,
        // Only the canonical form counts; anything else (hand-edited or corrupt) is treated as not preauthorized, so confirmation is still required.
        preauthorizedCallNumber = state.preauthorizedCallNumber?.let(::normalizedCallNumber),
        //It counts both together: if only half of it (hand-modified, damaged) is left, treat it as a normal plan, and don’t let it be restricted to a certain small application.
        miniappId = state.miniappId?.takeIf { state.miniappFeed != null },
        miniappFeed = state.miniappFeed?.takeIf { state.miniappId != null },
        channelPeer = state.channelPeer,
        followsDevice = state.followsDevice,
        executionWindowFollowsDevice = state.executionWindowFollowsDevice,
        calendarNotBeforeMs = state.calendarNotBeforeMs?.takeIf { calendarTime != null && it in 0..nextAtMs },
    )
    if (conditionGoal == null) return plan
    return plan.copy(
        notifyWhen = state.notifyWhen,
        cooldownMs = state.cooldownMs?.takeIf { it > 0 },
        lastValue = state.lastValue,
        baselineValue = state.baselineValue,
        baselineAtMs = state.baselineAtMs,
        lastFiredAtMs = state.lastFiredAtMs,
    )
}

/**
 * Triggers and the window ledger are atomically replaced in the same file; a claimed window is only handed to the dispatcher once it has been persisted.
 * Extended state lives in a sidecar, with the state of the same commit selected by the primary file's contents, while the primary file keeps the legacy format.
 */
class FileTriggerStore(
    private val file: File,
    private val conditionFile: File = File(file.parentFile, file.name + ".conditions"),
) : TriggerStore {
    private data class Committed(val primaryHash: String?, val snapshot: TriggerSnapshot)

    private var committed = load()
    private var memory = MemoryTriggerStore(committed.snapshot)

    @Synchronized override fun upsert(trigger: TriggerDefinition) { memory.upsert(trigger); save() }
    @Synchronized fun edit(id: String, edit: TriggerEdit): TriggerDefinition? =
        memory.edit(id, edit)?.also { save() }
    @Synchronized fun reschedule(id: String, nextAtMs: Long) {
        val trigger = memory.get(id) ?: return
        // Like form editing, invalidate old window checks still in progress without affecting actions already dispatched.
        edit(id, trigger.rescheduleEdit(nextAtMs))
    }
    @Synchronized override fun remove(id: String) { memory.remove(id); save() }
    @Synchronized override fun get(id: String) = memory.get(id)
    @Synchronized override fun all() = memory.all()
    @Synchronized override fun windows() = memory.windows()
    @Synchronized override fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean): List<TriggerWindow> =
        memory.claimDue(nowMs, eligible).also { if (it.isNotEmpty()) save() }
    @Synchronized override fun claimNow(id: String, nowMs: Long): TriggerWindow? =
        memory.claimNow(id, nowMs)?.also { save() }
    @Synchronized override fun mark(key: String, state: TriggerWindowState, reason: String?): Boolean =
        memory.mark(key, state, reason).also { if (it) save() }
    @Synchronized override fun retireDeliveredOneShots() { memory.retireDeliveredOneShots(); save() }

    private fun load(): Committed {
        val empty = Committed(null, TriggerSnapshot(emptyList(), emptyList()))
        if (!file.isFile) return empty
        val bytes: ByteArray
        val snapshot: TriggerSnapshot
        try {
            bytes = file.readBytes()
            snapshot = Json.decodeFromString<TriggerSnapshot>(bytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            AtomicFiles.quarantine(file, AtomicFiles.Quarantine.CopyCorrupt)
            return empty
        }
        val hash = bytes.sha256()
        val states = readConditionSnapshot().forPrimary(hash)
        return Committed(hash, snapshot.copy(
            triggers = snapshot.triggers.map { it.withConditionState(states[it.id]) },
        ))
    }

    private fun readConditionSnapshot(): ConditionPlanSnapshot {
        if (!conditionFile.isFile) return ConditionPlanSnapshot()
        return runCatching {
            CONDITION_JSON.decodeFromString<ConditionPlanSnapshot>(conditionFile.readText())
        }.getOrElse {
            AtomicFiles.quarantine(conditionFile, AtomicFiles.Quarantine.CopyCorrupt)
            ConditionPlanSnapshot()
        }
    }

    private fun save() {
        val snapshot = memory.snapshot()
        try {
            val bytes = Json.encodeToString(snapshot.copy(triggers = snapshot.triggers.map { it.legacy() }))
                .toByteArray(Charsets.UTF_8)
            val hash = bytes.sha256()
            val previous = committed.primaryHash?.takeIf { it != hash }
                ?.let { ConditionPlanVersion(it, committed.snapshot.conditionStates()) }
            val state = ConditionPlanSnapshot(snapshot.conditionStates(), hash, previous)
            // Publish both versions before switching the primary. For identical primary contents,
            // the sidecar replacement itself commits edits to the extension fields.
            writeAtomic(conditionFile, CONDITION_JSON.encodeToString(state).toByteArray(Charsets.UTF_8))
            if (committed.primaryHash != hash) writeAtomic(file, bytes)
            committed = Committed(hash, snapshot)
        } catch (e: Exception) {
            memory = MemoryTriggerStore(committed.snapshot)
            throw e
        }
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        AtomicFiles.write(target, bytes, durable = true, move = AtomicFiles.Move.Atomic)
    }
}
