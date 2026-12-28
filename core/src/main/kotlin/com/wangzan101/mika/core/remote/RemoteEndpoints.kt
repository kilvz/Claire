package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.device.DeviceAccess
import com.wangzan101.mika.core.model.takeWhole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Another protocol entry behind the same gate as the task API (MCP for computers, implemented in core/mcp). remote only forwards by [path] and does not know the protocol itself;
 * the task service and phone tools handed to it are the same ones used by the task API.
 */
interface ProtocolEndpoint {
    val path: String
    /** When the gate ([RemoteAccess]) rejects a request on this path, return the error in this protocol's format. */
    fun rejected(status: Int, message: String, headers: Map<String, String>): HttpResponse
    /** [desk]: the path for messages handed over by other AIs to enter the conversation front desk (null when the phone is not connected); [onClient]: the client name reported by the other side, recorded in recent connections. */
    fun handle(
        req: HttpRequest, service: RemoteTaskService, phone: PhoneTools, desk: ExternalDesk?, serverVersion: String, onClient: (String?) -> Unit,
    ): HttpResponse
}

/**
 * Every HTTP and MCP request builds its task service from the same authenticated ownership, so no protocol path can bypass task, file or export
 * permissions. The read-only web console ([RemoteCompanion]) sits alongside the task API and likewise goes through the authentication entry here.
 */
class RemoteEndpoints(
    private val tasks: RemoteTasks,
    private val serverVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val device: DeviceAccess? = null,
    private val history: RemoteHistory? = null,
    private val records: RunExportSource? = null,
    private val calls: com.wangzan101.mika.core.calls.PhoneCallPort? = null,
    private val companion: RemoteCompanion? = null,
    /**Remote task record: record one task for each task opened by the computer (which road it took, where it came from, what to do).*/
    private val log: RemoteTaskLog? = null,
    /**Mini application (Design Draft §13): Each time a request is made for instant access, null is given when the main switch is turned off, and the mika_miniapp_* tools will not appear.*/
    private val miniapps: () -> com.wangzan101.mika.core.miniapp.MiniAppPort? = { null },
    /**Install a .mikaapp (same path as the import page); when null, there is no mika_miniapp_import.*/
    private val miniappInstall: (suspend (com.wangzan101.mika.core.miniapp.PackageContent) -> com.wangzan101.mika.core.miniapp.InstallResult)? = null,
    /** Parallel MCP entry; when null, only the task API exists. */
    private val protocol: ProtocolEndpoint? = null,
    /** Messages handed over by other AIs via MCP enter the conversation front desk; when null, MCP is the legacy task tools. */
    private val desk: ExternalDesk? = null,
    /** AIs connecting with an access token are recorded here (so the AI page can list them); when null, nothing is recorded. */
    private val tokenClients: TokenClients? = null,
) {
    private val companionApi = companion?.let(::CompanionApi)
    private val clients = LinkedHashMap<String, Long>()
    /** The most recent name reported by each client ([HttpRequest.connection]): the older MCP only reports it at handshake, later requests are recognised by it. */
    private val names = LinkedHashMap<String, String>()
    private val mutable = MutableStateFlow(RemoteActivity())
    val activity = mutable.asStateFlow()

    fun handle(req: HttpRequest, deviceAccess: Boolean = true): HttpResponse {
        // Relay adapters do not carry the phone's bearer token. They still get one isolated task namespace,
        // never the internal unscoped view.
        val owner = req.accessOwner ?: "relay"
        val scopedTasks = tasks.scope(owner).let { scoped ->
            log?.let { RemoteTaskLog.origin(req).let { (via, from) -> LoggedRemoteTasks(scoped, it, via, from) } } ?: scoped
        }
        val service = RemoteTaskService(scopedTasks, records = records?.scope(owner))
        // Screen wake/calls/mini apps: MCP tools and HTTP endpoints share the same instance
        val phone = PhoneTools(device.takeIf { deviceAccess }, calls.takeIf { deviceAccess }, miniapps(), miniappInstall)
        if (protocol != null && req.path == protocol.path) return protocol.handle(req, service, phone, desk, serverVersion) { seen(req, it) }
        if (req.path == RemoteTaskApi.ROOT || req.path.startsWith("${RemoteTaskApi.ROOT}/")) {
            seen(req, req.header("x-mika-client")?.takeWhole(64))
            if (companionApi != null && CompanionApi.owns(req.path)) return companionApi.handle(req)
            val api = RemoteTaskApi(service, serverVersion, device.takeIf { deviceAccess }, history, companion = companion != null, phone = phone)
            return api.handle(req)
        }
        return RemoteTaskApi.error(404, "not_found", "No such endpoint")
    }

    /** Recent connections are recorded by [HttpRequest.connection]: prefer the individual token, otherwise distinguish by origin and User-Agent. */
    private fun seen(req: HttpRequest, name: String?) {
        val now = clock()
        val known = synchronized(this) {
            val conn = req.connection
            if (name != null) { names.remove(conn); names[conn] = name; if (names.size > 256) names.keys.firstOrNull()?.let(names::remove) }
            val known = name ?: names[conn]
            val key = req.grantKey ?: "$conn|${known.orEmpty()}"
            clients.remove(key); clients[key] = now
            clients.entries.removeAll { now - it.value > RemoteHost.RECENT_MS }
            mutable.value = RemoteActivity(clients.size, now)
            known
        }
        // Those arriving with a token (web AI authorisation is recorded separately) are recorded in "connected AIs": own tokens are recorded by token;
        // shared tokens and USB are recorded by name; if the name is not yet known (the other side has not handshaken again after the phone restarted), skip this time
        if (req.accessClient == null && req.accessOwner != null)
            // An own token already identifies which AI it is: use only the name reported by this request itself, and do not overwrite what it recorded with a name guessed from the same origin
            tokenClients?.seen(if (req.accessGrant != null) name else known, RemoteTaskLog.origin(req).first, req.accessGrant,
                usb = req.accessOwner == RemoteOwnership.USB)
    }
}
