package com.wangzan101.mika.voicecall

import com.wangzan101.mika.core.frontdesk.DeskWords

/** Echo window capacity: only the assistant's most recent this many characters are kept, and earlier content no longer takes part in echo detection. */
const val ECHO_WINDOW_CAPACITY_CHARS = 500

/**
 *Voice request execution security gate: The user's original words (words) brought when the model is adjusted to the front-end tool during the call must pass these rules before execution is allowed.。
 *
 *① No rotation → Reject (Exception: The server never responded to any transcription results in this session - for example, the compatible service did not turn on transcoding - and the user spoke again,
 *If there is no transcription to check, just accept the original words given by the model, so that the tool will never pass the gate); ② callId has been seen (including cross-wheel replay) → Reject;
 *③ utterance is not retelling and rewriting ([DeskWords.matches]: tolerate rewriting - the real-time model listens to the voice, not the rewriting, digital writing、
 *Omitted words, punctuation, and language variations will be different; if you add a large paragraph that the user did not say, or if you say another thing, it will be rejected) → Reject;
 *④ When the entire sentence is transcribed, most of it is what the assistant just said in the echo window (the broadcast echoes into user transcribing) → Reject. Judgment is based on the entire sentence, not fragments extracted from the model.:
 * The user chooses an answer from the question just read ("Seven o'clock or eight o'clock?" → "Seven o'clock") does not count as an echo; a sentence that is too short (less than
 *[ECHO_MIN_CHARS] characters) cannot tell whether it is an echo or a short answer, and it does not count;
 *⑤ Pass → Accept (the user’s entire sentence). What is handed over to the backend is always the entire sentence - the snippets extracted by the model are only used for verification. Removing negative words and conditions cannot change the user's meaning.。
 *One sentence can do several things: release without consumption, transliteration, each call in the same round contains the entire sentence, and which part of each item is handled is explained by the title and remarks at the front desk;
 *When the user opens the next round of speech ([onUserTurnStart]) or registers a new transcription, the previous round of transcription will be discarded.。
 *
 * It is also this call's word check for the front desk executor ([DeskWords]): on passing, words is already swapped for the whole utterance, and execution checks again that it was one that passed.
 *
 * @param echoWindow ring buffer of what the assistant has said, with a capacity of [ECHO_WINDOW_CAPACITY_CHARS] characters.
 */
class VoiceCallRequest(
    private val echoWindow: RingBuffer<String> = RingBuffer(ECHO_WINDOW_CAPACITY_CHARS),
) : DeskWords {
    /** A callId that has been offered is void immediately: even if it was rejected then, replaying it with the same callId later is always Reject. */
    private val seenCallIds = mutableSetOf<String>()

    /** The current-turn user transcript, only the latest one; void when the user starts a new turn. */
    private var currentTranscript: String? = null

    /**In this session, the server returns the transcription result (with words, empty words, and failed ones): if it returns, it means it is translating, and if it does not transcribe in the current round, it will reject it.*/
    private var transcribing = false

    /**The user has spoken (the server has reported and started speaking).*/
    private var userSpoke = false

    /**The original words that have been released recently (the transcription of the gate, the words typed by the user) will be checked accordingly when the front desk executes the tool; only the most recent [ACCEPTED_KEPT] entries will be retained.*/
    private val accepted = ArrayDeque<String>()

    /** Returns the fragment unchanged when it is a recently passed user utterance (already whole when it passed the gate). */
    @Synchronized
    override fun said(fragment: String): String? = fragment.takeIf { it in accepted }

    /** Cancellation only recognizes the most recently passed utterance: what the user is saying now, not something earlier. */
    @Synchronized
    override fun saidNow(fragment: String): String? = fragment.takeIf { it == accepted.lastOrNull() }

    /** Typed text is the user's own words by definition (the gate guards against model forgery), so it is recorded directly as a passed utterance. */
    @Synchronized
    fun acceptTyped(text: String) {
        remember(text)
    }

    private fun remember(text: String) {
        if (accepted.lastOrNull() == text) return
        accepted.addLast(text)
        while (accepted.size > ACCEPTED_KEPT) accepted.removeFirst()
    }

    /** The user spoke again: the previous turn's transcript can no longer authorize any call. */
    @Synchronized
    fun onUserTurnStart() {
        currentTranscript = null
        userSpoke = true
    }

    /**The server sends back a transcription result (final, empty, and failure are all counted).*/
    @Synchronized
    fun onTranscriptionObserved() {
        transcribing = true
    }

    /**Register the user's transcription of the current round's final+complete; the new round overwrites the old transcription. [fromProvider] is false, which means the words are typed by the user, which does not mean that the server is translating.*/
    @Synchronized
    fun onUserTranscript(text: String, fromProvider: Boolean = true) {
        currentTranscript = text
        if (fromProvider) transcribing = true
    }

    @Synchronized
    fun offer(callId: String, utterance: String): VoiceCallDecision {
        if (!seenCallIds.add(callId)) return VoiceCallDecision.Reject
        //The server never responded and there was nothing to check when translating. The original words given by the model were the only records in this round.
        val transcript = currentTranscript
            ?: utterance.takeIf { !transcribing && userSpoke && it.isNotBlank() }
            ?: return VoiceCallDecision.Reject
        if (!DeskWords.matches(transcript, utterance)) return VoiceCallDecision.Reject
        val normalizedTranscript = normalizeForMatch(transcript)
        val echo = normalizeForMatch(echoWindow.snapshot().joinToString(""))
        if (isMostlyEcho(normalizedTranscript, echo)) return VoiceCallDecision.Reject
        remember(transcript)
        return VoiceCallDecision.Accept(transcript)
    }

    private companion object {
        const val ACCEPTED_KEPT = 16
    }
}

