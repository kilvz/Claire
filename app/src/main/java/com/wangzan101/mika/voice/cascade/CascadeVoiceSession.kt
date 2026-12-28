package com.wangzan101.mika.voice.cascade

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.voice.SentenceSplitter
import com.wangzan101.mika.calls.CallRealtimeSession
import com.wangzan101.mika.calls.RealtimeCapabilities
import com.wangzan101.mika.calls.RealtimeEvent
import com.wangzan101.mika.calls.RealtimeException
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.model.usage.ConversationMeter
import com.wangzan101.mika.core.model.Pcm16
import com.wangzan101.mika.voice.SpeechEvent
import com.wangzan101.mika.voice.SpeechFailure
import com.wangzan101.mika.voice.SpeechSession
import com.wangzan101.mika.voice.model.VoiceErrorCategory
import com.wangzan101.mika.voice.model.VoiceModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.EmptyCoroutineContext

/** What one utterance turned into. */
private sealed interface Heard {
    data class Text(val text: String) : Heard
    data class Failed(val error: Throwable?) : Heard
}

/**
 * A standard (listen → think → speak) call behind the same seam as a realtime voice model, so the phone bridge and
 * the in-app voice call drive it unchanged.
 *
 * - Listen: incoming 16 kHz PCM is cut into utterances by loudness ([UtteranceDetector]); each utterance is fed to
 *   its own speech-to-text session through a [FeedRecorder] and closed after [silenceMs] of quiet.
 * - Think: finished utterances, in order, go to the [brain]. Utterances that finish while the user is already talking
 *   again are held and joined with the next one, so one thought gets one reply.
 * - Speak: reply text is cut at sentence marks and commas, each piece is synthesized and sent as 24 kHz PCM, paced
 *   so at most [aheadMs] of audio is queued ahead of real time. With [speakStream] the first piece of a reply plays
 *   while it is still being synthesized and the later pieces are synthesized in the background meanwhile;
 *   pieces prepared ahead ([prepareSpeech], e.g. the greeting) are taken when they are played.
 *
 * When the other side talks over the assistant ([bargeIn]) the reply stops; without barge-in, input is ignored while
 * the assistant is audible.
 *
 * With a [planner] (outgoing persona calls) each finished utterance first asks it whether to play a prepared line, stay
 * quiet, or let the brain answer after a short filler. With [ignoreMarks] (the persona focus rule) a brain reply that
 * starts with one of the marks is not spoken.
 */
