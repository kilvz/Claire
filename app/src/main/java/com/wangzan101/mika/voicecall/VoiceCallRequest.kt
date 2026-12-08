package com.wangzan101.mika.voicecall

import com.wangzan101.mika.core.frontdesk.DeskWords

/** Echo window capacity: only the assistant's most recent this many characters are kept, and earlier content no longer takes part in echo detection. */
const val ECHO_WINDOW_CAPACITY_CHARS = 500

/**
 * 语音请求执行安全闸:通话里模型调前台工具时带的用户原话(words),必须先过这几条规则才允许执行。
 *
 * ① 无当轮转写 → Reject(例外:这通会话里服务端从没回过任何转写结果——比如兼容服务没开转写——用户又开过口,
 * 没有转写可核对,就认模型给的原话,不让工具永远过不了闸);② callId 已见过(含跨轮重放)→ Reject;
 * ③ utterance 不是在复述当轮转写([DeskWords.matches]:容忍改写——实时模型听的是声音,不是那份转写,数字写法、
 * 省略的词、标点、语言变体都会不同;添了大段用户没说的话、或说的是另一件事则拒)→ Reject;
 * ④ 当轮整句转写大半是回声窗里助手刚说过的话(播音回流成了用户转写)→ Reject。按整句判,不按模型摘的片段判:
 * 用户从刚念的问题里挑一个选项回答(「七点还是八点?」→「七点吧」)不算回声;太短的一句(不到
 * [ECHO_MIN_CHARS] 个字)分不清是回声还是简短回答,也不算;
 * ⑤ 通过 → Accept(用户整句原文)。交给后台的永远是整句——模型摘片段只用来核对,摘掉否定词、条件改不了用户的意思。
 * 一句话可以办几件事:放行不消费转写,同一轮里各次调用都带整句,各件办哪部分由前台的标题、备注说明;
 * 用户下一轮开口([onUserTurnStart])或新转写登记时,上一轮转写作废。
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

    /** 这通会话里服务端回过转写结果(有字、空的、失败的都算):回过就说明它在转写,当轮没转写就拒。 */
    private var transcribing = false

    /** 用户开过口(服务端报过开始说话)。 */
    private var userSpoke = false

    /** 最近放行过的原话(过闸的转写、用户打的字),前台执行工具时据此核对;只留最近 [ACCEPTED_KEPT] 条。 */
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

    /** 服务端回了一次转写结果(final、空、失败都算)。 */
    @Synchronized
    fun onTranscriptionObserved() {
        transcribing = true
    }

    /** 登记当轮 final+complete 的用户转写;新一轮覆盖旧转写。[fromProvider] 为 false 是用户打的字,不说明服务端在转写。 */
    @Synchronized
    fun onUserTranscript(text: String, fromProvider: Boolean = true) {
        currentTranscript = text
        if (fromProvider) transcribing = true
    }

    @Synchronized
    fun offer(callId: String, utterance: String): VoiceCallDecision {
        if (!seenCallIds.add(callId)) return VoiceCallDecision.Reject
        // 服务端从没回过转写时没有可核对的,模型给的原话就是这一轮唯一的记录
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

/** 归一化,和原话核对同一套([DeskWords.normalize])。 */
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
