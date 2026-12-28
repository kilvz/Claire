package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.core.workspace.FileNames
import android.content.Context
import android.net.Uri
import com.wangzan101.mika.media.MediaStoreWriter
import com.wangzan101.mika.media.Mimes
import com.wangzan101.mika.core.workspace.GatedFile
import com.wangzan101.mika.core.workspace.SandboxError
import com.wangzan101.mika.core.cap.sandbox.ShareRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.security.MessageDigest

class FileTooLarge(val bytes: Long) : Exception("file is larger than ${ShareRules.MAX_BYTES shr 20} MB")

/** Save a file from the workspace to the phone's "Downloads/Claire" (MediaStore, no storage permission required). */
class ShareExporter(private val context: Context) {
    /**
     * [file] has already been verified by the gate (opened once without following links, and confirmed by handle to be inside its own workspace, a regular file with exactly one hard link);
     * here the size is additionally checked to be at most 100 MB, and then the copy is made from that same handle. If the file is swapped for a link or another file after the check, nothing outside can still be read.
     * Returns the exported file, whose savedAs is "Download/Claire/<actual name>" (the system appends a sequence number on a name collision); Claire's private paths are never handed out.
     */
    suspend fun export(file: GatedFile, requestedName: String): SharedFile = withContext(Dispatchers.IO) {
        if (!ShareRules.plainName(requestedName)) throw SandboxError("invalid_arguments", "name: must be a plain file name", recoverable = true)
        val name = FileNames.fit(requestedName)
        if (file.size > ShareRules.MAX_BYTES) throw FileTooLarge(file.size)
        copyOut(file.input(), name)
    }

    /** User taps "Save to phone": copy a file from Claire (attached in the conversation) into "Downloads/Claire". */
    suspend fun exportUri(uri: Uri, requestedName: String): SharedFile = withContext(Dispatchers.IO) {
        val name = FileNames.fit(requestedName.takeIf(ShareRules::plainName) ?: "file")
        val input = context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("cannot open $uri")
        input.use { copyOut(it, name) }
    }

    private suspend fun copyOut(input: InputStream, name: String): SharedFile {
        val writer = MediaStoreWriter.downloads(context)
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        // Once the conversation is closed (task cancelled, command finished) stop writing; if the file grew after the check, the same limit applies
        val uri = writer.copy(input, name, Mimes.ofName(name)) { buf, n ->
            size += n
            if (size > ShareRules.MAX_BYTES) throw FileTooLarge(size)
            digest.update(buf, 0, n)
        }.uri
        val actual = writer.displayName(uri) ?: name
        return SharedFile(actual, size, "${writer.directory}/$actual", uri.toString(), digest.digest().joinToString("") { "%02x".format(it) })
    }
}
