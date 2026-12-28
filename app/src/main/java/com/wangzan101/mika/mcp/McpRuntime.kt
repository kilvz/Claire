package com.wangzan101.mika.mcp

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.core.mcp.McpEndpoint
import com.wangzan101.mika.core.mcp.McpRpc
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.core.remote.RemoteAccess
import com.wangzan101.mika.core.remote.RemoteActivity
import com.wangzan101.mika.core.remote.RemoteHost
import com.wangzan101.mika.core.remote.RemoteEndpoints
import com.wangzan101.mika.core.remote.RemoteTaskLog
import com.wangzan101.mika.core.remote.RelayClient
import com.wangzan101.mika.core.remote.RelayGateway
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.RelaySettings
import com.wangzan101.mika.settings.TailscaleSettings
import com.wangzan101.mika.core.remote.TailscaleNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.wangzan101.mika.core.mcp.McpUsb
import com.wangzan101.mika.core.device.shell.HelperHandoff
import com.wangzan101.mika.device.AndroidDeviceAccess
import com.wangzan101.mika.core.remote.RemoteTasks
import com.wangzan101.mika.core.remote.RunExportSource
import com.wangzan101.mika.task.RemoteRunExport
import com.wangzan101.mika.task.RemoteTaskHub
import com.wangzan101.mika.settings.McpSettings
import com.wangzan101.mika.settings.McpUsbSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

/** The current state of computer access: off, listening on some port, or failed to start (port already taken, etc.). */
sealed interface McpServerState {
    data object Off : McpServerState
    data class Listening(val port: Int) : McpServerState
    data class Failed(val message: String) : McpServerState
}

/**
 * Switches and service for computer access (MCP): a single instance for the whole process. The listening scope of the LAN ([settings]) and USB ([usb]) is described in [McpModes],
 * the remote gateway ([relaySettings]) uses a separate outbound channel. When any one of them is on, the [McpService] foreground service is started,
 * with each switch deciding its own local listening and outbound connection; when all are off it stops. Tasks from all three modes share [tasks] and the same protocol entry point.
 */
