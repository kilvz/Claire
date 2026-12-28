package com.wangzan101.mika.cap.audio

import android.content.Context
import com.wangzan101.mika.core.model.SavedAudio
import com.wangzan101.mika.core.workspace.FileNames
import com.wangzan101.mika.media.MediaStoreWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/** Saves a piece of audio to the phone's "Music/Claire" (see [MediaStoreWriter]). */
class AudioExporter(private val context: Context) {
    suspend fun save(bytes: ByteArray, mime: String, name: String): SavedAudio = withContext(Dispatchers.IO) {
        val writer = MediaStoreWriter.music(context)
        val display = FileNames.withExtension(name, audioExtension(mime))
        val uri = writer.copy(ByteArrayInputStream(bytes), display, mime).uri
        val actual = writer.displayName(uri) ?: display
        SavedAudio("${writer.directory}/$actual", uri.toString(), bytes.size.toLong())
    }
}

/** Audio without an extension gets one from its MIME; unrecognized ones default to wav. */
internal fun audioExtension(mime: String): String = when (mime.substringAfter('/', "").lowercase()) {
    "mpeg", "mp3" -> "mp3"
    "ogg", "opus" -> "ogg"
    "aac" -> "aac"
    "flac" -> "flac"
    else -> "wav"
}