sealed interface VoiceCallDecision {
    /** Pass, carrying the raw (un-normalized) whole current-turn user transcript. */
    data class Accept(val text: String) : VoiceCallDecision

    data object Reject : VoiceCallDecision
}

/**Normalize, check the same set as the original words ([DeskWords.normalize]).*/
private fun normalizeForMatch(text: String): String = DeskWords.normalize(text)

/** An utterance must be at least this many characters (after normalization) to possibly count as echo. */
private const val ECHO_MIN_CHARS = 4

/** When echo covers a transcript up to this ratio, the transcript is treated as playback fed back in. */
private const val ECHO_COVER_RATIO = 0.8

/** Whether the longest common contiguous run between the normalized transcript [turn] and the echo [echo] covers most of the transcript (and is not too short). */
private fun isMostlyEcho(turn: String, echo: String): Boolean {
    if (turn.length < ECHO_MIN_CHARS || echo.isEmpty()) return false
    val covered = longestCommonRun(turn, echo)
    return covered >= ECHO_MIN_CHARS && covered >= turn.length * ECHO_COVER_RATIO
}

/** Length of the longest common contiguous substring of two strings (row-rolling dynamic programming). */
private fun longestCommonRun(a: String, b: String): Int {
    var best = 0
    var previous = IntArray(b.length + 1)
    for (i in 1..a.length) {
        val row = IntArray(b.length + 1)
        for (j in 1..b.length) {
            if (a[i - 1] == b[j - 1]) {
                row[j] = previous[j - 1] + 1
                if (row[j] > best) best = row[j]
            }
        }
        previous = row
    }
    return best
}

/**
 * A ring buffer with a capacity counted in characters: items are appended one by one, and when the total character count exceeds [capacityChars], whole entries are dropped from the oldest end;
 * a single entry larger than the capacity keeps only its most recent tail.
 */
class RingBuffer<T : CharSequence>(private val capacityChars: Int) {
    init {
        require(capacityChars > 0) { "capacityChars must be positive" }
    }

    private val entries = ArrayDeque<T>()
    private var totalChars = 0

    @Synchronized
    fun append(item: T) {
        if (item.isEmpty()) return
        if (item.length >= capacityChars) {
            @Suppress("UNCHECKED_CAST")
            val tail = item.subSequence(item.length - capacityChars, item.length) as T
            entries.clear()
            entries.addLast(tail)
            totalChars = tail.length
            return
        }
        entries.addLast(item)
        totalChars += item.length
        while (totalChars > capacityChars) {
            totalChars -= entries.removeFirst().length
        }
    }

    @Synchronized
    fun snapshot(): List<T> = entries.toList()
}
