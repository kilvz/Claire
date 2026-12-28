package com.wangzan101.mika.chat

import com.wangzan101.mika.core.workspace.FileNames
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.wangzan101.mika.cap.sandbox.FileTooLarge
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.cap.sandbox.ShareRules
import com.wangzan101.mika.core.workspace.GatedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.util.UUID

/**
 * Files a task hands to the user, kept in the conversation: Claire's private directory files/conversation-files/<conversation>/<random>/<name>,
 * opened via [AttachFilesProvider]'s read-only URI in the conversation's file card, the sidebar "Files" and the viewer page.
 * Not placed in the phone's "Downloads" folder; only exported separately when the user taps "Save to phone" or explicitly asks to save (see [ShareExporter]).
 * History branches share the same read-only URI; cleanup must also keep files that remote task receipts may still read.
 */
object KeptFiles {
    /** Matches the name in attach_files.xml. */
    private const val PATH_NAME = "kept"
    private const val DIR = "conversation-files"

    private fun root(context: Context) = File(context.filesDir, DIR)

    private fun dirOf(context: Context, conversationId: String) = dirOf(root(context), conversationId)

    private fun dirOf(root: File, conversationId: String) = File(root, safe(conversationId))

    /** The conversation id is only used as a directory name: separators and leading dots are stripped, so it can't escape to another directory. */
    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "_" }

    /** Copies the gate-verified [file] (same handle) into the conversation; the returned [SharedFile] has no savedAs (not in "Downloads"). */
    suspend fun keep(context: Context, conversationId: String, file: GatedFile, requestedName: String): SharedFile = withContext(Dispatchers.IO) {
        val name = FileNames.fit(requestedName)
        if (file.size > ShareRules.MAX_BYTES) throw FileTooLarge(file.size)
        val dir = File(dirOf(context, conversationId), UUID.randomUUID().toString()).apply { mkdirs() }
        val target = File(dir, name)
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        try {
            file.input().use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > ShareRules.MAX_BYTES) throw FileTooLarge(size)
                        out.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                    }
                }
            }
            val uri = FileProvider.getUriForFile(context, AttachFilesProvider.authority(context.packageName), target)
            SharedFile(name, size, "", uri.toString(), digest.digest().joinToString("") { "%02x".format(it) })
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        }
    }

    internal fun history(context: Context) = History(root(context), AttachFilesProvider.authority(context.packageName))

    /** Only recognises URIs FileProvider generates in the private files directory; cleanup does not follow links. */
    internal class History(private val root: File, private val authority: String) {
        fun file(uri: String): File? {
            if (!uri.startsWith("content://$authority/")) return null
            val path = runCatching { URI(uri).path }.getOrNull() ?: return null
            val parts = path.split('/')
            if (parts.size != 5 || parts[1] != PATH_NAME || safe(parts[2]) != parts[2] ||
                !isFileFolder(parts[3]) || !ShareRules.plainName(parts[4])) return null
            val candidate = File(root.canonicalFile, parts.drop(2).joinToString("/"))
            return candidate.takeIf { it.canonicalFile == it }
        }

        fun owned(conversationId: String): List<File> {
            val dir = dirOf(root.canonicalFile, conversationId)
            if (dir.canonicalFile != dir) return emptyList()
            return dir.listFiles().orEmpty()
                .filter { isFileFolder(it.name) && Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) }
                .flatMap { it.listFiles().orEmpty().filter { f -> Files.isRegularFile(f.toPath(), NOFOLLOW_LINKS) } }
        }

        fun ownerId(file: File): String = file.parentFile!!.parentFile!!.name

        fun isOwnedBy(file: File, conversationId: String): Boolean = ownerId(file) == safe(conversationId)

        fun delete(file: File) {
            if (Files.deleteIfExists(file.toPath())) {
                file.parentFile?.let { folder ->
                    if (folder.delete()) folder.parentFile?.delete()
                }
            }
        }

        private fun isFileFolder(name: String): Boolean =
            runCatching { UUID.fromString(name).toString() == name }.getOrDefault(false)
    }

    /** Whether [uri] is a file kept in the conversation (not yet saved to the phone). */
    fun isKept(context: Context, uri: Uri): Boolean =
        uri.scheme == "content" && uri.authority == AttachFilesProvider.authority(context.packageName) &&
            uri.pathSegments.firstOrNull() == PATH_NAME
}
