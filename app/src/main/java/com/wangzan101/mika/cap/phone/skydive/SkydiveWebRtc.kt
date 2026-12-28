package com.wangzan101.mika.cap.phone.skydive

import android.content.Context
import android.graphics.Bitmap
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveLink
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveProtocol
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.diag.MikaLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.AnyH264EncoderFactory
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.YuvHelper
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * One WebRTC connection to ChatGPT Skydive: the phone screen image (taken from frame) is pushed as H.264 video at [FPS] frames/sec,
 * with an audio track that doesn't open the mic (the server requires it) and the data channel skydive_v1. Skydive's returned audio is not played out (Claire is the one speaking).
 * The image is scaled down by long edge [MAX_LONG_EDGE], width and height aligned to 16; the model's coordinates are given in this size.
 */
internal object SkydiveWebRtc {
    private val TYPES = Regex("\"type\":\"([a-z_.]+)\"")
    private const val TAG = "SkydiveWebRtc"
    /** Long edge of the image pushed to Skydive: any smaller and text and icons are only a dozen pixels to it, easy to misread and mis-tap. */
    const val MAX_LONG_EDGE = 1280
    const val FPS = 15
    private const val ICE_GATHER_MS = 5_000L
    /** Duration of one WebRTC audio frame. */
    private const val SILENT_FRAME_MS = 10L

    private var factory: PeerConnectionFactory? = null
    private var encoders: AnyH264EncoderFactory? = null
    private var adm: JavaAudioDeviceModule? = null

    /** Whether this phone can open it (the WebRTC native lib only ships arm64-v8a, and an H.264 encoder is required). */
    fun supported(context: Context): Boolean = runCatching { factory(context); encoders?.codecName() != null }.getOrDefault(false)

    @Synchronized
    private fun factory(context: Context): PeerConnectionFactory = factory ?: run {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        val adm = JavaAudioDeviceModule.builder(context.applicationContext)
            // When capture is off (no recording permission, mic not used in the task) the library's recording thread doesn't wait and stuffs silent frames into the send queue at full speed, eating all memory and crashing in about ten seconds:
            // wait here for the duration of one frame (10ms). When actually recording, read waits by itself, no need to care
            .setAudioBufferCallback { _, _, _, _, bytesRead, captureTimeNs ->
                if (bytesRead <= 0) Thread.sleep(SILENT_FRAME_MS)
                captureTimeNs
            }
            .setSamplesReadyCallback { s -> _micLevel.value = if (micOn) level(s.data) else 0f }
            // Skydive's speaking volume (the played-out sound); the round button on the page pulses with it
            .setPlaybackSamplesReadyCallback { s -> _speakLevel.value = level(s.data) }
            // On speaker, its sound gets picked back up by the mic: use the phone's echo cancellation and noise suppression
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()
        prepareSkydiveMicForOpen(false, adm::setAudioRecordEnabled, adm::setMicrophoneMute)
        adm.setSpeakerMute(true)
        this.adm = adm
        val enc = AnyH264EncoderFactory()
        android.util.Log.i(TAG, "h264 encoder: ${enc.codecName()}")
        encoders = enc
        PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(enc)
            .setVideoDecoderFactory(SoftwareVideoDecoderFactory())
            .createPeerConnectionFactory()
            .also { factory = it }
    }

    @Volatile private var micOn = false
    private val _micLevel = kotlinx.coroutines.flow.MutableStateFlow(0f)
    /** Current mic volume (0–1, only when on); the round button on the live control page pulses with it. */
    val micLevel: kotlinx.coroutines.flow.StateFlow<Float> = _micLevel

    private val _speakLevel = kotlinx.coroutines.flow.MutableStateFlow(0f)
    /** Skydive's current speaking volume (0–1, computed from the played-out sound; computed even when muted, to know whether it is speaking). */
    val speakLevel: kotlinx.coroutines.flow.StateFlow<Float> = _speakLevel

