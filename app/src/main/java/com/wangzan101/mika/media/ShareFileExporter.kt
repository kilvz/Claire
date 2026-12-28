package com.wangzan101.mika.media

import android.content.Context
import com.wangzan101.mika.core.workspace.FileNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Before sharing, copies a file (image, video) from the workspace to "Downloads/Claire/share": the MediaStore content URI can be read by the receiving app,
 * with no FileProvider and no storage permission needed. The copy is independent, so the other side can still read it after the task ends and the workspace is cleaned up.
 */
class ShareFileExporter(private val context: Context) {
    suspend fun save(bytes: ByteArray, mime: String, name: String): ShareableFile =
        ByteArrayInputStream(bytes).use { save(it, mime, name) }

    /** Reads and writes as it goes, without loading the whole file into memory (videos can be hundreds of MB); deletes the half-written copy when the coroutine is cancelled. */
    suspend fun save(input: InputStream, mime: String, name: String): ShareableFile = withContext(Dispatchers.IO) {
        val display = FileNames.withExtension(name, shareExtension(mime))
        ShareableFile(MediaStoreWriter.shareCopies(context).copy(input, display, mime).uri, mime)
    }
}

/** Adds an extension to a shared file that has none, based on MIME; unknown images become png, videos mp4. */
internal fun shareExtension(mime: String): String {
    val type = mime.substringBefore('/').lowercase()
    return when (mime.substringAfter('/', "").lowercase()) {
        "jpeg", "jpg" -> "jpg"
        "webp" -> "webp"
        "gif" -> "gif"
        "png" -> "png"
        "webm" -> "webm"
        "quicktime" -> "mov"
        "x-matroska" -> "mkv"
        "3gpp" -> "3gp"
        "mp4" -> "mp4"
        else -> if (type == "video") "mp4" else "png"
    }
}
