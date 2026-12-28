package com.wangzan101.mika.cap.phonedata

import android.content.Context
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.wangzan101.mika.media.MediaStoreWriter
import com.wangzan101.mika.shell.shellCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Record the sound being played by the mobile phone: the built-in assistant records as shell (see ShellSystemAudio), here save the WAV into "Music/Claire"」,
 * The model then uses copy_media_to_workspace to copy it into the workspace for transcription. When the assistant is absent, report unavailable truthfully; nothing else is affected.
 */
internal class SystemAudioData(private val context: Context, private val broker: ShellBroker) {
    suspend fun record(args: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val seconds = (args.i("seconds") ?: 15).coerceIn(1, 600)
        val shell = broker.helper()
            ?: return@withContext failResult("shell_unavailable", "Recording phone sound needs the built-in helper (wireless debugging or Shizuku), which is not running.")
        val info = Bundle()
        val fd = shellCall("recordSystemAudio", null) { shell.recordSystemAudio(seconds, info) }
            ?: return@withContext failResult("system_audio_unavailable",
                "Android did not allow recording the phone's sound: ${info.getString("error") ?: "unknown reason"}.")
        val name = "system-audio-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".wav"
        val writer = MediaStoreWriter.music(context)
        val uri = writer.create(name, "audio/wav")
            ?: return@withContext failResult("save_failed", "Could not create the audio file in Music/Claire.").also { fd.close() }
        val bytes = try {
            val copied = ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                writer.resolver.openOutputStream(uri)!!.use { out -> input.copyTo(out) }
            }
            writer.publish(uri)
            copied
        } catch (e: Throwable) {
            // Don't leave an empty shell if the write failed
            writer.discard(uri)
            throw e
        }
        okResult {
            put("name", name)
            put("uri", uri.toString()); put("bytes", bytes); put("seconds", seconds)
            put("source", info.getString("source"))
            if (info.getString("source") == "submix") put("note", "Recorded through the audio mix; the speaker may have been silent while recording.")
            if (bytes <= 44 + seconds * 4L * 441) put("note", "The recording is nearly silent: nothing was playing, or the app playing does not allow capture.")
            put("next", "To transcribe, use copy_media_to_workspace with the returned uri, then call audio_transcribe.")
        }
    }
}
