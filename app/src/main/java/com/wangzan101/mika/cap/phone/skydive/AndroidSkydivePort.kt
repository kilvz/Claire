package com.wangzan101.mika.cap.phone.skydive

import android.content.Context
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.phone.display.AgentDisplay
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveCredentials
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveLink
import com.wangzan101.mika.core.cap.phone.skydive.SkydivePort
import okhttp3.OkHttpClient

/**
 * Skydive entry point for a task: the token is supplied by [credentials] (the one logged in from settings), and the video comes from this task's phone screen [display].
 * When the screen isn't created yet, the conversation has already prepared the task virtual screen before [SkydivePort.open], so the screen is definitely present at this point.
 */
internal class AndroidSkydivePort(
    private val context: Context,
    override val http: OkHttpClient,
    private val display: () -> AgentDisplay?,
    private val credentials: suspend (Boolean) -> SkydiveCredentials,
) : SkydivePort {
    override suspend fun credentials(fresh: Boolean): SkydiveCredentials = credentials.invoke(fresh)

    override val clientVersion get() = (context.applicationContext as MikaApp).skydiveVersions.current
    override suspend fun newerClientVersion() = (context.applicationContext as MikaApp).skydiveVersions.fetch()

    override suspend fun open(): SkydiveLink {
        val d = display() ?: error("phone screen not ready")
        return SkydiveWebRtc.open(context, d.width, d.height) { w -> d.latestFrameScaled(w) }
    }

    companion object {
        fun supported(context: Context) = SkydiveWebRtc.supported(context)
    }
}
