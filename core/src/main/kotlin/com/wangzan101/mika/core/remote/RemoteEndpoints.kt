package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.device.DeviceAccess
import com.wangzan101.mika.core.mcp.McpRpc
import com.wangzan101.mika.core.mcp.McpTaskTools
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    /** The user paused Claire: the MCP and CLI APIs share this one flag ([refuseRemote]). */
    private val paused: com.wangzan101.mika.core.run.PauseFlag = com.wangzan101.mika.core.run.PauseFlag.Never,
    /**Remote task record: record one task for each task opened by the computer (which road it took, where it came from, what to do).*/
    private val log: RemoteTaskLog? = null,
    /**Mini application (Design Draft §13): Each time a request is made for instant access, null is given when the main switch is turned off, and the mika_miniapp_* tools will not appear.*/
    private val miniapps: () -> com.wangzan101.mika.core.miniapp.MiniAppPort? = { null },
    /**Install a .mikaapp (same path as the import page); when null, there is no mika_miniapp_import.*/
    private val miniappInstall: (suspend (com.wangzan101.mika.core.miniapp.PackageContent) -> com.wangzan101.mika.core.miniapp.InstallResult)? = null,
) {
    private val companionApi = companion?.let(::CompanionApi)
    private val clients = LinkedHashMap<String, Long>()
    private val mutable = MutableStateFlow(RemoteActivity())
    val activity = mutable.asStateFlow()

    fun handle(req: HttpRequest, deviceAccess: Boolean = true, historyAccess: Boolean = true): HttpResponse {
        // Relay adapters do not carry the phone's bearer token. They still get one isolated task namespace,
        // never the internal unscoped view and never local history.
        val owner = req.accessOwner ?: "relay"
        val scopedTasks = tasks.scope(owner).let { scoped ->
            log?.let { RemoteTaskLog.origin(req).let { (via, from) -> LoggedRemoteTasks(scoped, it, via, from) } } ?: scoped
        }
        val service = RemoteTaskService(scopedTasks, records = records?.scope(owner), paused = paused)
        val rpc = McpRpc(McpTaskTools(service, device.takeIf { deviceAccess }, calls.takeIf { deviceAccess }, miniapps(), miniappInstall), serverVersion) { _, name -> seen(req, name) }
        if (req.path == McpRpc.PATH) return rpc.handle(req)
        if (req.path == RemoteTaskApi.ROOT || req.path.startsWith("${RemoteTaskApi.ROOT}/")) {
            seen(req, req.header("x-mika-client")?.take(64))
            if (companionApi != null && CompanionApi.owns(req.path)) return companionApi.handle(req)
            val api = RemoteTaskApi(service, serverVersion, device.takeIf { deviceAccess }, history.takeIf { historyAccess }, companion = companion != null)
            return api.handle(req)
        }
        return RemoteTaskApi.error(404, "not_found", "No such endpoint")
    }

    /**
     *Recent connections are recorded according to "Where they come from": the local monitoring is the other party's address; what is forwarded by the gateway is the caller seen by the gateway ([HttpRequest.source], `relay|…`),
     *It is the same as the method of identifying the source of remote task records, so different callers are each counted as a client, and they will not all be crowded on the same fake address.。
     */
    private fun seen(req: HttpRequest, name: String?) {
        val now = clock()
        synchronized(this) {
            val who = req.source
            val key = if (name != null) "$who|$name" else clients.keys.lastOrNull { it.startsWith("$who|") } ?: "$who|"
            clients.remove(key); clients[key] = now
            clients.entries.removeAll { now - it.value > RemoteHost.RECENT_MS }
            mutable.value = RemoteActivity(clients.size, now)
        }
    }
}