    /**
     * Speaker: call-type audio defaults to the earpiece, only audible against the ear; the live control page needs the speaker. Restores when [on] is false.
     */
    fun routeToSpeaker(context: Context, on: Boolean) {
        val am = context.getSystemService(android.media.AudioManager::class.java) ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                if (on) am.availableCommunicationDevices.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let { am.setCommunicationDevice(it) }
                else am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = on
            }
        }
    }

    /** RMS of 16-bit PCM, scaled to 0–1 over the usual speaking range. */
    private fun level(pcm: ByteArray): Float {
        var sum = 0.0
        var n = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val v = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toDouble()
            sum += v * v; n++; i += 2
        }
        if (n == 0) return 0f
        val rms = kotlin.math.sqrt(sum / n) / 32768.0
        return (rms * 8).coerceIn(0.0, 1.0).toFloat()
    }

    /** Mic switch: when turning on, enable the underlying audio capture and then unmute; when turning off, mute first and then stop capture. */
    fun setMicOn(on: Boolean) {
        micOn = on
        if (!on) _micLevel.value = 0f
        adm?.let { applySkydiveMicState(on, it::setAudioRecordEnabled, it::setMicrophoneMute) }
    }

    /** Whether to play out Skydive's audio. */
    fun setSpeakerOn(on: Boolean) { adm?.setSpeakerMute(!on) }

    /** Image size: long edge no more than [MAX_LONG_EDGE], aligned to 16. */
    fun videoSize(screenW: Int, screenH: Int): Pair<Int, Int> {
        val long = maxOf(screenW, screenH)
        val scale = if (long > MAX_LONG_EDGE) MAX_LONG_EDGE.toDouble() / long else 1.0
        fun align(v: Double) = maxOf(16, (v.toInt() + 8) and 15.inv())
        return align(screenW * scale) to align(screenH * scale)
    }

    /**
     * Open a connection; returns only after all candidates are gathered and the offer is obtained. [frame] gives the latest image scaled to a given width (the caller recycles it).
     * When [mic] is true, mic initialization is allowed during connection setup (muted first, turned on by [setMicOn] after connecting);
     * when false, AudioRecord is not initialized (no recording permission or task mode); the live control page can turn it on dynamically via [setMicOn] after the user grants permission later.
     */
    suspend fun open(context: Context, screenW: Int, screenH: Int, mic: Boolean = false, frame: (width: Int) -> Bitmap?): SkydiveLink {
        val f = factory(context)
        micOn = false
        _micLevel.value = 0f
        adm?.let { prepareSkydiveMicForOpen(mic, it::setAudioRecordEnabled, it::setMicrophoneMute) }
        val (vw, vh) = videoSize(screenW, screenH)
        return Link(f, vw, vh, frame).also {
            try {
                it.start()
            } catch (t: Throwable) {
                it.close()
                adm?.let { a -> applySkydiveMicState(false, a::setAudioRecordEnabled, a::setMicrophoneMute) }
                throw t
            }
        }
    }

    private class Link(
        private val f: PeerConnectionFactory,
        override val videoWidth: Int,
        override val videoHeight: Int,
        private val frame: (Int) -> Bitmap?,
    ) : SkydiveLink {
        override val messages = Channel<String>(Channel.UNLIMITED)
        private val opened = CompletableDeferred<Boolean>()
        private val gathered = CompletableDeferred<Unit>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var pc: PeerConnection? = null
        private var dc: DataChannel? = null
        private var video: VideoSource? = null
        private val audio = f.createAudioSource(MediaConstraints())
        override var offerSdp: String = ""

        suspend fun start() {
            val config = PeerConnection.RTCConfiguration(emptyList()).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
            }
            val pc = f.createPeerConnection(config, object : PeerConnection.Observer {
                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                    if (state == PeerConnection.IceGatheringState.COMPLETE) gathered.complete(Unit)
                }
                override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
                    android.util.Log.i(TAG, "connection $state")
                    if (state == PeerConnection.PeerConnectionState.FAILED || state == PeerConnection.PeerConnectionState.CLOSED) messages.close()
                }
                override fun onSignalingChange(state: PeerConnection.SignalingState) {}
                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
                override fun onIceConnectionReceivingChange(receiving: Boolean) {}
                override fun onIceCandidate(candidate: IceCandidate) {}
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
                override fun onAddStream(stream: MediaStream) {}
                override fun onRemoveStream(stream: MediaStream) {}
                override fun onDataChannel(channel: DataChannel) {}
                override fun onRenegotiationNeeded() {}
                override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {}
            }) ?: error("createPeerConnection failed")
            this.pc = pc
            pc.addTrack(f.createAudioTrack("audio0", audio), listOf("stream0"))
            val video = f.createVideoSource(false).also { this.video = it }
            // Video is send-only: a send-receive transceiver needs a local decoder for the same codec to build the offer; some phones (or this library build) have no H.264 decoder and fail entirely
            pc.addTransceiver(
                f.createVideoTrack("video0", video),
                org.webrtc.RtpTransceiver.RtpTransceiverInit(org.webrtc.RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("stream0")),
            )
            val dc = pc.createDataChannel(SkydiveProtocol.DATA_CHANNEL, DataChannel.Init().apply { ordered = true })
            this.dc = dc
            dc.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(previous: Long) {}
                override fun onStateChange() {
                    when (dc.state()) {
                        DataChannel.State.OPEN -> opened.complete(true)
                        DataChannel.State.CLOSED -> { opened.complete(false); messages.close() }
                        else -> Unit
                    }
                }
                override fun onMessage(buffer: DataChannel.Buffer) {
                    if (buffer.binary) return
                    val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
                    val text = String(bytes, Charsets.UTF_8)
                    // Log only message and command types, not content (it may contain text the user asked it to type); unknown commands added to the protocol show up here
                    android.util.Log.d(TAG, "recv " + TYPES.findAll(text).joinToString(" ") { it.groupValues[1] }.ifEmpty { "?" }.takeWhole(300))
                    messages.trySend(text)
                }
            })
            val offer = sdp { pc.createOffer(it, MediaConstraints()) }
            unit { pc.setLocalDescription(it, offer) }
            withTimeoutOrNull(ICE_GATHER_MS) { gathered.await() }
            offerSdp = pc.localDescription?.description ?: offer.description
            pushFrames(video)
        }

        /** Grab frames at the frame rate to drive the video source; frames are sent even when unchanged so the encoder never stalls. */
        private fun pushFrames(video: VideoSource) {
            val observer = video.capturerObserver
            observer.onCapturerStarted(true)
            scope.launch {
                val stride = videoWidth * 4
                val rgba = ByteBuffer.allocateDirect(stride * videoHeight).order(ByteOrder.nativeOrder())
                val interval = 1000L / FPS
                var pushed = 0L
                while (isActive) {
                    val started = System.nanoTime()
                    val bmp = runCatching { frame(videoWidth) }.getOrNull()
                    if (bmp != null) {
                        try {
                            val scaled = if (bmp.width == videoWidth && bmp.height == videoHeight) bmp
                                else Bitmap.createScaledBitmap(bmp, videoWidth, videoHeight, true)
                            rgba.clear()
                            scaled.copyPixelsToBuffer(rgba)
                            rgba.rewind()
                            if (scaled !== bmp) scaled.recycle()
                            val i420 = JavaI420Buffer.allocate(videoWidth, videoHeight)
                            // Android's ARGB_8888 is R,G,B,A in memory; libyuv calls that ABGR
                            YuvHelper.ABGRToI420(rgba, stride, i420.dataY, i420.strideY, i420.dataU, i420.strideU,
                                i420.dataV, i420.strideV, videoWidth, videoHeight)
                            val vf = VideoFrame(i420, 0, System.nanoTime())
                            observer.onFrameCaptured(vf)
                            vf.release()
                            if (pushed++ == 0L) android.util.Log.i(TAG, "first frame ${videoWidth}x$videoHeight")
                        } catch (t: Throwable) {
                            MikaLog.w(TAG, "frame push failed: ${t.javaClass.simpleName}")
                        } finally {
                            bmp.recycle()
                        }
                    }
                    delay((interval - (System.nanoTime() - started) / 1_000_000).coerceAtLeast(5))
                }
            }
        }

        override suspend fun accept(answerSdp: String) {
            val pc = pc ?: error("closed")
            unit { pc.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answerSdp)) }
        }

        override suspend fun awaitOpen(timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) { opened.await() } ?: false

        override fun send(text: String): Boolean {
            if (text.contains("\"failed\"")) MikaLog.w(TAG, "ack ${text.takeWhole(400)}")
            val dc = dc ?: return false
            return dc.state() == DataChannel.State.OPEN && dc.send(DataChannel.Buffer(ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8)), false))
        }

        override fun close() {
            scope.cancel()
            messages.close()
            video?.let { v -> runCatching { v.capturerObserver.onCapturerStopped() } }
            dc?.let { d -> runCatching { d.unregisterObserver(); d.close(); d.dispose() } }
            pc?.let { p -> runCatching { p.dispose() } }
            video?.let { v -> runCatching { v.dispose() } }
            runCatching { audio.dispose() }
            pc = null; dc = null; video = null
        }

        private suspend fun sdp(call: (SdpObserver) -> Unit): SessionDescription = suspendCancellableCoroutine { c ->
            call(object : SdpObserver {
                override fun onCreateSuccess(d: SessionDescription) { c.resume(d) }
                override fun onCreateFailure(e: String?) { c.resumeWithException(IllegalStateException("createOffer: $e")) }
                override fun onSetSuccess() {}
                override fun onSetFailure(e: String?) {}
            })
        }

        private suspend fun unit(call: (SdpObserver) -> Unit): Unit = suspendCancellableCoroutine { c ->
            call(object : SdpObserver {
                override fun onCreateSuccess(d: SessionDescription) {}
                override fun onCreateFailure(e: String?) {}
                override fun onSetSuccess() { c.resume(Unit) }
                override fun onSetFailure(e: String?) { c.resumeWithException(IllegalStateException("setDescription: $e")) }
            })
        }
    }
}

/** Prepare the underlying recording state before connecting: mute first, and only allow AudioRecord init when [recordEnabled] is true (no permission or task mode is false). */
internal fun prepareSkydiveMicForOpen(
    recordEnabled: Boolean,
    setRecordEnabled: (Boolean) -> Unit,
    setMicrophoneMute: (Boolean) -> Unit,
) {
    setMicrophoneMute(true)
    setRecordEnabled(recordEnabled)
}

/**
 * Apply the mic switch to the WebRTC audio device module:
 * Turning the mic on starts underlying capture then unmutes (even if AudioRecord was not started at connect time due to missing permission, it can be started dynamically after granting); turning it off mutes then stops capture.
 */
internal fun applySkydiveMicState(
    on: Boolean,
    setRecordEnabled: (Boolean) -> Unit,
    setMicrophoneMute: (Boolean) -> Unit,
) {
    if (on) {
        setRecordEnabled(true)
        setMicrophoneMute(false)
    } else {
        setMicrophoneMute(true)
        setRecordEnabled(false)
    }
}
