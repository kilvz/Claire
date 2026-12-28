package com.wangzan101.mika.calls

import com.wangzan101.mika.voice.model.RealtimeProtocol
import kotlinx.serialization.json.JsonObject
import okhttp3.Request

/**
 * One dialect of the realtime conversation event protocol: how to build the handshake request, how each frame is encoded, and which phrases in received frames are unique to this vendor.
 * [RealtimeDialogueSession] handles turns, reply attribution, notices and tool batches, and only asks here, never looking at which vendor is connected;
 * One instance per conversation (a dialect may carry its own state, such as a resampler).
 *
 * [eventId] in the encode functions is the conversation's frame number (incremented each time it is taken): only dialects that actually write it into a frame take it, so the numbering differs per vendor.
 */
internal interface RealtimeDialect {
    val capabilities: RealtimeCapabilities

    // ---- Limits and playback

    /** Maximum characters in one text frame; more than this is a bad frame. */
    val maxFrameChars: Int
    /** Maximum decoded bytes of audio in one frame; more than this is a bad frame. */
    val maxAudioBytes: Int
    /** Upper limit of pending playback audio (see [CallRealtimeSession.playbackBufferBytes]). */
    val playbackBufferBytes: Int
    /** The server generates faster than playback: when the user interrupts, tell it how far playback actually got ([truncate]). */
    val truncatesPlayback: Boolean

    // ---- Encoding; returning null means this vendor does not send this kind of frame

    /** The session-creation frame sent as soon as the socket opens. */
    fun hello(eventId: () -> String): String?
    /** The configuration frame after session.created is received; null means no further configuration, the session is usable directly. */
    fun configure(eventId: () -> String): String?
    /** Whether uploaded audio needs resampling first; null means send as is, an empty array means this chunk cannot yet make one sample, do not send it. */
    fun resample(bytes: ByteArray, byteCount: Int): ByteArray?
    fun audio(eventId: String, bytes: ByteArray, byteCount: Int): String
    /** Speak one sentence verbatim (the opening line). */
    fun speak(text: String, eventId: () -> String): String
    /** Speak one notice verbatim; [noticeId] is used to recognise which later reply belongs to it. */
    fun notice(noticeId: String, text: String): String
    /** Frames that hand the model a cue and ask it to continue speaking; only called when [capabilities] declares cue. */
    fun cue(noticeId: String, text: String): List<String>
    /** A cue that is background only; only called when [capabilities] declares context. */
    fun context(text: String): String
    /** Mute/unmute; null means the server need not know, just stop sending audio locally. */
    fun mute(muted: Boolean, eventId: () -> String): String?
    /** Whether there is a farewell frame before hanging up: if so, send it first and wait for the server to confirm the session ended before closing the socket; if not, close the socket directly. */
    val saysFarewell: Boolean
    /** Only called when [saysFarewell]. */
    fun farewell(eventId: String): String
    /** Only called when [truncatesPlayback]. */
    fun truncate(itemId: String, contentIndex: Int, playedMs: Int): String
    /** Frames for a batch of tool results, sent in order; when [continueReply] is false (that reply is already void) do not ask the model to continue speaking. */
    fun toolResults(results: List<Pair<String, JsonObject>>, continueReply: Boolean, eventId: () -> String): List<String>

    // ---- Decoding

    /** Map this vendor's own event names to the set the conversation knows (the constants in [VolcRealtimeProtocol]). */
    fun eventType(wireType: String?): String?
    /** The failure for an error frame; null means this error can be ignored. */
    fun error(frame: JsonObject): RealtimeException?
    /** Frames unique to this vendor: once decoded, report to the conversation via [session]; every frame passes through here first. */
    fun decode(type: String?, frame: JsonObject, responseId: String?, session: RealtimeReplySignals)
    /** The events for one audio frame (split if too long); null means this frame is invalid. */
    fun audioEvents(frame: JsonObject, pcm: ByteArray): List<RealtimeEvent.Audio>?

    /**
     * The notification that speech started often carries no id, and the later "committed" or "transcription started" with an id refers to the same turn:
     * when true, give the ongoing anonymous turn that id instead of treating it as a new turn.
     */
    val namesTurnLate: Boolean
    /** Whether transcription deltas are the latest snapshot of the whole sentence (can be displayed directly); false means only the final completed has usable text. */
    val transcriptDeltasAreSnapshots: Boolean
    /** Whether there is a separate "start" event before each reply's audio begins; if so, after an interruption, wait for the next "start" before receiving audio again. */
    val announcesAudioStart: Boolean
    /** Whether the audio-done event means this reply is finished; false means reply end has its own event (reported via [decode]). */
    val audioDoneEndsReply: Boolean

    /** Entry point for a dialect: capabilities that can be asked before connecting, and how to build the connection and the instance. */
    interface Family {
        val capabilities: RealtimeCapabilities
        fun dialect(config: RealtimeSessionConfig): RealtimeDialect
        /** The handshake request and the configured dialect; throws here if the address or credentials are invalid. */
        fun open(endpoint: String, credentials: RealtimeCredentials, config: RealtimeSessionConfig): Opening
    }

    /** [minConnectTimeoutMs]: this connection must wait at least this long before timing out (self-hosted services that load the model on demand). */
    class Opening(val request: Request, val dialect: RealtimeDialect, val minConnectTimeoutMs: Long = 0)

    companion object {
        /** Protocol to dialect is mapped only here; protocols without a dedicated dialect use the default conversation protocol. */
        fun family(protocol: RealtimeProtocol): Family = when (protocol) {
            RealtimeProtocol.OpenAiRealtime -> OpenAiRealtimeDialect
            else -> VolcDuplexDialect
        }
    }
}

/** Messages decoded by a dialect from its own frames about "what happened to which reply". */
internal interface RealtimeReplySignals {
    /** The server matched a reply to a notice handed over earlier. */
    fun replyBound(noticeId: String?, responseId: String?)
    fun replyStarted(responseId: String?)
    /** A reply ended: [completed] false means it was cancelled or not fully generated. */
    fun replyEnded(responseId: String?, completed: Boolean)
    fun replyCancelled(responseId: String?)
    /** The model wants to call tools; [batch] is `{"items":[{call_id,name,arguments},…]}`. */
    fun functionCalls(batch: JsonObject, responseId: String?)
    fun failed(error: RealtimeException)
}
