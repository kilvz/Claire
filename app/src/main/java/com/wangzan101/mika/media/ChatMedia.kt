package com.wangzan101.mika.media

import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.web.UploadStaging
import com.wangzan101.mika.core.workspace.SandboxPaths
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Things the chat page keeps on-device: audio and video generated in the workspace, spoken answers, video card covers. One instance per process, held by [MikaApp.chatMedia].
 */
class ChatMedia(private val app: MikaApp) {

    /** Play an audio clip from the workspace (a generated result); does nothing if it can't be read. */
    suspend fun playWorkspaceAudio(conversationId: String, path: String) {
        val prefix = SandboxPaths.WORKSPACE + "/"
        if (!path.startsWith(prefix)) return
        val rel = path.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return
        val bytes = withContext(Dispatchers.IO) {
            try {
                val dirs = SandboxDirs(app)
                val key = app.workspaceResolver.resolve(conversationId)
                dirs.tree.shared {
                    dirs.gate.openRead(dirs.workspace(key), rel).use { g ->
                        if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } ?: return
        val mime = Mimes.ofName(path)
            ?.takeIf { it.startsWith("audio/") } ?: "audio/wav"
        app.voicePlayer.play(bytes, mime)
    }

    /** Synthesize a sentence and play it on-device; skipped when disabled or not configured, failures are left for the chat page to display. */
    suspend fun speak(
        text: String,
        synthesize: suspend (String) -> Unit = { words ->
            readAloud(
                words,
                app.voiceSettings,
                app,
                VoiceModelEnvironment.get(app).tts,
                play = { model, requests, streaming -> app.voicePlayer.playRequests(model, requests, streaming) },
            )
        },
    ) = synthesize(text)

    /**
     * Open a workspace video in the system player: copied to a cache staging area through the gate before handing it off; the workspace itself is not exposed.
     * The staging area keeps only the latest copy (the previous one is deleted when playing another), the rest is cleared at startup.
     */
    suspend fun playWorkspaceVideo(conversationId: String, path: String) {
        val dirs = SandboxDirs(app)
        val root = File(app.cacheDir, VIDEO_PLAY_DIR)
        val staging = UploadStaging(
            root,
            dirs.gate,
            maxFileBytes = AndroidVideoPort.MAX_BYTES,
            maxTotalBytes = AndroidVideoPort.MAX_BYTES,
        )
        val staged = dirs.tree.shared {
            withContext(Dispatchers.IO) {
                root.listFiles()?.forEach { it.deleteRecursively() }
                staging.stage(dirs.workspace(app.workspaceResolver.resolve(conversationId)), listOf(path))
            }
        }
        val file = (staged as? UploadStaging.Result.Ok)?.staged?.files?.firstOrNull() ?: return
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.videoplay", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }

    /** Take the first frame of a workspace video as the chat card cover (decoded directly on the gate handle, without copying the video); returns null if it can't be read. */
    suspend fun videoPoster(conversationId: String, path: String): Bitmap? =
        AndroidVideoPort(app, conversationId).poster(path, maxSide = 320)

    companion object {
        /** Directory for the playback copy opened from a chat video card (under cacheDir); corresponds to res/xml/video_playback_files.xml. */
        const val VIDEO_PLAY_DIR = "videoplay"
    }
}
