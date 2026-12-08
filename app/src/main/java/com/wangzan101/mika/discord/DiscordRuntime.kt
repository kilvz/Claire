package com.wangzan101.mika.discord

import android.content.Context
import android.content.Intent
import android.util.Log
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ChannelConnectionState
import com.wangzan101.mika.channel.ChannelNetworkWatch
import com.wangzan101.mika.channel.ChannelRuntime
import com.wangzan101.mika.channel.channelTaskGateway
import com.wangzan101.mika.channel.startChannelService
import com.wangzan101.mika.core.cap.discord.DiscordApi
import com.wangzan101.mika.core.cap.discord.DiscordAuthException
import com.wangzan101.mika.core.cap.discord.DiscordBotIdentity
import com.wangzan101.mika.core.cap.discord.DiscordGateway
import com.wangzan101.mika.core.cap.discord.DiscordMessage
import com.wangzan101.mika.core.net.NetProxy
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.MemoryOwnerIdentity
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.FeatureFlags
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlin.math.min

data class DiscordPairingSession(
    val code: String,
    val inviteUrl: String,
    val dmUrl: String,
)

/**
 *Runtime for a single-account Discord bot that only accepts private messages from the owner. The gateway long connection is maintained by [DiscordService],
 *Tasks enter TaskService; routing, receiving rules, keep-alive services, and network switching all use the same one in `channel/` that is shared with WeChat and Telegram.SET。
 */
