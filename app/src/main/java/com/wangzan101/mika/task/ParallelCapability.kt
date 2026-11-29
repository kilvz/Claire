package com.wangzan101.mika.task

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr

/** How many tasks can use the phone at the same time right now (phone seats); [reason] explains why only one is possible (shown in settings), null when there is no limit. */
data class ParallelLimit(val max: Int, val reason: String?)

/**
 * Cap on total tasks: a wide constant that only prevents opening too many at once; the number of tasks using the phone at the same time is limited separately by phone seats ([ParallelCapability]).
 * Low-RAM devices are held tighter.
 */
object TaskCapacity {
    const val TOTAL = 4
    const val LOW_RAM = 2

    fun max(lowRam: Boolean): Int = if (lowRam) LOW_RAM else TOTAL
}

/**
 * Decide the phone seat count (tasks using the phone at the same time) from device capability: each virtual display needs its own focus (Android 14+); low-RAM devices get just one;
 * otherwise the user's cap, clamped to 1–3.
 */
object ParallelCapability {
    const val MIN_SDK = 34
    const val DEFAULT_MAX = 2
    private const val MAX = 3

    fun detect(sdk: Int, lowRam: Boolean, userMax: Int): ParallelLimit = when {
        sdk < MIN_SDK -> ParallelLimit(1, tr(R.string.parallel_needs_14))
        lowRam -> ParallelLimit(1, tr(R.string.parallel_low_ram))
        else -> ParallelLimit(userMax.coerceIn(1, MAX), null)
    }
}
