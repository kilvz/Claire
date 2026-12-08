package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.OutputLimit

/**
 * A few thresholds on a model's context window. All are counted over the **entire request** (system prompt + tool
 * definitions + messages, the same measure as the input tokens a provider reports); fixed overhead is not subtracted
 * here, it is accounted for exactly once on the measuring side ([UsageMeter]). Trigger points are computed in one
 * place only: [of].
 *
 *- [usable]: The window deducts the reservation for output. The reservation is the upper limit of the response in the request ([OutputLimit.of]: the upper limit or default value specified in the model data,
 *Cap [OutputLimit.CAP], the small window is a quarter of the window), the input is pressed within [usable], and the upper limit of the reply does not exceed the window。
 *- [margin]: The margin between the trigger point and [usable] (up to [MARGIN_TOKENS], the small window is a quarter of [usable]); it is also the hysteresis after compression,
 *After pressing, it will be at least this long before pressing again, and you won’t press every step.。
 *- [trigger]: The current request will be compressed once if it exceeds the limit. No lower than [MIN_TRIGGER_SHARE] of the window, no higher than [usable]。
 *- [target]: One compression should compress the entire request below it ([AFTER_COMPACTION] of [usable], and at least one [margin] lower than the trigger point)。
 */
class ContextLimits private constructor(
    val window: Int, val usable: Int, val trigger: Int, val margin: Int, val target: Int,
    val minTrigger: Int,
) {
    companion object {
        /**The upper limit of the margin left between the trigger point and the available window.*/
        const val MARGIN_TOKENS = 13_000
        /** A single compaction must bring the request below this fraction of the usable window. */
        const val AFTER_COMPACTION = 0.5
        /** Lower bound of the trigger point (as a share of the window): even if another trigger point is given, it will not be so low that compaction happens right at the start. */
        const val MIN_TRIGGER_SHARE = 0.5

        /**
         *[window]: Model context length. [triggerOverride]: The trigger point given separately by the model (the token of the entire request); limited to the lower limit and [usable]。
         *[maxOutput]: The upper limit of response specified in the model data ([com.wangzan101.mika.core.model.Capabilities.maxOutputTokens]), null if not known。
         */
        fun of(window: Int, triggerOverride: Int? = null, maxOutput: Int? = null): ContextLimits {
            val w = window.coerceAtLeast(0)
            val usable = if (w == 0) 0 else w - OutputLimit.of(w, maxOutput)
            val margin = minOf(MARGIN_TOKENS, usable / 4)
            val floor = minOf((w * MIN_TRIGGER_SHARE).toInt(), usable)
            val trigger = (triggerOverride ?: (usable - margin)).coerceIn(floor, usable)
            val target = minOf((usable * AFTER_COMPACTION).toInt(), trigger - margin).coerceAtLeast(0)
            return ContextLimits(w, usable, trigger, margin, target, floor)
        }
    }
}
