package com.wangzan101.mika.channel

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.content.Intent
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.run.ChannelFailure
import com.wangzan101.mika.core.run.channelFailureOf
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.MemoryOwnerIdentity
import com.wangzan101.mika.core.run.OwnerIdentity
import com.wangzan101.mika.settings.FeatureFlags
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

/** Reconnect wait after a connection error: doubles from 1 second, capped at [MAX_MS] for all four channels; resets on connect. */
class ChannelBackoff(private val initialMs: Long = 1_000L, private val maxMs: Long = MAX_MS) {
    private var next = initialMs
    fun reset() { next = initialMs }
    fun nextDelay(): Long = next.also { next = min(next * 2, maxMs) }

    companion object {
        const val MAX_MS = 30_000L
    }
}

/**
 * Shared runtime for remote channel long connections (long polling or WebSocket): gateway registration, keep-alive service start/stop, reconnect on network switch,
 * error backoff, credential revocation turning into "needs rebinding", and connection state all live here; the four channels only supply their own "run one session".
 *
 * - [runSession]: run one round. Long polling fetches one update; WebSocket is a whole session, returning normally when the server asks to reconnect.
 *   Call `connected()` when connected (or this round succeeded). Throwing retries with failure backoff; when credentials are rejected ([isRevoked]) it stops and waits for rebinding.
 * - [sessionRestartMs]: how long to wait before reconnecting after a session ends normally (used by WebSocket; 0 for long polling).
 */
abstract class ChannelLinkRuntime(protected val context: Context) : ChannelRuntime {
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    protected val owners = MemoryOwnerIdentity()
    protected val app get() = context.applicationContext as MikaApp
    /** Identity the gateway recognises: private chat checks the bound owner; group rounds check the group switch (see [ChannelGroups]). */
    private val identity = object : OwnerIdentity {
        override fun isOwner(peer: ChannelPeer) =
            if (peer.group != null) groups?.accepts(peer) == true else owners.isOwner(peer)
    }
    private val taskGateway by lazy { channelTaskGateway(context, identity) { channel } }

    /** Switch and identity check for @Claire in group chats and server channels; null for channels without group support. */
    protected open val groups: ChannelGroups? = null

    /** Group chat switch; always all-off for channels without group support. */
    val groupPolicy: StateFlow<ChannelGroupPolicy> by lazy { groups?.policy ?: MutableStateFlow(ChannelGroupPolicy()).asStateFlow() }

    override fun allowsPhoneTasks(peer: ChannelPeer): Boolean = groups?.allowsPhoneTasks(peer) ?: (peer.group == null)

    override fun isOwnerSender(peer: ChannelPeer): Boolean = groups?.isOwner(peer) ?: (peer.group == null)

    /**
     * Change the group chat switch. Reconnect once when whether group messages are received changes: Discord's gateway intents and Slack's @ events are fixed at connect time.
     * Only reconnects sessions that are listening; the user's receive switch is untouched.
     */
    fun setGroupPolicy(policy: ChannelGroupPolicy) {
        val groups = groups ?: return
        val wasListening = groups.policy.value.allowGroupMentions
        groups.set(policy)
        if (groups.policy.value.allowGroupMentions != wasListening) restartMonitor()
    }

    private var registration: AutoCloseable? = null
    private var monitor: Job? = null
    private val network = ChannelNetworkWatch(context) { restartMonitor() }
    private val mutableState by lazy {
        MutableStateFlow<ChannelConnectionState>(
            if (isBound()) ChannelConnectionState.Off else ChannelConnectionState.NeedsBinding,
        )
    }
    val state: StateFlow<ChannelConnectionState> by lazy { mutableState.asStateFlow() }

    protected abstract val tag: String
    protected open val sessionRestartMs: Long = 0L

