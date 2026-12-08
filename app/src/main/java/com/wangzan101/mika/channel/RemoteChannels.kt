package com.wangzan101.mika.channel

import android.app.Service
import android.content.Context
import android.content.Intent
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelPeer

/**
 *The running time of a remote channel (WeChat, Telegram...) in the app: the sending and receiving interface, the front-end service used to keep alive, whether it can be remotely unlocked, and started。
 *Each channel manages binding, long polling and connection status by itself; task services, unlocking determination, startup recovery and complete exit can only be found through [RemoteChannels]。
 */
interface ChannelRuntime {
    val channel: Channel
    /** Channel name (string resource), used for prompt copywriting.*/
    val titleRes: Int
    /** Keeps the front-end service alive for long connections; press it to stop when exiting completely.*/
    val service: Class<out Service>
    /** Whether this channel supports automatic screen unlocking for remote tasks (you also need to press [canUnlock] again to check the current authorization).*/
    val remoteUnlock: Boolean get() = false
    /** When actually unlocking, check every time: the current binding, switch, owner and thread must all match.*/
    fun canUnlock(peer: ChannelPeer): Boolean = false
    /** Pulls up the keepalive service when bound and open; does nothing during full exit.*/
    fun ensureRunning()
    /** The keep-alive service is called every time it is started: if it is bound, opened and has not exited, it will start (or continue) monitoring and return true, otherwise it will return false to stop the service.*/
    fun sync(): Boolean
    /** The user's receiving switch ("off" on the settings page, notifications). Stop monitoring and stop services when turned off.*/
    fun setEnabled(enabled: Boolean)
    /** Stop monitoring and remove gateway registration; do not change user bindings and switches.*/
    fun stop()
}

/** An item in the registration form. Runtime creation on demand: Only checking the ID will not create runtimes for other channels.*/
class RemoteChannel(val id: String, runtime: () -> ChannelRuntime) {
    val runtime: ChannelRuntime by lazy(runtime)
}

/**
 *Registration form (`MikaApp.channels`) for all remote channels in the app. New channels only add one to the registration office,
 *Find the transceiver interface by channel ID, ask if it can be unlocked, pull up when starting, stop when completely exiting, all are traversed here, no longer write one by one die。
 */
class RemoteChannels(val all: List<RemoteChannel>) {
    private fun find(id: String) = all.firstOrNull { it.id == id }

    fun channelFor(id: String): Channel? = find(id)?.runtime?.channel

    fun runtimeFor(id: String): ChannelRuntime? = find(id)?.runtime

    /** String resource for channel name; returns null for unknown channels.*/
    fun titleRes(id: String): Int? = find(id)?.runtime?.titleRes

    /**
   * When this channel can be remotely unlocked, press it to review a peer's authorization determination; return nul for channels that do not support unlocking or do not recognize it.l,
   * Iwill not read any teaching channels。
     */
    fun unlockCheck(channelId: String): ((ChannelPeer) -> Boolean)? =
        find(channelId)?.runtime?.takeIf { it.remoteUnlock }?.let { runtime -> runtime::canUnlock }

    /** Each channel pulls up independently; one error does not block the others behind it.*/
    fun ensureRunning() = all.forEach { runCatching { it.runtime.ensureRunning() } }

    /** Complete exit: Stop monitoring each channel, and then stop its front-end service.*/
    fun stopAll(stopService: (Class<out Service>) -> Unit) = all.forEach {
        runCatching { it.runtime.stop() }
        runCatching { stopService(it.runtime.service) }
    }
}

/**
 *Channel keep-alive services are unified from here. Android 12+ does not allow the background to start the foreground service, and an exception will be thrown:
 * The catch here is handed over to [onFailure] (the channel changes the status to failure accordingly) to prevent exceptions from popping up on the startup or settings page.
 */
fun Context.startChannelService(service: Class<out Service>, onFailure: (Throwable) -> Unit) {
    runCatching { startForegroundService(Intent(this, service)) }
        .onSuccess { if (it == null) onFailure(IllegalStateException("startForegroundService returned null")) }
        .onFailure(onFailure)
}
