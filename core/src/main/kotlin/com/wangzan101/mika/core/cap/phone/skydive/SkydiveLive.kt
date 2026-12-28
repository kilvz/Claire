package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.model.takeWhole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.wangzan101.mika.core.screen.uistate.ScreenPort

/**
 * A long-lived Skydive session (for the live control page): once connected the user speaks sentence by sentence ([say]), and commands from Skydive are executed on the spot;
 * after "stop" ([stop]) any further commands it sends are not executed (the receipt says stopped by user), and the next sentence resumes; when the user touches the screen themselves ([pause]) commands are likewise not executed,
 * and on hand-back ([resume]) it is told to continue from the current screen.
 *
 * The UI observes [state] (connecting, waiting for you, working, you are operating, ended), [step] (what it is doing in this step), [pointer] (its finger, as fractional coordinates on the screen)
 * and [taps] (finger down, draws ripples).
 */
class SkydiveLive(
    private val port: SkydivePort,
    private val screen: ScreenPort,
    private val scope: CoroutineScope,
    private val model: () -> String = { SkydiveProtocol.DEFAULT_MODEL },
    private val now: () -> Long = System::currentTimeMillis,
    private val url: String = SkydiveProtocol.URL,
    private val quietMs: Long = QUIET_MS,
) {
    sealed interface State {
        data object Connecting : State
        /** Waiting for you; [done] means it just finished one thing (it sent stop). */
        data class Idle(val done: Boolean = false, val stopped: Boolean = false) : State
        data object Working : State
        /** You are operating on the screen yourself; it is waiting. */
        data object Paused : State
        data class Ended(val end: SkydiveEnd, val detail: String? = null) : State
    }

    /** What it is doing in this step (the UI renders it as text by kind). */
    data class Step(val kind: Kind, val text: String? = null) {
        enum class Kind { Tap, Swipe, Scroll, Type, Key, LongPress, Wait }
    }

    private val _state = MutableStateFlow<State>(State.Connecting)
    val state: StateFlow<State> = _state.asStateFlow()
    private val _step = MutableStateFlow<Step?>(null)
    val step: StateFlow<Step?> = _step.asStateFlow()
    /** Its finger position on the screen (0–1 fraction); null when not working. */
    private val _pointer = MutableStateFlow<Pair<Float, Float>?>(null)
    val pointer: StateFlow<Pair<Float, Float>?> = _pointer.asStateFlow()
    private val _taps = MutableSharedFlow<Pair<Float, Float>>(extraBufferCapacity = 8)
    val taps: SharedFlow<Pair<Float, Float>> = _taps.asSharedFlow()
    /** The last sentence it said (an event with text); empty if none. */
    private val _said = MutableStateFlow("")
    val said: StateFlow<String> = _said.asStateFlow()

    @Volatile private var conn: SkydiveConnection? = null
    @Volatile private var closed = false
    private var loop: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var stopped = false
    @Volatile private var paused = false

    /** Connect; on failure [state] is [State.Ended] and it returns false. */
    suspend fun start(): Boolean {
        _state.value = State.Connecting
        val c = when (val r = SkydiveConnection.open(port, screen, model(), url, now)) {
            is Connected.Failed -> { end(r.end, r.detail); return false }
            is Connected.Ok -> r.connection
        }
        // The page was already closed while connecting
        if (closed) { c.close(); return false }
        conn = c
        // First explain how the phone differs from a computer
        c.say(SkydiveProtocol.phonePrimer(port.launcher != null))
        _state.value = State.Idle()
        loop = scope.launch { receive(c) }
        return true
    }

    /** Say a sentence (the first is the task, later ones are interjections); clears stop and pause. */
    fun say(text: String) {
        val c = conn ?: return
        if (_state.value is State.Ended) return
        stopped = false
        paused = false
        _state.value = State.Working
        if (!c.say(text)) {
            loop?.cancel()
            end(SkydiveEnd.Closed, "data_channel_not_open")
            return
        }
        // When idle the receive coroutine may still be waiting indefinitely; an interjection must also restart the timer from this sentence.
        wake.trySend(Unit)
    }

    /** Stop: no further commands it sends are executed until the next sentence. */
    fun stop() {
        if (_state.value is State.Ended) return
        stopped = true
        conn?.driver?.letGo()
        _pointer.value = null
        _step.value = null
        _state.value = State.Idle(stopped = true)
    }

    /** The user touches the screen themselves: pause executing its commands. */
    fun pause() {
        if (_state.value is State.Ended) return
        paused = true
        conn?.driver?.letGo()
        _pointer.value = null
        _state.value = State.Paused
    }

    /** Hand back: tell it the user touched the screen, continue from the current screen. */
    fun resume(note: String) {
        if (!paused) return
        say(note)
    }

    fun close() {
        closed = true
        loop?.cancel()
        conn?.close()
        conn = null
        if (_state.value !is State.Ended) _state.value = State.Ended(SkydiveEnd.Closed)
    }

    private fun end(e: SkydiveEnd, detail: String?) {
        conn?.close()
        conn = null
        _pointer.value = null
        _state.value = State.Ended(e, detail)
    }

    private suspend fun receive(c: SkydiveConnection) {
        while (true) {
            // While working, if it goes quiet for a while without sending commands, treat the turn as done: it does not always send computer.stop
            when (val ev = c.next(if (_state.value is State.Working) quietMs else null, wake)) {
                Inbound.Quiet -> if (_state.value is State.Working) finishedTurn()
                is Inbound.Commands -> {
                    val finished = c.execute(
                        ev.commands,
                        skip = { if (paused) "user_in_control" else if (stopped) "stopped_by_user" else null },
                        before = { cmd ->
                            if (_state.value !is State.Working) _state.value = State.Working
                            describe(cmd)?.let { _step.value = it }
                        },
                        after = { cmd, _ -> track(cmd, c.driver) },
                    )
                    if (finished && !paused && !stopped) finishedTurn()
                }
                is Inbound.Said -> _said.value = ev.text.takeWhole(300)
                is Inbound.Ended -> {
                    if (_state.value !is State.Ended) end(ev.end, ev.detail)
                    return
                }
                Inbound.Ignored -> Unit
            }
        }
    }

    private fun finishedTurn() {
        conn?.driver?.letGo()
        _pointer.value = null
        _step.value = null
        _state.value = State.Idle(done = true)
    }

    companion object {
        /** If no new instruction arrives for this long while working, treat this round as done. */
        const val QUIET_MS = 5_000L
    }

    private fun track(c: Command, d: SkydiveDriver) {
        val p = d.cursorX.toFloat() / d.videoWidth to d.cursorY.toFloat() / d.videoHeight
        when (c) {
            is Command.Move, is Command.Drag, is Command.Release, is Command.Scroll -> _pointer.value = p
            is Command.Click, is Command.LongPress -> { _pointer.value = p; _taps.tryEmit(p) }
            else -> Unit
        }
    }

    private fun describe(c: Command): Step? = when (c) {
        is Command.Click -> Step(Step.Kind.Tap)
        is Command.Drag -> Step(Step.Kind.Swipe)
        is Command.Scroll -> Step(Step.Kind.Scroll)
        is Command.Text -> Step(Step.Kind.Type, c.text.takeWhole(40))
        is Command.Press -> Step(Step.Kind.Key, c.key)
        is Command.Hotkey -> Step(Step.Kind.Key, c.name)
        is Command.Key -> Step(Step.Kind.Key, c.name)
        is Command.LongPress -> Step(Step.Kind.LongPress)
        is Command.Sleep, Command.Wait -> Step(Step.Kind.Wait)
        else -> null
    }
}
