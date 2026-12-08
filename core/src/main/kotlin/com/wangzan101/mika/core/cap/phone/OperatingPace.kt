package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.screen.uistate.PlacePace
import kotlin.random.Random

/**
 * The "operating pace" in settings: whether to operate fast or human-like inside Apps. The gestures themselves (pause
 * before landing, hold duration, landing jitter, arcs) are human-like in all three tiers, see [GesturePacing].
 *
 * - [FAST](默认):动作之间不另停、打字一次写入全文、不设屏数上限;限制浏览快慢的 App 在按应用覆盖里预置为「像人」,照旧放慢;
 * - [STANDARD]:打字一段一段打出来,动作之间停一小会儿(同一屏约 0.5–1.2 秒、新的一屏约 1–2 秒),
 *   限制浏览快慢的 App 按慢的那一套(停得更久、按字数读、屏数有上限、打字更慢);
 * - [HUMAN]:所有 App 都按慢的那一套停留和打字;屏数上限仍只给限制浏览快慢的 App。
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
