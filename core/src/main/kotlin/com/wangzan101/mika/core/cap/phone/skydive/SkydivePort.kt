package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.screen.uistate.ActionResult
import kotlinx.coroutines.channels.ReceiveChannel
import okhttp3.OkHttpClient
import java.io.Closeable

/** Token and ChatGPT account id used to call Skydive (request header ChatGPT-Account-ID). */
data class SkydiveCredentials(val accessToken: String, val accountId: String)

/** Not signed in, or the sign-in expired and needs signing in again. */
class SkydiveSignInNeeded(message: String = "Skydive sign-in needed") : Exception(message)

/**
 * Skydive entry point provided by the app side: account token, HTTP client for requests, and opening a WebRTC connection on this task's phone screen.
 */
interface SkydivePort {
    val http: OkHttpClient

    /** Current token; when [fresh], refresh first (last one was rejected). Throws [SkydiveSignInNeeded] if not signed in. */
    suspend fun credentials(fresh: Boolean = false): SkydiveCredentials

    /** Whether this screen has its own launcher (find apps, go home); null if not, and such commands honestly reply "can't do that". */
    val launcher: SkydiveLauncher? get() = null

    /** Client version reported to the server in the handshake. */
    val clientVersion: String get() = SkydiveProtocol.CLIENT_VERSION

    /** After the handshake is rejected, ask once for a newer client version; null if none or unavailable. */
    suspend fun newerClientVersion(): String? = null

    /** Open a connection: video comes from this task's phone screen; once the data channel is set up and candidates are gathered, produce the offer. */
    suspend fun open(): SkydiveLink
}

/** The screen's own launcher page. */
fun interface SkydiveLauncher {
    /** Go back to the launcher; with [search], put the cursor in the find-app search box so typing works on return. */
    suspend fun show(search: Boolean): ActionResult
}

/** One WebRTC connection (implemented on the app side). Call [close] when done. */
interface SkydiveLink : Closeable {
    val offerSdp: String
    /** Size of the outgoing video frame (pixels); model coordinates are computed against it. */
    val videoWidth: Int
    val videoHeight: Int

    /** Fill in the server's answer. */
    suspend fun accept(answerSdp: String)

    /** Wait for the data channel to open; returns false if not open within [timeoutMs]. */
    suspend fun awaitOpen(timeoutMs: Long): Boolean

    /** Text messages received on the data channel; closed when the connection drops. */
    val messages: ReceiveChannel<String>

    /** Send a text message; returns false if the channel isn't open. */
    fun send(text: String): Boolean
}
