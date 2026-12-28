package com.wangzan101.mika.core.agent

/** Experimental switches, all off by default. Promoted speedups (tiered screen reading, continuous operation, on-demand image viewing, experience replay, large/small model division of labor, element table) are always on and not here. */
data class SpeedFlags(
    /** Open pages directly (web link deep links). */
    val deepLinks: Boolean = false,
) {
    private fun on(): Map<String, Boolean> = mapOf("deepLinks" to deepLinks)

    /** Names of the enabled flags joined by commas in alphabetical order; "none" when all are off. [parse] can read it back. */
    fun describe(): String = on().filterValues { it }.keys.sorted().joinToString(",").ifEmpty { NONE }

    companion object {
        private const val NONE = "none"
        val OFF = SpeedFlags()
        private val KEYS = OFF.on().keys
        /** Flags that were promoted or removed: stored settings and evaluation parameters may still contain them, so they are skipped when read. */
        private val RETIRED = setOf(
            "cacheFriendlyPrune", "parallelTasks", "structuredCompaction",
            "inlineScreen", "batchSteps", "replay", "lightSteps", "adaptiveVision", "tablesAtBirth",
        )

        /** "none" (or empty) = all off; otherwise comma-separated `key=on|off`, or just the key name (= on). An unknown key or value throws [IllegalArgumentException]. */
        fun parse(spec: String): SpeedFlags {
            val s = spec.trim()
            if (s.isEmpty() || s == NONE) return OFF
            val set = mutableMapOf<String, Boolean>()
            for (item in s.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                val key = item.substringBefore('=').trim()
                val value = if ('=' in item) item.substringAfter('=').trim() else "on"
                if (key in RETIRED) continue
                require(key in KEYS) { "unknown speed flag: $key" }
                set[key] = when (value) {
                    "on" -> true
                    "off" -> false
                    else -> throw IllegalArgumentException("speed flag $key must be on or off, got $value")
                }
            }
            return SpeedFlags(deepLinks = set["deepLinks"] ?: false)
        }
    }
}
