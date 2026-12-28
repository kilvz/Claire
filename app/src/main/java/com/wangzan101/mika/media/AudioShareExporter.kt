package com.wangzan101.mika.media

import android.content.Context
import com.wangzan101.mika.cap.audio.audioExtension
import com.wangzan101.mika.core.workspace.FileNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/**
 * Before sharing, copies the audio from the workspace to "Downloads/Claire/share": the MediaStore content URI can be read by the receiving app,
 * with no FileProvider or storage permission needed. The copy is independent, so the other side can still read it after the task ends and the workspace is cleaned up.
 */
class AudioShareExporter(private val context: Context) {
    suspend fun save(bytes: ByteArray, mime: String, name: String): ShareableFile = withContext(Dispatchers.IO) {
        val display = FileNames.withExtension(name, audioExtension(mime))
        ShareableFile(MediaStoreWriter.shareCopies(context).copy(ByteArrayInputStream(bytes), display, mime).uri, mime)
    }
}