class CascadeVoiceSession internal constructor(
    private val brain: DeskBrain,
    private val listen: (FeedRecorder) -> SpeechSession,
    private val speak: suspend (String) -> PcmAudioOut,
    silenceMs: Int,
    private val bargeIn: Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val aheadMs: Long = 5_000,
    private val chunkMs: Int = 100,
    private val maxFailures: Int = 3,
    meter: ConversationMeter? = null,
    /**
     * How late line echo may arrive: for this long after Claire's voice actually finishes playing, heard sound is still judged as "Claire is still speaking" (no new turn opens, interruption threshold stays raised).
     * Only used for input judgment; interruption, wrap-up wait and opening line still follow [audibleUntil].
     */
    private val echoTailMs: Long = 0L,
    /** For this long after the echo tail, only louder, longer sound counts (the detector's strict threshold) instead of ignoring everything. */
    private val strictTailMs: Long = 0L,
    /** Loudness needed to open / keep a turn; null keeps the detector's defaults (tuned for a handset mic). */
    listenLevels: UtteranceDetector.Levels? = null,
    /** Speech played while synthesizing; on error before any sound, falls back to [speak]. null synthesizes the whole sentence. */
    private val speakStream: ((String) -> Flow<PcmAudioOut>)? = null,
    /** Asked each turn whether to speak the prepared line; closed by whoever created it. */
    private val planner: TurnPlanner? = null,
    /** When the model's reply starts with one of these, the whole sentence is not spoken (focus rule: don't take this line). */
    private val ignoreMarks: List<String> = emptyList(),
) : CallRealtimeSession {
    /** Synthesized speech: 16-bit mono PCM at [sampleRate]. */
    class PcmAudioOut(val pcm: ByteArray, val sampleRate: Int)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher + (meter ?: EmptyCoroutineContext))
    private val out = Channel<RealtimeEvent>(Channel.UNLIMITED)
    override val events: Flow<RealtimeEvent> = out.receiveAsFlow()
    override val capabilities get() = CAPABILITIES
    override val inputSampleRate: Int get() = INPUT_RATE
    override val outputSampleRate: Int get() = OUTPUT_RATE
    override val inputChunkBytes: Int get() = INPUT_RATE / 50 * 2

    private val lock = Any()
    private val detector = if (listenLevels != null)
        UtteranceDetector(silenceMs, INPUT_RATE, minStart = listenLevels.start, minKeep = listenLevels.keep,
            relativeKeep = listenLevels.relativeKeep, minFloor = listenLevels.minFloor)
    else UtteranceDetector(silenceMs, INPUT_RATE)
    /** Sentences synthesized ahead (split by [pieces]), taken when played; a sentence that failed to synthesize is retried next time. */
    private val prepared = ConcurrentHashMap<String, Deferred<PcmAudioOut>>()
    @Volatile private var closed = false
    @Volatile private var muted = false

    // Listening state, guarded by [lock].
    private var recorder: FeedRecorder? = null
    private var speech: SpeechSession? = null
    private var turnSerial = 0
    private val turns = Channel<Pair<Int, CompletableDeferred<Heard>>>(Channel.UNLIMITED)
    private var held = ""
    /** User utterances started but not yet thought through: while any exist, the user is speaking or just finished and has not been answered. */
    private var unheard = 0

    // Speaking state.
    @Volatile private var reply: Job? = null
    /**
     *This reply to the opening statement (and farewell): always say "hello" when the other party picks up the conversation, so as not to be interrupted by it before the opening statement is made.;
     *Claire didn't interrupt the reply she thought of, but queued up behind it and said: All the sounds have been sent, and it's the same when it hasn't finished playing.。
     *It only stops when the opening remarks are already in progress and the other party interrupts. guarded by lock
     */
    private var greeting: Job? = null
    // Keep cancelled replies until they finish, even if a replacement is itself interrupted while waiting.
    private val replyJobs = mutableSetOf<Job>() // guarded by lock
    // Background messages waiting to be spoken, each with its completion callback: they get a turn once the current reply is done and the user is not speaking; queued user interjections are not lost either. guarded by lock
    private val notices = ArrayDeque<Pair<String, (Boolean) -> Unit>>()
    @Volatile private var audibleUntil = 0L
    private val failures = AtomicInteger(0)
    private val callIds = AtomicInteger(0)
    /** Call ids stay unique across reconnects (the in-app call never accepts a replayed id). */
    private val sessionTag = java.util.UUID.randomUUID().toString().takeWhole(8)
    private val pendingTools = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val orphanedTools = ConcurrentHashMap<String, String>()

    init {
        scope.launch { thinkLoop() }
        planner?.bind { text -> if (!closed && text.isNotBlank()) pieces(text).forEach(::prepare) }
    }

    override fun sendPcm16(bytes: ByteArray, byteCount: Int): Boolean {
        if (closed) return false
        val samples = Pcm16.toSamples(bytes, byteCount)
        synchronized(lock) {
            if (muted) return true
            val audible = echoing()
            if (audible && !bargeIn) {
                if (detector.inSpeech) endUtterance(cancel = true)
                return true
            }
            val strict = audible || strictTailMs > 0L && audibleUntil > 0L && audibleUntil + echoTailMs + strictTailMs > clock()
            var at = 0
            while (at < samples.size) {
                val end = minOf(samples.size, at + FRAME)
                val frame = samples.copyOfRange(at, end)
                at = end
                when (detector.push(frame, strict = strict)) {
                    UtteranceDetector.Signal.Start -> startUtterance(detector.takePreroll())
                    UtteranceDetector.Signal.Speech -> recorder?.feed(frame)
                    UtteranceDetector.Signal.End -> endUtterance(cancel = false)
                    UtteranceDetector.Signal.None -> Unit
                }
            }
        }
        return true
    }

    override fun sendGreeting(text: String): Boolean {
        if (closed || text.isBlank()) return false
        synchronized(lock) {
            planner?.said(text)
            startReply {
                brain.remember(text)
                it.say(text)
            }
            greeting = reply
        }
        return true
    }

    override fun prepareSpeech(text: String) {
        if (closed || text.isBlank()) return
        pieces(text).forEach(::prepare)
    }

    /** Synthesize [piece] in the background; if one is already synthesizing or done, don't start another. Returns the newly started one. */
    private fun prepare(piece: String): Deferred<PcmAudioOut>? {
        val old = prepared[piece]
        if (old != null && !(old.isCompleted && (old.isCancelled || old.getCompletionExceptionOrNull() != null))) return null
        return scope.async { speak(piece) }.also { prepared[piece] = it }
    }

    override fun setMuted(muted: Boolean): Boolean {
        if (closed) return false
        synchronized(lock) {
            this.muted = muted
            if (muted && detector.inSpeech) endUtterance(cancel = true)
            if (muted) detector.reset()
        }
        return true
    }

    override fun sendToolResult(callId: String, result: JsonObject): Boolean {
        if (closed) return false
        pendingTools.remove(callId)?.let { return it.complete(result) }
        val name = orphanedTools.remove(callId) ?: return false
        // The reply that asked has been talked over; answer the result as a turn of its own.
        startReply { brain.lateResult(name, result, it) }
        return true
    }

    override fun sendNotice(text: String, ended: (spoken: Boolean) -> Unit): Boolean {
        if (closed || text.isBlank()) return false
        synchronized(lock) {
            notices.addLast(text to ended)
            nextNotice()
        }
        return true
    }

    /** In a standard call a report is itself a turn recorded in the model history and answered by the model (see [DeskBrain.notice]), not read out verbatim: cues take the same path. */
    override fun sendCue(text: String, ended: (spoken: Boolean) -> Unit): Boolean = sendNotice(text, ended)

    override fun sendUserText(text: String): Boolean {
        if (closed || text.isBlank()) return false
        startReply { brain.reply(text, it) }
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        val unspoken = synchronized(lock) {
            speech?.cancel()
            recorder?.cancel()
            speech = null
            recorder = null
            notices.toList().also { notices.clear() }
        }
        scope.cancel()
        // Messages that never got their turn still get an answer: count them as not spoken and let the caller take another path
        unspoken.forEach { (_, ended) -> ended(false) }
        pendingTools.values.forEach { it.cancel() }
        out.trySend(RealtimeEvent.Closed)
        out.close()
    }

    // ---- listen ----

    private fun startUtterance(preroll: ShortArray) {
        interrupt(byUser = true)
        emit(RealtimeEvent.UserSpeaking)
        val feed = FeedRecorder()
        val heard = CompletableDeferred<Heard>()
        val session = try {
            listen(feed)
        } catch (e: Exception) {
            heard.complete(Heard.Failed(e))
            null
        }
        recorder = feed
        speech = session
        feed.feed(preroll)
        unheard++
        turns.trySend(++turnSerial to heard)
        if (session != null) scope.launch {
            try {
                session.events.collect { event ->
                    when (event) {
                        is SpeechEvent.Final -> heard.complete(Heard.Text(event.text.trim()))
                        is SpeechEvent.Failed -> heard.complete(Heard.Failed(failureOf(event.why)))
                        else -> Unit
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                heard.complete(Heard.Failed(e))
            }
            heard.complete(Heard.Text(""))
        }
    }

    private fun failureOf(why: SpeechFailure): Throwable? = when (why) {
        is SpeechFailure.Provider -> why.error
        is SpeechFailure.Unavailable -> VoiceModelError.IncompleteConfig("Speech recognition cannot listen to a call")
        else -> null
    }

    private fun endUtterance(cancel: Boolean) {
        val session = speech
        speech = null
        recorder = null
        if (cancel) {
            detector.reset()
            session?.cancel()
        } else {
            session?.release()
            emit(RealtimeEvent.UserSpeechEnded)
        }
    }

    // ---- think ----

    private suspend fun thinkLoop() {
        for ((serial, heard) in turns) {
            val result = heard.await()
            val current = synchronized(lock) { serial == turnSerial && !detector.inSpeech }
            val stop = try {
                think(result, current)
            } finally {
                // This utterance has been thought through (the reply has begun, or it was not heard clearly): if the user is not speaking now, queued messages get a turn
                synchronized(lock) {
                    unheard--
                    nextNotice()
                }
            }
            if (stop) return
        }
    }

    /** Answers one finished utterance; true when a failure ends the call. */
    private fun think(result: Heard, current: Boolean): Boolean {
        when (result) {
            is Heard.Failed -> {
                emit(RealtimeEvent.UserTranscriptionFailed)
                return fatal(result.error)
            }
            is Heard.Text -> {
                failures.set(0)
                // A recognition result with only punctuation ("。") doesn't count as a sentence
                val own = result.text.takeIf { t -> t.any(Char::isLetterOrDigit) }.orEmpty()
                val text = listOf(held, own).filter { it.isNotBlank() }.joinToString(" ")
                when {
                    text.isBlank() -> emit(RealtimeEvent.UserTranscriptionEmpty)
                    !current -> held = text
                    else -> {
                        held = ""
                        emit(RealtimeEvent.UserTranscript(text, isFinal = true, isCompleteFinal = true, isCurrentTurn = true))
                        val p = planner
                        startReply { if (p != null) planned(p, text, it) else live(text, it) }
                    }
                }
                return false
            }
        }
    }

    /** Model improvises this sentence; with [ignoreMarks], if the reply starts with a mark, the whole sentence is not spoken. Returns the text actually spoken. */
    private suspend fun live(text: String, ctx: ReplyContext): String {
        val gate = IgnoreGate(ignoreMarks, ctx)
        brain.reply(text, gate)
        gate.finish()
        return gate.spoken.toString()
    }

    /** The planner decides how to answer this sentence first: stay silent, say a prepared line directly, or say a filler line then hand over to the model to improvise. If the planner fails, treat it as improvising. */
    private suspend fun planned(p: TurnPlanner, text: String, ctx: ReplyContext) {
        val turn = try {
            p.turn(text)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PlannedTurn.Live("")
        }
        when (turn) {
            PlannedTurn.Quiet -> brain.heard(text)
            is PlannedTurn.Say -> {
                brain.heard(text)
                brain.remember(turn.text)
                p.said(turn.text)
                ctx.say(turn.text)
            }
            is PlannedTurn.Live -> {
                if (turn.filler.isNotBlank()) ctx.say(turn.filler + "\n")
                val reply = live(text, ctx)
                p.said(listOf(turn.filler, reply).filter { it.isNotBlank() }.joinToString(""))
            }
        }
    }

    /**
     * Hold back the first few characters of the model's reply to see if it starts with a "don't engage" mark: if so, don't speak the whole sentence; if not, release it as usual.
     * The mark is the start of a whole sentence, so only look at the first few characters after trimming leading whitespace.
     */
    private class IgnoreGate(private val marks: List<String>, private val inner: ReplyContext) : ReplyContext {
        private val head = StringBuilder()
        private var decided = marks.isEmpty()
        private var ignored = false
        val spoken = StringBuilder()

        override suspend fun say(delta: String) {
            if (ignored) return
            if (decided) return pass(delta)
            head.append(delta)
            val t = head.trimStart().toString()
            if (marks.any { it.startsWith(t) && t.length < it.length }) return
            decided = true
            if (marks.any { t.startsWith(it) }) ignored = true else pass(head.toString())
        }

        /** The reply finished without a decision (the whole sentence is only the first half of a mark or whitespace): treat as not engaging. */
        fun finish() {
            decided = true
        }

        private suspend fun pass(delta: String) {
            spoken.append(delta)
            inner.say(delta)
        }

        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = inner.callTool(name, arguments)
    }

    /** Records one failure; true (and the call is failed) when it cannot recover. */
    private fun fatal(error: Throwable?): Boolean {
        val category = error?.let { VoiceModelError.from(it).category }
        val kind = when {
            category == VoiceErrorCategory.AUTH_FAILED || category == VoiceErrorCategory.MISSING_CREDENTIALS ||
                category == VoiceErrorCategory.INCOMPLETE_CONFIG ->
                RealtimeException.Kind.AUTH
            category == VoiceErrorCategory.UNSUPPORTED -> RealtimeException.Kind.MODEL_UNAVAILABLE
            failures.incrementAndGet() >= maxFailures -> when (category) {
                VoiceErrorCategory.RATE_LIMITED -> RealtimeException.Kind.RATE_LIMITED
                VoiceErrorCategory.TIMEOUT -> RealtimeException.Kind.TIMEOUT
                else -> RealtimeException.Kind.NETWORK
            }
            else -> return false
        }
        emit(RealtimeEvent.Failed(RealtimeException(kind)))
        return true
    }

    // ---- speak ----

    private fun isAudible(): Boolean = audibleUntil > clock()

    /** For input gating: still speaking, or within [echoTailMs] after playback ended (the line carries Claire's own voice back a bit late). */
    private fun echoing(): Boolean = audibleUntil > 0L && audibleUntil + echoTailMs > clock()

    override val tracksPlayback: Boolean get() = true

    /**
     * The playback side reports that [ms] milliseconds of audio haven't actually been played: [audibleUntil] is estimated from the submitted duration, but bridge queuing, the pipeline and the telephony playback track all make real playback later than that,
     * so push it back by the reported amount. When interrupted (or nothing has been spoken yet) [audibleUntil] is 0, and such reports come from before the clear, so they are not trusted.
     */
    override fun playbackPending(ms: Long) {
        synchronized(lock) {
            val until = audibleUntil
            if (until > 0L && ms > 0L) audibleUntil = maxOf(until, clock() + ms)
        }
    }

    /**
     * Stops the current reply; the bridge is told so it drops audio already queued.
     *Exception for opening remarks (see [greeting]): [byUser] speaks for the other party, and the opening remarks are not stopped until the opening remarks are played; Claire's own new reply does not stop opening remarks,
     *It doesn't stop until the opening credits are finished. Called under [lock].
     */
    private fun interrupt(byUser: Boolean) {
        val opening = greeting?.takeIf { it.isActive }
        if (opening != null && (!byUser || !isAudible())) {
            //Keep the opening line and remove only the replies that are queued behind it and have not yet been spoken.
            reply?.takeIf { it !== opening }?.cancel()
            reply = opening
            return
        }
        //The reply to the opening statement has ended, and the sent voice has not yet been played: a new reply will follow, and the opening statement that has not yet been played cannot be cleared.
        if (!byUser && reply != null && reply === greeting && isAudible()) return
        greeting = null
        //When there is a reply lined up after the opening statement, reply points to that reply, and the opening statement must be stopped together.
        opening?.cancel()
        val job = reply ?: return
        reply = null
        job.cancel()
        if (isAudible()) emit(RealtimeEvent.AssistantInterrupted)
        audibleUntil = 0
    }

    /**
     * Speak the next background message when not replying and the user is not speaking (no mid-utterance or just-finished-but-unanswered speech);
     * otherwise wait (the calls come again when the reply ends or this utterance is thought through). Called under [lock].
     */
    private fun nextNotice() {
        if (closed || reply?.isActive == true || detector.inSpeech || unheard > 0) return
        val (text, ended) = notices.removeFirstOrNull() ?: return
        startReply(interruptCurrent = false, ended = ended) { brain.notice(text, it) }
    }

    /** [ended] is called once when this reply winds up: true if it was spoken in full, false when interrupted, failed, or the call dropped. */
    private fun startReply(
        interruptCurrent: Boolean = true,
        ended: ((Boolean) -> Unit)? = null,
        block: suspend (ReplyContext) -> Unit,
    ) {
        synchronized(lock) {
            // The new reply waits for the old one to unwind (it closes its tool calls in the brain's history).
            if (interruptCurrent) interrupt(byUser = false)
            val previous = replyJobs.toList()
            var spoken = false
            val next = scope.launch {
                previous.forEach { it.join() }
                try {
                    speakReply(block)
                    // When something must be reported as spoken or not, wait for the audio already queued to finish playing; a barge-in during this stretch still counts as not spoken
                    if (ended != null) while (isAudible()) delay(chunkMs.toLong())
                    spoken = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fatal(e)
                }
            }
            replyJobs += next
            next.invokeOnCompletion { cause ->
                synchronized(lock) {
                    replyJobs.remove(next)
                    nextNotice()
                }
                ended?.invoke(spoken && cause == null)
            }
            reply = next
        }
    }

    private suspend fun speakReply(block: suspend (ReplyContext) -> Unit) = coroutineScope {
        val pieces = Channel<String>(Channel.UNLIMITED)
        val splitter = SentenceSplitter()
        val player = launch { play(pieces) }
        // During streaming playback: if this reply's first sentence isn't ready, leave it to play() to synthesize while playing; later sentences are synthesized whole in the background as soon as they arrive, ready by the time their turn comes
        var streamTaken = false
        // Syntheses this reply started in the background; if the reply is interrupted, the unplayed ones are cancelled too and not left in the cache
        val mine = mutableListOf<Pair<String, Deferred<PcmAudioOut>>>()
        suspend fun enqueue(piece: String) {
            if (speakStream != null && !prepared.containsKey(piece)) {
                if (streamTaken) prepare(piece)?.let { mine += piece to it } else streamTaken = true
            }
            pieces.send(piece)
        }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {
                splitter.push(delta).forEach { enqueue(it) }
            }

            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? {
                val id = "cascade_${sessionTag}_${callIds.incrementAndGet()}"
                val result = CompletableDeferred<JsonObject>()
                pendingTools[id] = result
                emit(RealtimeEvent.FunctionCall(id, name, arguments))
                return try {
                    result.await()
                } catch (e: CancellationException) {
                    if (pendingTools.remove(id) != null) orphanedTools[id] = name
                    throw e
                }
            }
        }
        try {
            try {
                block(ctx)
                splitter.flush()?.let { enqueue(it) }
            } finally {
                pieces.close()
            }
            player.join()
        } finally {
            mine.forEach { (piece, d) -> if (prepared.remove(piece, d)) d.cancel() }
        }
    }

    private suspend fun play(pieces: Channel<String>) {
        var started = false
        /** Send one chunk of audio; [first] marks the first chunk of this sentence, at which point the sentence's text is emitted. */
        suspend fun send(pcm: ByteArray, piece: String, first: Boolean) {
            if (pcm.isEmpty()) return
            if (!started) {
                started = true
                emit(RealtimeEvent.AssistantAudioStarted)
            }
            if (first) emit(RealtimeEvent.AssistantTranscript(piece))
            val chunk = OUTPUT_RATE * 2 * chunkMs / 1000
            var at = 0
            while (at < pcm.size) {
                while (audibleUntil - clock() > aheadMs) delay(chunkMs.toLong())
                val end = minOf(pcm.size, at + chunk)
                val bytes = pcm.copyOfRange(at, end)
                at = end
                val now = clock()
                audibleUntil = maxOf(audibleUntil, now) + bytes.size * 1000L / (OUTPUT_RATE * 2)
                emit(RealtimeEvent.Audio(bytes))
            }
        }
        for (piece in pieces) {
            val ready = preparedSpeech(piece)
            if (ready == null && speakStream != null && !prepared.containsKey(piece)) {
                // Synthesize while playing; on error, if no audio was emitted yet fall back to whole-sentence synthesis, otherwise skip the rest of this sentence
                var any = false
                try {
                    speakStream.invoke(piece).collect { part ->
                        val pcm = toOutput(part)
                        if (pcm.isNotEmpty()) {
                            send(pcm, piece, first = !any)
                            any = true
                        }
                    }
                    failures.set(0)
                    if (any) continue
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (any) continue
                }
            }
            val audio = try {
                ready ?: preparedSpeech(piece) ?: speak(piece)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (fatal(e)) return
                continue
            }
            failures.set(0)
            send(toOutput(audio), piece, first = true)
        }
        if (started) {
            emit(RealtimeEvent.AssistantTextEnded)
            emit(RealtimeEvent.AssistantAudioEnded)
        }
    }

    /** Take the pre-synthesized audio for this sentence; null if absent, cancelled or synthesis failed (a failed sentence is also removed from the cache so it is retried next time). */
    private suspend fun preparedSpeech(piece: String): PcmAudioOut? {
        val d = prepared[piece] ?: return null
        return try {
            d.await().also { prepared.remove(piece, d) }
        } catch (e: CancellationException) {
            if (!d.isCancelled) throw e
            prepared.remove(piece, d)
            null
        } catch (_: Exception) {
            prepared.remove(piece, d)
            null
        }
    }

    private fun toOutput(audio: PcmAudioOut): ByteArray {
        if (audio.sampleRate == OUTPUT_RATE) return audio.pcm
        val samples = Pcm16.toSamples(audio.pcm)
        return Pcm16.toBytes(Pcm16.resample(samples, audio.sampleRate, OUTPUT_RATE))
    }

    private fun emit(event: RealtimeEvent) {
        if (!closed) out.trySend(event)
    }

    companion object {
        const val INPUT_RATE = 16_000
        const val OUTPUT_RATE = 24_000

        /** The opening line is synthesized and spoken verbatim; prompts, like reports, are recorded into the thinking model's history and it replies with a turn of its own. There is no input that is only background and does not elicit a reply. */
        val CAPABILITIES = RealtimeCapabilities(cue = true, verbatimSpeech = true)
        private const val FRAME = INPUT_RATE / 50

        /** The sentences a passage is split into for reading aloud; the pre-synthesized cache is stored and retrieved by it, matching what [speakReply] splits out. */
        internal fun pieces(text: String): List<String> {
            val splitter = SentenceSplitter()
            return splitter.push(text) + listOfNotNull(splitter.flush())
        }
    }
}
