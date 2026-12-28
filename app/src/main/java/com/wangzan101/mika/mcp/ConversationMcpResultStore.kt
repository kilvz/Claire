package com.wangzan101.mika.mcp

import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.core.cap.mcp.McpResultStore
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.workspace.SandboxPaths
import java.util.UUID

/**
 * Long results from external MCP tools and binaries in results (images, audio, files) are written into the current task workspace; the model can read them with tools like read_file.
 * Only `mcp-results/` is written, and only safe characters are kept for server/tool in the file name.
 */
class ConversationMcpResultStore(
    private val dirs: SandboxDirs,
    private val workspace: WorkspaceKey,
) : McpResultStore {
    constructor(dirs: SandboxDirs, conversationId: String) : this(dirs, WorkspaceKey.Conversation(conversationId))

    override fun save(serverId: String, toolName: String, content: String): String =
        write(serverId, toolName, "txt", content.toByteArray(Charsets.UTF_8))

    override fun saveBytes(serverId: String, toolName: String, bytes: ByteArray, mimeType: String): String =
        write(serverId, toolName, extension(mimeType), bytes)

    private fun write(serverId: String, toolName: String, ext: String, bytes: ByteArray): String {
        val ws = dirs.workspace(workspace)
        dirs.ensureBindSources(ws)
        val server = serverId.replace(Regex("[^A-Za-z0-9_-]"), "_").takeWhole(40)
        val tool = toolName.replace(Regex("[^A-Za-z0-9_-]"), "_").takeWhole(40)
        val rel = "mcp-results/$server-$tool-${UUID.randomUUID()}.$ext"
        dirs.gate.createNew(ws, rel).use { it.write(bytes) }
        return "${SandboxPaths.WORKSPACE}/$rel"
    }

    companion object {
        private val EXTENSIONS = mapOf(
            "image/png" to "png", "image/jpeg" to "jpg", "image/jpg" to "jpg", "image/webp" to "webp",
            "image/gif" to "gif", "image/svg+xml" to "svg", "image/bmp" to "bmp",
            "audio/mpeg" to "mp3", "audio/mp3" to "mp3", "audio/wav" to "wav", "audio/x-wav" to "wav",
            "audio/ogg" to "ogg", "audio/webm" to "webm", "audio/mp4" to "m4a", "audio/aac" to "aac", "audio/flac" to "flac",
            "application/pdf" to "pdf", "application/zip" to "zip", "application/json" to "json",
            "text/plain" to "txt", "text/csv" to "csv", "text/html" to "html",
        )

        /** Gives an extension by mime so tools like read_file / image viewing / playback can recognise the type; unknown types use bin. */
        internal fun extension(mimeType: String): String =
            EXTENSIONS[mimeType.substringBefore(';').trim().lowercase()] ?: "bin"
    }
}