class DiscordRuntime(
    private val context: Context,
    val store: DiscordStore = DiscordStore(context),
    client: OkHttpClient? = null,
) : ChannelRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = client ?: NetProxy.shared.client(
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS),
    )
    /** The same proxy settings and connection pool; long connections have no read timeout and rely on ping to keep them alive.*/
    private val socketHttp = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build()
    private val api = DiscordApi(http)
    private val gateway = DiscordGateway(socketHttp)
    private val owners = MemoryOwnerIdentity()
    private val app get() = context.applicationContext as MikaApp
    private val taskGateway = channelTaskGateway(context, owners) { channel }

    override val channel = DiscordChannel(
        api = api,
        store = store,
        images = androidDiscordImages(context, api) { FeatureFlags.get(context).attachmentMaxBytes() },
        imageDownloadLimit = { FeatureFlags.get(context).attachmentMaxBytes() },
        imageFailureText = { tr(R.string.discord_image_download_failed) },
        activeAsk = { threadId -> app.taskState.run(threadId)?.activeAsk },
        reportImageFailure = ::reportImageFailure,
    )

    private suspend fun reportImageFailure(peer: ChannelPeer, notice: Delivery.Notice) {
        app.outbox.deliver(channel, peer, notice)
    }

    private var registration: AutoCloseable? = null
    private var monitor: Job? = null
    private val network = ChannelNetworkWatch(context) { restartMonitor() }
    private val _state = MutableStateFlow<ChannelConnectionState>(
        if (store.current() == null) ChannelConnectionState.NeedsBinding else ChannelConnectionState.Off,
    )
    val state: StateFlow<ChannelConnectionState> = _state.asStateFlow()
    val account: StateFlow<DiscordAccount?> = store.account
    val unlockAllowed: StateFlow<Boolean> = store.unlockAllowed

    override val service = DiscordService::class.java
    override val remoteUnlock = true
    override val titleRes = com.wangzan101.mika.R.string.discord_title
    override fun canUnlock(peer: ChannelPeer) = store.canUnlock(peer)

    @Synchronized override fun sync(): Boolean {
        if (FeatureFlags.get(context).quitRequested()) return false
        val account = store.current()
        if (account == null || !account.enabled) {
            _state.value = ChannelConnectionState.NeedsBinding.takeIf { account == null } ?: ChannelConnectionState.Off
            return false
        }
        if (registration == null) {
            owners.bind(ChannelPeer(DiscordChannel.ID, account.ownerUserId, account.dmChannelId))
            registration = taskGateway.start(channel)
        }
        network.start()
        if (monitor?.isActive != true) {
            _state.value = ChannelConnectionState.Connecting
            monitor = scope.launch { monitorLoop() }
        }
        return true
    }

    @Synchronized override fun stop() {
        network.stop()
        monitor?.cancel()
        monitor = null
        registration?.close()
        registration = null
        // When the token expires, it has been changed to "requires rebinding"; the service is then destroyed and transferred here, do not cover it back to "closed"
        _state.value = if (store.current() == null || _state.value == ChannelConnectionState.NeedsBinding)
            ChannelConnectionState.NeedsBinding else ChannelConnectionState.Off
    }

    @Synchronized override fun ensureRunning() {
        val account = store.current()
        if (FeatureFlags.get(context).quitRequested() || account == null || !account.enabled) return
        if (monitor?.isActive == true && registration != null) return
        context.startChannelService(service) {
            _state.value = ChannelConnectionState.Failed(it.message ?: it::class.simpleName.orEmpty())
        }
    }

    override fun setEnabled(enabled: Boolean) {
        store.setEnabled(enabled)
        if (!enabled) {
            stop()
            context.stopService(Intent(context, service))
        } else {
            ensureRunning()
        }
    }

    fun setUnlockAllowed(allowed: Boolean) = store.setUnlockAllowed(allowed)

    fun unbind() {
        stop()
        store.current()?.let { owners.unbind(ChannelPeer(DiscordChannel.ID, it.ownerUserId, it.dmChannelId)) }
        store.clear()
        context.stopService(Intent(context, service))
        _state.value = ChannelConnectionState.NeedsBinding
    }

    suspend fun verifyBotToken(rawToken: String): DiscordBotIdentity = withContext(Dispatchers.IO) {
        api.verifyBot(rawToken)
    }

    fun generatePairingSession(identity: DiscordBotIdentity): DiscordPairingSession {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rnd = SecureRandom()
        val code = buildString(6) { repeat(6) { append(alphabet[rnd.nextInt(alphabet.length)]) } }
        return DiscordPairingSession(
            code = code,
            inviteUrl = DiscordApi.botInviteUrl(identity.application.id),
            dmUrl = DiscordApi.dmProfileUrl(identity.user.id),
        )
    }

    /**
   * Wait for the user to send the pairing code in a private message. The gateway may allow the session to end normally at any time (requiring reconnection, session invalidation), then continue connection,
   * Until the pairing code is received; connection errors (token rejected, etc.) are directly thrown to the caller, and will not be stuck waiting.。
     */
    suspend fun awaitPairing(
        rawToken: String,
        identity: DiscordBotIdentity,
        code: String,
        confirmationText: String,
    ): DiscordAccount = withContext(Dispatchers.IO) {
        val token = DiscordApi.sanitizeToken(rawToken)
        val paired = CompletableDeferred<DiscordMessage>()
        val listener = launch {
            pairingSessions(token) { message ->
                if (DiscordApi.extractPairCode(message.content, code)) paired.complete(message)
            }
        }
        val message = paired.await()
        listener.cancel()
        val account = DiscordAccount(
            botToken = token,
            botUserId = identity.user.id,
            botUsername = identity.user.username,
            botDisplayName = identity.user.displayLabel(),
            applicationId = identity.application.id,
            ownerUserId = message.author.id,
            ownerUsername = message.author.displayLabel(),
            dmChannelId = message.channelId,
            enabled = true,
        )
        stop()
        store.saveAccount(account)
        store.acknowledge(message.id)
        runCatching { api.sendMessage(token, message.channelId, confirmationText, message.id) }
        ensureRunning()
        account
    }

    private suspend fun pairingSessions(token: String, onMessage: (DiscordMessage) -> Unit) {
        var resume = DiscordGateway.ResumeState()
        while (currentCoroutineContext().isActive) {
            resume = gateway.runSession(api.getGatewayUrl(token), token, resume) { event ->
                if (event is DiscordGateway.Event.Message) onMessage(event.message)
            }
            delay(SESSION_RESTART_MS)
        }
    }

    suspend fun sendTestMessage(text: String) = withContext(Dispatchers.IO) {
        val account = checkNotNull(store.current()) { "Discord account not bound" }
        api.sendMessage(account.botToken, account.dmChannelId, text)
    }

    @Synchronized private fun restartMonitor() {
        if (store.current()?.enabled != true || monitor?.isActive != true) return
        monitor?.cancel()
        _state.value = ChannelConnectionState.Connecting
        monitor = scope.launch { monitorLoop() }
    }

    private suspend fun monitorLoop() {
        var backoffMs = 1_000L
        var resume = DiscordGateway.ResumeState()
        while (currentCoroutineContext().isActive) {
            val account = store.current()?.takeIf { it.enabled } ?: return
            try {
                resume = gateway.runSession(api.getGatewayUrl(account.botToken), account.botToken, resume) { event ->
                    when (event) {
                        is DiscordGateway.Event.Connected -> {
                            _state.value = ChannelConnectionState.Connected
                            backoffMs = 1_000L
                            channel.replayPending()
                        }
                        is DiscordGateway.Event.Message -> channel.handleIncoming(event.message)
                    }
                }
                // The server requests reconnection and the session ends: reconnect immediately with the connection information.
                _state.value = ChannelConnectionState.Connecting
                delay(SESSION_RESTART_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DiscordAuthException) {
                // The token was reset or the bot was deleted: retrying will not work. Turn off reception, change to "requires rebinding", and stop the keep-alive service
                Log.w(TAG, "Discord bot token rejected: ${e.message}")
                store.setEnabled(false)
                _state.value = ChannelConnectionState.NeedsBinding
                context.stopService(Intent(context, service))
                return
            } catch (e: Exception) {
                Log.w(TAG, "Discord gateway failed", e)
                _state.value = ChannelConnectionState.Failed(e.message ?: e::class.simpleName.orEmpty())
                delay(backoffMs)
                backoffMs = min(backoffMs * 2, 60_000L)
            }
        }
    }

    companion object {
        private const val TAG = "MikaDiscord"
        private const val SESSION_RESTART_MS = 1_000L
    }
}
