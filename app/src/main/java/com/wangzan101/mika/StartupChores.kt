package com.wangzan101.mika

import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.web.WebFiles
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.media.ChatMedia
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** A background chore at startup: clean up what the previous process left behind, do one-time tidying. Runs on [dispatcher]. */
internal class StartupChore(val dispatcher: CoroutineDispatcher, val run: suspend () -> Unit)

/** Launch a coroutine for each of [chores] in [scope]: each on its own dispatcher, not waiting on the others; one failing does not affect the rest. */
internal fun runStartupChores(scope: CoroutineScope, chores: List<StartupChore>) {
    for (chore in chores) scope.launch(chore.dispatcher) { runCatching { chore.run() } }
}

/** Chores to run at startup; each gets its own coroutine. */
internal fun MikaApp.startupChores(): List<StartupChore> {
    val io = Dispatchers.IO
    val default = Dispatchers.Default
    return listOf(
        // These used to run one after another in the same coroutine, so keep them together
        StartupChore(io) {
            // Temp files left when the previous process exited mid-copy or mid-bind of a shared draft; the directory keeps at most one valid draft. Attachments being imported are left alone.
            runCatching { sharedDrafts.cleanup() }
            // One-time migrations done in the background (registry in Migrations). Currently only one: the personal assistant is retired, its long-term main conversation is moved to a regular conversation in the sidebar
            for (m in Migrations.at(Migrations.Stage.Chore)) runCatching { m.run!!(this) }
                .onFailure { MikaLog.w("MikaImport", "Could not run ${m.name}", it) }
            runCatching { updateMirrors.ensureLoaded() }
            runCatching { com.wangzan101.mika.task.AndroidDeviceFiles.cleanupStaging(SandboxDirs(this)) }
                .onFailure { MikaLog.w("MikaImport", "Could not clean device import staging", it) }
            // Offline voice packs: staging left unfinished last time, old versions, packs no longer in the catalog
            runCatching {
                // Uses the same storage and catalog as the voice directory (see VoiceModelEnvironment)
                val voice = com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(this)
                val packs = voice.voicePacks
                if (packs != null) {
                    val catalog = voice.voicePackCatalog!!()
                    packs.cleanup(catalog)
                    // Killed last time between commit and writing into the voice directory: files present, no model in the directory - restore it
                    com.wangzan101.mika.voice.ondevice.VoicePackInstaller.restoreInstalled(catalog, packs, voice.catalog)
                }
            }.onFailure { MikaLog.w("MikaVoice", "Could not clean voice packs", it) }
        },
        // Empty shell entries left when the previous process was killed mid-write of downloads, gallery, music library, video library, share copies
        StartupChore(default) { com.wangzan101.mika.media.MediaStoreWriter.cleanAllPending(this) },
        // Web upload copies left by the previous process
        StartupChore(default) { WebFiles.clearStale(this, SandboxDirs(this).gate) },
        // Video playback copies left by the previous process
        StartupChore(io) { File(cacheDir, ChatMedia.VIDEO_PLAY_DIR).deleteRecursively() },
        // Generated videos left half-downloaded by the previous process
        StartupChore(io) { File(cacheDir, com.wangzan101.mika.media.AndroidVideoGenerationPort.CACHE_DIR).deleteRecursively() },
        // Temp recording files left when the process was killed during a call last time (two raw audio tracks unencrypted)
        StartupChore(io) { com.wangzan101.mika.calls.CallRecordings.cleanupTemp(File(filesDir, "call-recordings")) },
        // Staging directory left when the process was killed mid backup export or import (contains decrypted plaintext: provider keys, preferences)
        StartupChore(io) { com.wangzan101.mika.backup.BackupEngine.cleanStaleSpool(cacheDir) },
        // Installer packages downloaded on the About page after the update was already installed
        StartupChore(io) { apkUpdater.dropInstalled() },
    )
}
