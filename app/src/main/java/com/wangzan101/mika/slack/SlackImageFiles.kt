package com.wangzan101.mika.slack

import android.content.Context
import android.net.Uri
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.Attachments
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.channel.PreparedInboundImage
import com.wangzan101.mika.channel.inboundImageExtension
import com.wangzan101.mika.channel.prepareInboundImage
import com.wangzan101.mika.channel.withInboundExtension
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.core.cap.slack.SlackApi
import com.wangzan101.mika.core.cap.slack.SlackMessage
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.workspace.SandboxTree
import com.wangzan101.mika.core.workspace.WorkspaceFileGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.min

interface SlackImages {
    suspend fun saveIncoming(botToken: String, message: SlackMessage, peer: ChannelPeer, maxBytes: Long): List<SavedSlackImage>
    suspend fun verify(peer: ChannelPeer, image: Delivery.Image): Boolean
    suspend fun read(peer: ChannelPeer, image: Delivery.Image): ByteArray
}

data class SavedSlackImage(
    val workspacePath: String,
    val bytes: Long,
)

class StoredSlackImages(
    private val tempDir: File,
    private val workspace: (String) -> File,
    private val gate: WorkspaceFileGate,
    private val tree: SandboxTree,
    private val download: suspend (String, String, Long) -> ByteArray,
    private val maxDownloadBytes: () -> Long,
    private val room: (String) -> Boolean,
    private val openExport: (String) -> InputStream?,
    /**Shrink it to the image budget of read_file (5 MiB) before storing it in the database, and take the first frame of GIF.*/
    private val prepare: (ByteArray, String) -> PreparedInboundImage = ::prepareInboundImage,
) : SlackImages {

    override suspend fun saveIncoming(
        botToken: String,
        message: SlackMessage,
        peer: ChannelPeer,
        maxBytes: Long,
    ): List<SavedSlackImage> = withContext(Dispatchers.IO) {
        val imageFiles = message.files.filter { it.isImage() }
        if (imageFiles.isEmpty()) return@withContext emptyList()
        if (!room(peer.threadId)) throw IOException("Not enough space for images")
        val limit = min(maxBytes, maxDownloadBytes()).coerceAtLeast(1L)
        val batch = File(tempDir, "receive-${UUID.randomUUID()}")
        if (!batch.mkdirs()) throw IOException("Cannot stage images")
        try {
            val sources = mutableListOf<Pair<String, File>>()
            for ((index, f) in imageFiles.withIndex()) {
                currentCoroutineContext().ensureActive()
                val url = f.urlPrivateDownload?.takeIf { it.isNotBlank() } ?: f.urlPrivate.orEmpty()
                if (url.isBlank()) continue
                val bytes = download(botToken, url, limit)
                if (bytes.isEmpty() || bytes.size.toLong() > limit) continue
                val prepared = prepare(bytes, inboundImageExtension(f.mimetype, f.name))
                currentCoroutineContext().ensureActive()
                val safeName = "slack_${withInboundExtension(sanitizeFilename(f.id.ifBlank { index.toString() }, f.name), prepared.extension)}"
                //The temporary file is only named with the serial number in the batch, and is completely isolated from the characters and length of file.id / file name to avoid overwriting the same name or being unable to write if it is too long.
                //The workspace naming is still given by safeName to withTaskFiles numbering.
                val staged = File(batch, "img_$index").apply { writeBytes(prepared.bytes) }
                sources += safeName to staged
            }
            if (sources.isEmpty()) return@withContext emptyList()
            val taskContext = currentCoroutineContext()
            Attachments.withTaskFiles(sources, workspace(peer.threadId), gate, tree, { room(peer.threadId) }) { stored ->
                taskContext.ensureActive()
                stored.map { (path, size) -> SavedSlackImage(path, size) }
            }
        } finally {
            batch.deleteRecursively()
        }
    }

    override suspend fun verify(peer: ChannelPeer, image: Delivery.Image): Boolean = withContext(Dispatchers.IO) {
        val relative = image.uri.removePrefix("/workspace/").trimStart('/')
        if (relative.startsWith("inbox/")) {
            val root = workspace(peer.threadId)
            return@withContext runCatching {
                gate.openRead(root, relative, under = "inbox").use { file ->
                    val bytes = file.read(0, file.size.toInt())
                    val hex = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                    file.size == image.size && (image.sha256 == null || hex.equals(image.sha256, ignoreCase = true))
                }
            }.getOrDefault(false)
        }
        image.uri.startsWith("content://") && image.size > 0L
    }

    override suspend fun read(peer: ChannelPeer, image: Delivery.Image): ByteArray = withContext(Dispatchers.IO) {
        if (image.uri.startsWith("content://")) {
            return@withContext openExport(image.uri)?.use { it.readBytes() }
                ?: throw IOException("Cannot read exported Slack image: ${image.uri}")
        }
        val relative = image.uri.removePrefix("/workspace/").trimStart('/')
        gate.openRead(workspace(peer.threadId), relative, under = "inbox").use { file ->
            file.read(0, file.size.toInt())
        }
    }

    private fun sanitizeFilename(prefix: String, raw: String): String {
        //The prefix is ​​also cleaned and length-limited: the normal Slack file.id is very short, and truncated to 32 characters not only retains the distinction, but also ensures that the entire string is not too long and does not include path separators.
        val safePrefix = prefix.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.')
            .ifBlank { "file" }.take(32)
        val clean = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.').ifBlank { "img.jpg" }
        //Only the cleaned file name itself is truncated, leaving space for a unique prefix; truncating the entire string will lose the file.id prefix, causing files with the same name to overwrite each other.
        val room = (64 - safePrefix.length - 1).coerceAtLeast(1)
        return "${safePrefix}_${clean.takeLast(room)}"
    }
}

internal fun androidSlackImages(
    context: Context,
    api: SlackApi,
    maxDownloadBytes: () -> Long,
): SlackImages {
    val dirs = SandboxDirs(context)
    val sandbox = AndroidSandbox(context, SandboxState.get(context))
    return StoredSlackImages(
        tempDir = File(context.cacheDir, "slack-images"),
        workspace = { thread -> dirs.workspace(WorkspaceResolver.resolveFor(context, thread)) },
        gate = dirs.gate,
        tree = dirs.tree,
        download = { token, url, limit -> api.downloadPrivateFile(token, url, limit) },
        maxDownloadBytes = maxDownloadBytes,
        room = { thread -> sandbox.hasRoom(WorkspaceResolver.resolveFor(context, thread)) },
        openExport = { uri -> context.contentResolver.openInputStream(Uri.parse(uri)) },
    )
}