    /** Has a bound account. */
    protected abstract fun isBound(): Boolean
    /** Bound and the user has turned on receiving. */
    protected abstract fun isEnabled(): Boolean
    protected abstract fun saveEnabled(enabled: Boolean)
    /** Peer of the bound owner, registered as the gateway's owner identity. */
    protected abstract fun ownerPeer(): ChannelPeer?
    /** Default: when bound and receiving is on, the private chat to the owner is [ownerPeer]. Channels that must track a thread per session override this. */
    override fun ownerDeliveryPeer(): ChannelPeer? = if (isBound() && isEnabled()) ownerPeer() else null
    /** Clear the binding (called on unbind). */
    protected abstract fun clearBinding()
    protected abstract suspend fun runSession(connected: () -> Unit)
    /** Credentials rejected (revoked, invalidated): judged by the classification each channel's API exception reports ([ChannelFailure.CredentialRejected]), same rule for all four channels. */
    protected open fun isRevoked(e: Exception): Boolean = channelFailureOf(e) == ChannelFailure.CredentialRejected
    protected open suspend fun onSessionFailure(e: Exception) {}
    protected open fun failureMessage(e: Exception): String = e.message ?: e::class.simpleName.orEmpty()
    /** Called before each (re)start of monitoring; channels clear the previous round's resume state here. */
    protected open fun onMonitorStart() {}

    /** The question the task is waiting on, for the channel's receive rules. */
    protected fun activeAsk(threadId: String): Delivery.Ask? = app.taskState.asking(threadId)?.activeAsk

    /** Notices the receive rules send back to the owner go through the outbox, the same retry path as task results. */
    protected suspend fun reportNotice(peer: ChannelPeer, notice: Delivery.Notice) {
        app.outbox.deliver(channel, peer, notice)
    }

    protected fun setState(value: ChannelConnectionState) { mutableState.value = value }

    @Synchronized override fun sync(): Boolean {
        if (!isBound() || !isEnabled()) {
            setState(if (isBound()) ChannelConnectionState.Off else ChannelConnectionState.NeedsBinding)
            return false
        }
        if (registration == null) {
            ownerPeer()?.let(owners::bind)
            registration = taskGateway.start(channel)
        }
        network.start()
        if (monitor?.isActive != true) launchMonitor()
        return true
    }

    @Synchronized override fun stop() {
        network.stop()
        monitor?.cancel()
        monitor = null
        registration?.close()
        registration = null
        // On credential invalidation this was already set to "needs rebinding"; the service is destroyed afterwards and calls here, don't overwrite it back to "off"
        setState(if (!isBound() || state.value == ChannelConnectionState.NeedsBinding)
            ChannelConnectionState.NeedsBinding else ChannelConnectionState.Off)
    }

    @Synchronized override fun ensureRunning() {
        if (!isBound() || !isEnabled()) return
        // Don't start again if already connected: returning to the foreground always lands here, don't push a connected state back to "connecting"
        if (monitor?.isActive == true && registration != null) return
        context.startChannelService(service) { setState(ChannelConnectionState.Failed(it.message ?: it::class.simpleName.orEmpty())) }
    }

    override fun setEnabled(enabled: Boolean) {
        saveEnabled(enabled)
        if (enabled) ensureRunning() else {
            stop()
            context.stopService(Intent(context, service))
        }
    }

    open fun unbind() {
        stop()
        ownerPeer()?.let(owners::unbind)
        clearBinding()
        groups?.clear()
        context.stopService(Intent(context, service))
        setState(ChannelConnectionState.NeedsBinding)
    }

    /** Network changed or account switched: if listening, drop the current connection and reconnect immediately. */
    @Synchronized protected fun restartMonitor() {
        if (!isEnabled() || monitor?.isActive != true) return
        monitor?.cancel()
        launchMonitor()
    }

    private fun launchMonitor() {
        setState(ChannelConnectionState.Connecting)
        onMonitorStart()
        monitor = scope.launch { monitorLoop() }
    }

    private suspend fun monitorLoop() {
        val backoff = ChannelBackoff()
        while (currentCoroutineContext().isActive && isEnabled()) {
            try {
                runSession {
                    setState(ChannelConnectionState.Connected)
                    backoff.reset()
                }
                if (sessionRestartMs > 0) {
                    setState(ChannelConnectionState.Connecting)
                    delay(sessionRestartMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isRevoked(e)) {
                    // Credentials revoked or invalidated: retrying won't help. Turn off receiving, switch to 「needs rebinding」, stop the keep-alive service
                    MikaLog.w(tag, "Credentials rejected: ${e.message}")
                    saveEnabled(false)
                    setState(ChannelConnectionState.NeedsBinding)
                    context.stopService(Intent(context, service))
                    return
                }
                MikaLog.w(tag, "Connection failed", e)
                onSessionFailure(e)
                setState(ChannelConnectionState.Failed(failureMessage(e)))
                delay(backoff.nextDelay())
            }
        }
    }
}
