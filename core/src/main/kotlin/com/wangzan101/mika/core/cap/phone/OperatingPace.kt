package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.screen.uistate.PlacePace
import kotlin.random.Random

/**
 * The "operating pace" in settings: whether to operate fast or human-like inside Apps. The gestures themselves (pause
 * before landing, hold duration, landing jitter, arcs) are human-like in all three tiers, see [GesturePacing].
 *
 * - [FAST] (default): No pauses between actions, typing once to write the full text, no upper limit on the number of screens; apps that limit browsing speed are preset to "like a person" in the per-app overlay and are still slowed down;
 *- [STANDARD]: Type one paragraph at a time, pausing for a short time between actions (about 0.5–1.2 seconds for the same screen, about 1–2 seconds for a new screen),
 *Apps that limit browsing speed (pause longer, read by the number of words, have an upper limit on the number of screens, and type more slowly);
 *- [HUMAN]: All apps use the slower one to pause and type; the upper limit on the number of screens is still only for apps that limit browsing speed.。
 *
 * The global tier and the per-app overrides ([AppPacePlan]) together decide each App's effective pacing.
 */
enum class OperatingPace {
    FAST, STANDARD, HUMAN;

    /** Pacing for step-by-step operation inside Apps during this task (as it looks without per-app overrides; with overrides see [AppPacePlan]). */
    fun appPacing(random: Random = Random.Default): AppPacing = when (this) {
        FAST -> AppPacing.Off
        STANDARD -> AppPacing.human(random)
        HUMAN -> AppPacing.human(random, limits = AppPacing.Limits.CAREFUL)
    }

    /** Which tempo Apps are operated at under this tier (dwelling and typing; see [AppTempo]). */
    val tempo: AppTempo
        get() = when (this) {
            FAST -> AppTempo.FAST
            STANDARD -> AppTempo.NORMAL
            HUMAN -> AppTempo.CAREFUL
        }

    /** Typing pacing inside an App whose App knowledge says [pace]. */
    fun typing(pace: PlacePace, random: Random = Random.Default): TypingPacing = when {
        this == FAST -> TypingPacing.Instant
        this == HUMAN || pace == PlacePace.CAREFUL -> TypingPacing.human(random, TypingPacing.Limits.CAREFUL)
        else -> TypingPacing.human(random)
    }

    /** Typing pacing inside an App running at [tempo] (fast writes at once, careful types slower). */
    fun typing(tempo: AppTempo, random: Random = Random.Default): TypingPacing = when (tempo) {
        AppTempo.FAST -> TypingPacing.Instant
        AppTempo.CAREFUL -> TypingPacing.human(random, TypingPacing.Limits.CAREFUL)
        AppTempo.NORMAL -> TypingPacing.human(random)
    }

    /** Typing pacing inside Apps under this tier (fast writes at once, human/careful is slower; used for the tier after per-app overrides). */
    fun typing(random: Random = Random.Default): TypingPacing = typing(tempo, random)

    companion object {
        val DEFAULT = FAST

        /** The stored name (case-insensitive); null when unrecognized. */
        fun parse(value: String?): OperatingPace? = entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}
