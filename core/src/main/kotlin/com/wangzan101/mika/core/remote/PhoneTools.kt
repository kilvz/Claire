package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.calls.PhoneCallPort
import com.wangzan101.mika.core.device.DeviceAccess
import com.wangzan101.mika.core.miniapp.InstallResult
import com.wangzan101.mika.core.miniapp.MiniAppPort
import com.wangzan101.mika.core.miniapp.PackageContent
import kotlinx.serialization.json.JsonObject

/** One tool for the computer to use: name, description, parameter JSON Schema, whether read-only. MCP's tools/list and the HTTP API share the same one. */
data class RemoteTool(val name: String, val description: String, val schema: JsonObject, val readOnly: Boolean)

/** Tool arguments are wrong: MCP returns a tool error, the HTTP API returns 400 invalid_argument. */
class RemoteToolError(message: String) : Exception(message)

/**
 * Phone capabilities the computer can use directly outside tasks: wake/unlock screen, calls, mini apps. MCP (`mika_*` tools) and the HTTP API (`/api/v1/device`,
 * `/calls`, `/miniapps`, used by the CLI) call this same set; parameter names, validation and results are identical, no separate implementation on either side.
 * When a capability isn't passed in (e.g. going through the gateway with screen capability off), the corresponding tool doesn't exist.
 */
class PhoneTools(
    device: DeviceAccess? = null,
    calls: PhoneCallPort? = null,
    miniapps: MiniAppPort? = null,
    /** Install a .mikaapp (same path as the import page); when null there is no mika_miniapp_import. */
    miniappInstall: (suspend (PackageContent) -> InstallResult)? = null,
) {
    private val deviceTools = device?.let(::DeviceTools)
    private val callTools = calls?.let(::CallTools)
    private val miniAppTools = miniapps?.let { MiniAppTools(it, miniappInstall) }

    val tools: List<RemoteTool> = deviceTools?.tools.orEmpty() + callTools?.tools.orEmpty() + miniAppTools?.tools.orEmpty()

    fun has(name: String) = tools.any { it.name == name }

    /** Throws [RemoteToolError] on bad arguments. */
    suspend fun call(name: String, args: JsonObject): JsonObject {
        return when {
            deviceTools?.tools?.any { it.name == name } == true -> deviceTools.call(name, args)
            callTools?.tools?.any { it.name == name } == true -> callTools.call(name, args)
            miniAppTools?.tools?.any { it.name == name } == true -> miniAppTools.call(name, args)
            else -> throw RemoteToolError("Unknown tool: $name")
        }
    }

    companion object {
        /** Path on the HTTP API (under /api/v1) → method and the MCP tool of the same name. */
        val HTTP_ROUTES: Map<String, Pair<String, String>> = mapOf(
            "/device/wake" to ("POST" to DeviceTools.WAKE),
            "/device/unlock" to ("POST" to DeviceTools.UNLOCK),
            "/calls" to ("GET" to CallTools.STATE),
            "/calls/dial" to ("POST" to CallTools.DIAL),
            "/calls/answer" to ("POST" to CallTools.ANSWER),
            "/calls/hangup" to ("POST" to CallTools.HANGUP),
            "/calls/takeover" to ("POST" to CallTools.TAKEOVER),
            "/miniapps" to ("GET" to MiniAppTools.LIST),
            "/miniapps/authoring" to ("GET" to MiniAppTools.AUTHORING),
            "/miniapps/open" to ("POST" to MiniAppTools.OPEN),
            "/miniapps/query" to ("POST" to MiniAppTools.QUERY),
            "/miniapps/run" to ("POST" to MiniAppTools.RUN),
            "/miniapps/save" to ("POST" to MiniAppTools.SAVE),
            "/miniapps/import" to ("POST" to MiniAppTools.IMPORT),
        )
    }
}
