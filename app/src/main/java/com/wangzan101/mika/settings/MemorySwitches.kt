package com.wangzan101.mika.settings

/**
 * Whether memory and learning are on for a run. There is no user-facing switch: memory is always used and always recorded, skills and App knowledge are always learned, task summaries are always recorded,
 * what Claire summarizes itself is not accepted; only guest mode and evaluation turn them off per run (see `RunPrepStages`).
 * Previously saved `memory_settings.json` is no longer read; anything turned off is treated as on.
 */
data class MemorySwitches(
    /** Off = no retrieval, no injection, no extraction, no memory tools offered. */
    val useMemory: Boolean = true,
    /** Automatically organize memories from the user's own words after a task ends. */
    val autoRemember: Boolean = true,
    /** Learn skills and App knowledge from completed tasks. */
    val learnSkills: Boolean = true,
    /** Record a cross-conversation summary when a task ends, for retrieval by similar tasks next time; off means neither recording nor offering retrieval tools. */
    val rememberTasks: Boolean = true,
) {
    val taskMemoryEnabled: Boolean get() = useMemory && rememberTasks
}