class McpRuntime(
    private val context: Context, val settings: McpSettings, val usb: McpUsbSettings, private val tasks: RemoteTasks,
    val device: AndroidDeviceAccess,
    val relaySettings: RelaySettings,
    private val history: com.wangzan101.mika.core.remote.RemoteHistory? = null,
    calls: com.wangzan101.mika.core.calls.PhoneCallPort? = null,
    companion: com.wangzan101.mika.core.remote.RemoteCompanion? = null,
    oauthStore: com.wangzan101.mika.settings.RelayOAuthStore? = null,
    val tailscaleSettings: TailscaleSettings = TailscaleSettings(File(context.filesDir, "settings")),
) {
    private val _state = MutableStateFlow<McpServerState>(McpServerState.Off)
    val state: StateFlow<McpServerState> = _state.asStateFlow()
    @Volatile private var host: RemoteHost? = null
    private var hostListen = McpModes.Listen.Off
    private val records: RunExportSource? = (tasks as? RemoteTaskHub)?.let { hub -> RemoteRunExport(hub) { (context.applicationContext as com.wangzan101.mika.MikaApp).runRecords } }
    /** Remote task record: one for each task opened on the computer, view it on the "Computer Connection" page.*/
    val taskLog = RemoteTaskLog(File(context.filesDir, RemoteTaskLog.FILE))
    /**
     * AI clients connected by token (name, which route, when last used), listed in "Let AI use Claire", each removable one by one.
     * The copy-connection instructions and the tokens handed to each AI at setup are also here; only digests are stored. Names aren't secret, so they're stored in plain text.
     */
    val tokenClients = com.wangzan101.mika.core.remote.TokenClients(
        load = { File(context.filesDir, TOKEN_CLIENTS_FILE).takeIf { it.isFile }?.readText() },
        save = { text -> com.wangzan101.mika.core.workspace.AtomicFiles.write(File(context.filesDir, TOKEN_CLIENTS_FILE), text.toByteArray(), durable = false) })
    private val endpoints = RemoteEndpoints(tasks, BuildConfig.VERSION_NAME, device = device.access, history = history, records = records, calls = calls, companion = companion,
        log = taskLog, tokenClients = tokenClients,
        // Tools for small applications: Get the port every time you request it. If you can’t get it, you just don’t have these tools.
        miniapps = {
            runCatching { com.wangzan101.mika.miniapp.MiniApps.get(context).port }
                .onFailure { MikaLog.w("McpRuntime", "mini apps unavailable over MCP", it) }.getOrNull()
        },
        // The .mikaapp handed over from the computer goes the same way as the import page (clear the binding, check the saver and test run, and check the imported data before copying it in), and the source record is imported.
        miniappInstall = { content ->
            com.wangzan101.mika.miniapp.MiniAppTransfer.install(context, content, com.wangzan101.mika.core.miniapp.AppOrigin.Imported)
        },
        protocol = McpEndpoint,
        // Messages handed over by other AIs go to the conversation front desk (same path as typing in Claire); files from the computer use the task API's chunked upload
        desk = com.wangzan101.mika.frontdesk.ExternalDeskEntry(context.applicationContext as com.wangzan101.mika.MikaApp, tasks.fileAccess?.uploads))
    /** Authorization for web-based AIs: authorization codes and the authorized list live here; the public address (from Tailscale or the gateway) is the authorization service's address. */
    val oauth = com.wangzan101.mika.core.remote.RemoteOAuth(
        issuer = { publicBase() },
        resourcePath = McpEndpoint.path,
        load = { runCatching { oauthStore?.load() }.onFailure { MikaLog.w("McpRuntime", "oauth store unreadable", it) }.getOrNull() },
        save = { text -> oauthStore?.save(text) })
    private val relayAccess = RemoteAccess(token = { if (relaySettings.config.value.enabled) settings.token() else null }, oauth = oauth, protocol = McpEndpoint,
        grants = { t -> if (relaySettings.config.value.enabled) tokenClients.grantFor(t) else null })
    // Screen-on and unlock follow only the single switch in phone operations (DeviceAccess decides itself), not set per connection mode
    private val relay = RelayClient(CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
        oauth.handle(req) ?: relayAccess.handle(req) { endpoints.handle(it) }
    })
    private val relayNetwork = RelayNetwork(context, relay::networkChanged)
    val relayState get() = relay.state

    private val tailscaleAccess = RemoteAccess(token = { if (tailscaleOn) settings.token() else null }, oauth = oauth, protocol = McpEndpoint,
        grants = { t -> if (tailscaleOn) tokenClients.grantFor(t) else null })
    /** "Use Tailscale": only available when this phone's architecture ships that binary (arm64); otherwise only the self-hosted gateway. */
    val tailscale: TailscaleNode? = File(context.applicationInfo.nativeLibraryDir, TailscaleNode.BINARY).takeIf { it.isFile }?.let { bin ->
        TailscaleNode(bin, File(context.noBackupFilesDir, "tailscale"), CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
            oauth.handle(req) ?: tailscaleAccess.handle(req) { endpoints.handle(it) }
        }, onError = { MikaLog.w(TAG, "tailscale link error", it) })
    }
    private val tailscaleNetwork = TailscaleNetwork(context) { tailscale?.networkChanged(it) }

    /** The remote page's "connection mode": use the chosen one if picked; otherwise gateway if a gateway is paired, else Tailscale. */
    val remoteMode: String get() = when {
        tailscale == null -> TailscaleSettings.GATEWAY
        else -> tailscaleSettings.config.value.mode ?: if (relaySettings.config.value.paired) TailscaleSettings.GATEWAY else TailscaleSettings.TAILSCALE
    }
    private val relayOn get() = remoteMode == TailscaleSettings.GATEWAY && relaySettings.config.value.enabled
    private val tailscaleOn get() = remoteMode == TailscaleSettings.TAILSCALE && tailscale != null && tailscaleSettings.config.value.on
    private val active get() = listen() != McpModes.Listen.Off || relayOn || tailscaleOn
    /** Remote access (per current connection mode) is on: the notification says remote. */
    internal val remoteOn get() = relayOn || tailscaleOn

    /** Public address web AIs connect to (no trailing slash): per current connection mode; null when not yet available (not paired, Tailscale not ready). */
    fun publicBase(): String? = if (remoteMode == TailscaleSettings.TAILSCALE)
        (tailscale?.state?.value as? TailscaleNode.State.Ready)?.url
    else relaySettings.config.value.gateway?.let { g -> runCatching { RelayGateway.parse(g).toString().removeSuffix("/") }.getOrNull() }

    fun setRemoteMode(mode: String) {
        tailscaleSettings.setMode(mode)
        apply()
    }

    fun setTailscaleEnabled(on: Boolean) {
        if (!on) { tailscaleNetwork.stop(); tailscale?.stop() }
        try { tailscaleSettings.setEnabled(on) } finally { if (!on) apply() }
        if (on) apply()
    }

    /** Log out of Tailscale: this phone leaves the user's Tailscale network, remote access turns off; authorizations were granted for this address, so revoke them too. */
    fun logoutTailscale() {
        tailscaleNetwork.stop()
        tailscale?.logout()
        tailscaleSettings.setEnabled(false)
        apply()
        oauth.revokeAll()
    }

    /** The most recently connected client and the last request; empty when not listening.*/
    val activity: RemoteActivity get() = if (active) endpoints.activity.value else RemoteActivity()

    /** Pairing only stores credentials; the user must enable remote access separately. */
    suspend fun pairRelay(gateway: String, code: String) {
        check(!relaySettings.config.value.paired) { "Unpair the previous gateway first" }
        val remote = RelayGateway(RelayGateway.parse(gateway), RelayGateway.http())
        val paired = remote.pair(code)
        try { relaySettings.save(paired) }
        catch (e: Exception) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { remote.unpair(paired.deviceToken) } }
            throw e
        }
    }

    fun setRelayEnabled(on: Boolean) {
        if (!on) { relayNetwork.stop(); relay.stop() }
        try { relaySettings.setEnabled(on) } finally { if (!on) apply() }
        if (on) apply()
    }

    suspend fun unpairRelay() {
        setRelayEnabled(false)
        relaySettings.pairing()?.let { RelayGateway(RelayGateway.parse(it.gateway), RelayGateway.http()).unpair(it.deviceToken) }
        relaySettings.clear()
        // Authorizations were granted for this gateway, so they don't carry over to another
        oauth.revokeAll()
    }

    fun listen(): McpModes.Listen = McpModes.listen(settings.enabled.value, usb.enabled.value)

    /** The switch on the settings page for the LAN mode. */
    fun setEnabled(on: Boolean) {
        settings.setEnabled(on)
        apply()
    }

    /** The switch on the settings page for the USB mode (toggling it from the computer over adb goes through the [McpService] action, the same set). */
    fun setUsbEnabled(on: Boolean) {
        if (on) usb.enable() else usb.disable()
        apply()
    }

    /** Change the listening port: store it, and rewrite the script that runs on the computer for the new port; if any connection is on, restart the service to rebind on the new port and republish the connection info. */
    fun setPort(port: Int) {
        settings.setPort(port)
        writeUsbScript()
        apply()
    }

    /** A switch changed: if any connection is still on, have the service listen again according to the new switches; if all are off, stop the service. */
    private fun apply() {
        if (active) ensureRunning() else {
            context.stopService(Intent(context, McpService::class.java))
            _state.value = McpServerState.Off
        }
    }

    /**
     * If any of them is on, bring the service up (if it is already running, make it re-align with the switches). Starting a foreground service from the background may be refused by the system; in that case record it as not started
     * and start it again the next time Claire's UI is opened.
     */
    fun ensureRunning() {
        if (!active) return
        runCatching { context.startForegroundService(Intent(context, McpService::class.java)) }
            .onFailure { e ->
                MikaLog.w(TAG, "could not start computer access service", e)
                _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            }
    }

    /**
     * Called by [McpService]: synchronizes local listening and the remote channel. Reuses the service when the listening scope is unchanged, and publishes the connection info when USB is on.
     * Returns false when neither local listening nor the remote channel is enabled or could be started.
     */
    @Synchronized internal fun sync(): Boolean {
        val want = listen()
        // A changed port must also rebind (RemoteHost binds an exact port; boundPort is the port actually being listened on)
        if (host != null && (hostListen != want || host!!.boundPort != settings.port)) stopListener()
        if (want == McpModes.Listen.Off) _state.value = McpServerState.Off
        val ok = want != McpModes.Listen.Off && (host != null || startServer(want))
        if (ok && usb.enabled.value) runCatching { usb.publish(host!!.boundPort) }.onFailure { MikaLog.w(TAG, "cannot write USB connection info", it) }
        else usb.unpublish()
        val remoteOn = relayOn
        if (remoteOn) {
            val pairing = relaySettings.pairing()
            if (pairing != null) { relayNetwork.start(); relay.start(pairing) }
            else { relayNetwork.stop(); relay.stop(); relaySettings.setEnabled(false) }
        } else { relayNetwork.stop(); relay.stop() }
        val tailscaleUp = tailscaleOn
        if (tailscaleUp) { tailscaleNetwork.start(); tailscale!!.start(tailscaleNetwork.current()) }
        else { tailscaleNetwork.stop(); tailscale?.stop() }
        return ok || remoteOn && relaySettings.config.value.enabled || tailscaleUp
    }

    private fun startServer(want: McpModes.Listen): Boolean {
        val network = want == McpModes.Listen.PrivateNetworks
        val h = RemoteHost(tasks, { if (settings.enabled.value) settings.token() else null }, settings.port, allowAllInterfaces = network,
            serverVersion = BuildConfig.VERSION_NAME, onError = { MikaLog.w(TAG, "computer access server error", it) },
            loopbackToken = usb::token, device = device.access, protocol = McpEndpoint, endpoints = endpoints, grants = tokenClients::grantFor)
        return try {
            h.start()
            host = h
            hostListen = want
            _state.value = McpServerState.Listening(h.boundPort)
            true
        } catch (e: Exception) {
            MikaLog.w(TAG, "could not listen on port ${settings.port}", e)
            _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            false
        }
    }

    @Synchronized internal fun stopServer() {
        relayNetwork.stop()
        relay.stop()
        tailscaleNetwork.stop()
        tailscale?.stop()
        stopListener()
    }

    private fun stopListener() {
        host?.stop()
        host = null
        hostListen = McpModes.Listen.Off
        if (_state.value is McpServerState.Listening) _state.value = McpServerState.Off
    }

    /** The "connect over USB" script for the computer to run: carries no secrets, written once when the app starts (skipped if external storage is unavailable). */
    fun writeUsbScript() {
        val dir = context.getExternalFilesDir(null) ?: return
        val f = File(dir, McpUsb.SCRIPT)
        val text = McpUsb.script(
            scriptPath = shortPath(f.absolutePath),
            helperScript = File(dir, HelperHandoff.USB_SCRIPT).absolutePath,
            infoPath = File(dir, McpUsb.INFO_FILE).absolutePath,
            component = "${context.packageName}/${McpService::class.java.name}",
            onAction = McpModes.ACTION_USB_ON, offAction = McpModes.ACTION_USB_OFF, port = settings.port,
        )
        if (runCatching { f.readText() }.getOrNull() == text) return
        check(AtomicFiles.write(f, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)) { "rename failed" }
    }

    /** The command to run on the computer (this is exactly what the settings page shows). */
    fun usbCommand(): String {
        val path = context.getExternalFilesDir(null)?.let { File(it, McpUsb.SCRIPT).absolutePath }
            ?: "/storage/emulated/0/Android/data/${context.packageName}/files/${McpUsb.SCRIPT}"
        return "adb shell sh " + shortPath(path)
    }

    /** Issue a new token for the AI to connect (when copying connection instructions, request headers, config, command-line token); [token] comes from [TokenClients.newToken]. */
    fun issueToken(token: String, source: String) = tokenClients.issue(token, source)

    /**
     * Remove an AI connected by token: its own token is invalidated on the spot. For those that previously shared a token, replace the shared token and disconnect them together (state this clearly on the page).
     * Web-based AI authorization is removed in [oauth].
     */
    fun removeTokenClient(id: String) {
        val c = tokenClients.clients.value.firstOrNull { it.id == id } ?: return
        when (c.kind) {
            com.wangzan101.mika.core.remote.TokenKind.Shared -> { settings.regenerate(); tokenClients.clearShared() }
            com.wangzan101.mika.core.remote.TokenKind.Own -> tokenClients.remove(id)
            com.wangzan101.mika.core.remote.TokenKind.Usb -> Unit
        }
    }

    companion object {
        private const val TAG = "MikaMcp"
        private const val TOKEN_CLIENTS_FILE = "token-clients.json"

        /** The master user's external storage is also called /sdcard in the shell; the commands shown to humans are shorthand (the same as the "launch from computer" script).*/
        private fun shortPath(path: String) = HelperHandoff.usbScriptCommand(path).removePrefix("adb shell sh ")

        /** Addresses the computer can connect to: LAN and private-network IPv4 addresses on interfaces that are up. */
        fun addresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && RemoteAccess.privateAddress(it) }
                .mapNotNull { it.hostAddress }
                .distinct()
        }.getOrDefault(emptyList())

        fun url(address: String, port: Int) = "http://$address:$port${McpRpc.PATH}"

        /** Config snippet for an MCP client on the computer: the URL plus an Authorization header. */
        fun clientConfig(url: String, token: String): String = """
            {
              "mcpServers": {
                "mika": {
                  "type": "http",
                  "url": "$url",
                  "headers": { "Authorization": "Bearer $token" }
                }
              }
            }
        """.trimIndent()
    }
}
