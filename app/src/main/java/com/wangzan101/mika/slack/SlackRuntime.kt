package com.wangzan101.mika.slack

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ChannelConnectionState
import com.wangzan101.mika.channel.ChannelLinkRuntime
import com.wangzan101.mika.core.cap.slack.SlackApi
import com.wangzan101.mika.core.cap.slack.SlackBotIdentity
import com.wangzan101.mika.core.cap.slack.SlackMessage
import com.wangzan101.mika.core.cap.slack.SlackSocket
import com.wangzan101.mika.core.cap.slack.SlackSocketDisabledException
import com.wangzan101.mika.core.run.ChannelPairing
import com.wangzan101.mika.core.net.NetProxy
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.cap.sandbox.Attachments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

data class SlackPairingSession(
    val code: String,
    val dmUrl: String,
)

/**
 *A single-account Slack application runtime that only accepts private messages from the owner (Socket Mode). Long connections are kept alive by [SlackService],
 *Tasks enter TaskService; routing, receipt rules, keep-alive services, and network switching all use the same set shared by all channels in `channel/`.。
 */
class SlackRuntime(
    context: Context,
    val store: SlackStore = SlackStore(context),
    client: OkHttpClient? = null,
) : ChannelLinkRuntime(context) {
    private val http = client ?: NetProxy.shared.client(
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS),
    )
    /**The same proxy settings and connection pool; long connections have no read timeout and rely on ping to keep them alive.*/
    private val socketHttp = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build()
    private val api = SlackApi(http)
    private val socket = SlackSocket(socketHttp)

    override val channel = SlackChannel(
        api = api,
        store = store,
        images = androidSlackImages(context, api) { Attachments.MAX_BYTES },
        imageDownloadLimit = { Attachments.MAX_BYTES },
        imageFailureText = { tr(R.string.slack_image_download_failed) },
        activeAsk = ::activeAsk,
        reportImageFailure = ::reportNotice,
    )

    val account: StateFlow<SlackAccount?> = store.account

    override val service = SlackService::class.java
    override val remoteUnlock = true
    override val titleRes = R.string.slack_title
    override fun canUnlock(peer: ChannelPeer) = store.canUnlock(peer)
    override val groups get() = store.groups

    override val tag = TAG
    override val sessionRestartMs = SESSION_RESTART_MS
    override fun isBound() = store.current() != null
    override fun isEnabled() = store.current()?.enabled == true
    override fun saveEnabled(enabled: Boolean) = store.setEnabled(enabled)
    override fun ownerPeer() = store.current()?.let { ChannelPeer(SlackChannel.ID, it.ownerUserId, it.dmChannelId) }
    override fun clearBinding() = store.clear()
    override fun failureMessage(e: Exception) =
        if (e is SlackSocketDisabledException) SOCKET_DISABLED else super.failureMessage(e)

    override suspend fun runSession(connected: () -> Unit) {
        val account = store.current()?.takeIf { it.enabled } ?: return
        val catchUpFrom = store.beginCatchUp(account)
        coroutineScope {
            val wakeInbox = Channel<Unit>(Channel.CONFLATED)
            val inbox = launch {
                var replayPending = true
                for (signal in wakeInbox) {
                    // On the first round after each connect, catch up on messages missed while offline; failure does not block live receiving
                    if (replayPending) try { channel.catchUp(account, catchUpFrom) } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { MikaLog.w(tag, "Slack catch-up failed", e) }
                    channel.drainIncoming(account, replayPending)
                    replayPending = false
                }
            }
            try {
                // Only receive @Claire events in channels when the group chat switch is on; reconnect whenever the switch changes (setGroupPolicy)
                socket.runSession(api.openSocketConnection(account.appToken),
                    includeMentions = groupPolicy.value.allowGroupMentions) { event ->
                    when (event) {
                        is SlackSocket.Event.Connected -> connected()
                        is SlackSocket.Event.Message -> channel.stageIncoming(event.message, account)
                    }
                    wakeInbox.trySend(Unit)
                }
            } finally {
                inbox.cancel()
            }
        }
    }

    suspend fun verifyTokens(rawBotToken: String, rawAppToken: String): SlackBotIdentity = withContext(Dispatchers.IO) {
        val identity = api.authTest(rawBotToken)
        api.openSocketConnection(rawAppToken)
        identity
    }

    fun generatePairingSession(identity: SlackBotIdentity): SlackPairingSession {
        val code = ChannelPairing.generate()
        return SlackPairingSession(
            code = code,
            dmUrl = SlackApi.dmDeepLink(identity.teamId, identity.userId),
        )
    }

    /**
     *Wait for the user to send the pairing code in a private message. Slack may issue disconnect at any time to allow the session to end normally (refresh the connection), then continue to connect.,
     *Until the pairing code is received; connection errors (token rejected, Socket Mode not opened, etc.) are directly thrown to the caller and will not be stuck in waiting.。
     */
    suspend fun awaitPairing(
        rawBotToken: String,
        rawAppToken: String,
        identity: SlackBotIdentity,
        code: String,
        confirmationText: String,
    ): SlackAccount = withContext(Dispatchers.IO) {
        val botToken = SlackApi.sanitizeToken(rawBotToken)
        val appToken = SlackApi.sanitizeToken(rawAppToken)
        val paired = CompletableDeferred<SlackMessage>()
        val listener = launch {
            pairingSessions(appToken) { message ->
                if (message.userId != identity.userId && ChannelPairing.matches(message.text, code)) paired.complete(message)
            }
        }
        val message = paired.await()
        listener.cancel()
        val account = SlackAccount(
            botToken = botToken,
            appToken = appToken,
            botUserId = identity.userId,
            botName = identity.user.ifBlank { "Claire" },
            teamId = identity.teamId.ifBlank { message.teamId },
            teamName = identity.team,
            ownerUserId = message.userId,
            dmChannelId = message.channelId,
            enabled = true,
        )
        stop()
        store.saveAccount(account)
        store.acknowledge(message.eventId)
        runCatching { api.postMessage(botToken, message.channelId, confirmationText, message.threadTs) }
            .onFailure { MikaLog.w(TAG, "pairing confirmation not sent", it) }
        ensureRunning()
        account
    }

    private suspend fun pairingSessions(appToken: String, onMessage: (SlackMessage) -> Unit) {
        while (currentCoroutineContext().isActive) {
            socket.runSession(api.openSocketConnection(appToken)) { event ->
                if (event is SlackSocket.Event.Message) onMessage(event.message)
            }
            delay(SESSION_RESTART_MS)
        }
    }

    suspend fun sendTestMessage(text: String) = withContext(Dispatchers.IO) {
        val account = checkNotNull(store.current()) { "Slack account not bound" }
        api.postMessage(account.botToken, account.dmChannelId, text)
    }

    companion object {
        private const val TAG = "MikaSlack"
        private const val SESSION_RESTART_MS = 1_000L
        /**[ChannelConnectionState.Failed] Explanation: Socket Mode is turned off in the application, and the settings page prompts the user to turn it on; after turning it on, retreat and try again, and the connection will occur on its own.*/
        const val SOCKET_DISABLED = "socket_mode_disabled"
    }
}
