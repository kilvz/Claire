package com.wangzan101.mika.channel

import android.app.Service
import android.content.Context
import android.content.Intent
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.diag.MikaLog

/**
 *The running time of a remote channel (WeChat, Telegram...) in the app: the sending and receiving interface, the front-end service used to keep alive, whether it can be remotely unlocked, and started。
 * Each channel manages its own binding, long polling and connection state; the task service, unlock decisions, startup recovery and shutdown only reach them via [RemoteChannels].
 */
interface ChannelRuntime {
    val channel: Channel
    /** Channel name (string resource), used for prompt copywriting.*/
    val titleRes: Int
    /** Foreground service that keeps the long connection alive; stopped via this when closing Claire after importing a backup. */
    val service: Class<out Service>
    /** Whether tasks from this channel can auto wake the screen and unlock (also requires "Phone operation › Wake screen and unlock" to be on, and identifies the person via [canUnlock]). */
    val remoteUnlock: Boolean get() = false
    /** Re-checked on every actual unlock: the current binding, owner and private chat thread must all match. */
    fun canUnlock(peer: ChannelPeer): Boolean = false
    /**
     * Whether this party can let Claire use the phone and the owner's data (memory, profile card, skills...) to do things. The owner in private chat always can;
     * in a group, when someone else @Claire and the owner hasn't enabled "Others can use the phone", they can't; that turn is chat only (see RunSpec.guest).
     */
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null
    /** Whether the sender of this message is the owner: always yes in private chat; in a group, check whether the speaker is the bound person. */
    fun isOwnerSender(peer: ChannelPeer): Boolean = peer.group == null
    /** Start the keep-alive service when bound and enabled. */
    fun ensureRunning()
    /** Called on every start of the keep-alive service: if bound and enabled, start (or continue) monitoring and return true; otherwise return false so the service stops. */
    fun sync(): Boolean
    /** The user's receiving switch ("off" on the settings page, notifications). Stop monitoring and stop services when turned off.*/
    fun setEnabled(enabled: Boolean)
    /** Stop monitoring and remove gateway registration; do not change user bindings and switches.*/
    fun stop()
    /** Target for proactively sending to the owner (pushed results, reminders, call summaries); null when not bound, not enabled, or not yet able to send. */
    fun ownerDeliveryPeer(): ChannelPeer? = null
}

/** An item in the registration form. Runtime creation on demand: Only checking the ID will not create runtimes for other channels.*/
class RemoteChannel(val id: String, runtime: () -> ChannelRuntime) {
    val runtime: ChannelRuntime by lazy(runtime)
}

/**
 *Registration form (`MikaApp.channels`) for all remote channels in the app. New channels only add one to the registration office,
 * Looking up the send/receive interface by channel id, asking whether it can unlock, starting on launch and stopping on shutdown all iterate here, no longer hardcoded one by one.
 */
class RemoteChannels(val all: List<RemoteChannel>) {
    private fun find(id: String) = all.firstOrNull { it.id == id }

    fun channelFor(id: String): Channel? = find(id)?.runtime?.channel

    fun runtimeFor(id: String): ChannelRuntime? = find(id)?.runtime

    /**
   * When this channel can be remotely unlocked, press it to review a peer's authorization determination; return nul for channels that do not support unlocking or do not recognize it.l,
   * Iwill not read any teaching channels。
     */
    fun unlockCheck(channelId: String): ((ChannelPeer) -> Boolean)? =
        find(channelId)?.runtime?.takeIf { it.remoteUnlock }?.let { runtime -> runtime::canUnlock }

    /** Each channel pulls up independently; one error does not block the others behind it.*/
    fun ensureRunning() = all.forEach { entry ->
        runCatching { entry.runtime.ensureRunning() }.onFailure { MikaLog.w("MikaChannel", "${entry.id} could not start", it) }
    }

    /** Closing Claire after importing a backup: each channel stops monitoring, then its foreground service is stopped. */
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
