package com.wangzan101.mika.voice.ondevice

import android.content.Context
import android.net.ConnectivityManager
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.about.ApkIntegrity
import com.wangzan101.mika.about.MirrorSettings
import com.wangzan101.mika.about.UpdateMirrors
import com.wangzan101.mika.core.net.NetProxy
import com.wangzan101.mika.download.DownloadFile
import com.wangzan101.mika.download.DownloadProgress
import com.wangzan101.mika.download.DownloadUrls
import com.wangzan101.mika.download.VerifiedDownload
import com.wangzan101.mika.voice.model.VoiceCatalogStore
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Downloading and deleting voice packs; the voice pack row in settings calls it (it has no UI itself).
 *
 * - **Only one download per pack at a time**: a second request is not queued and `download` returns false; [busy] lets the UI check.
 *   Deletion does not count as a second request: it first cancels the running download, waits for the task to fully finish, then deletes.
 * - Downloads go through [VoicePackStore] to create staging, and once everything passes, [VoicePackStore.commit] takes effect in one go, then the model is written into the voice directory
 *   ([VoiceCatalogStore.installVoicePack]). The catalog is written first, so a catalog that cannot be written fails the operation before any files move and the model stays listed as "Needs download" until a retry succeeds;
 *   failures and cancellations call [VoicePackStore.abandon] and leave no staging. `commit` can also throw while deleting old versions after the new one is renamed into place; check [VoicePackStore.installed] again then: if it is installed, count it as success
 *   (leftover old versions are removed by the next launch's `cleanup`).
 * - Downloads start only when the user taps ([download] is never called automatically); they use the app proxy and do not bind to Wi-Fi. The UI calls [preflight] first.
 * - File operations during deletion run on [io].
 */
class VoicePackInstaller(
    private val catalog: VoicePackCatalog,
    private val store: VoicePackStore,
    private val download: VerifiedDownload,
    private val mirrors: () -> MirrorSettings,
    /** Whether the current network is metered; in the product this is `ConnectivityManager.isActiveNetworkMetered()`. */
    private val metered: () -> Boolean,
    private val voiceCatalog: VoiceCatalogStore,
    private val engines: OnDeviceEngines,
    private val backends: OnDeviceBackends = OnDeviceBackends(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Result of the pre-download check, in order: unsupported device → not enough space → metered confirmation. */
    sealed interface Preflight {
        data object Ready : Preflight
        /** Metered network: tell the user [bytes] will be downloaded and call [download] after confirmation. */
        data class ConfirmMetered(val bytes: Long) : Preflight
        data class NoSpace(val needed: Long, val free: Long) : Preflight
        data object UnsupportedDevice : Preflight
    }

    /** One lock per pack: held from the start of a download until the task fully ends, and during deletion. */
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun lock(entry: VoicePackEntry) = locks.getOrPut(entry.id) { Mutex() }

    /** A download for this pack is in progress. */
    fun busy(entry: VoicePackEntry): Boolean = lock(entry).isLocked

    /**
     * The download sources for one file, in order: the user's mirrors (when enabled, in the user's order) + release address, the official release address, and the pinned upstream commit address.
     * Each passes [DownloadUrls.requireTrusted]; invalid ones (for example a mirror the user entered without HTTPS) are skipped.
     */
    fun sources(entry: VoicePackEntry, file: VoicePackFile): List<String> {
        val settings = mirrors()
        val release = catalog.releaseUrl(entry, file)
        val upstream = catalog.upstreamUrl(entry, file)
        val candidates = UpdateMirrors.candidates(release, settings).map { it to release } + (upstream to upstream)
        return candidates.filter { (url, official) ->
            try {
                DownloadUrls.requireTrusted(url, official, settings.mirrors, null)
                true
            } catch (_: IllegalArgumentException) {
                false
            }
        }.map { it.first }.distinct()
    }

    fun preflight(entry: VoicePackEntry): Preflight {
        if (!supported(entry)) return Preflight.UnsupportedDevice
        space(entry)?.let { (needed, free) -> return Preflight.NoSpace(needed, free) }
        if (metered()) return Preflight.ConfirmMetered(entry.totalBytes)
        return Preflight.Ready
    }

    /**
     * Starts a download (user taps "Download", after [preflight]). If a download for this pack is already running it does nothing and returns false;
     * also returns false when no source is usable. Watch [progress] for progress.
     *
     * On the caller's thread it only takes the pack lock and computes addresses (reading mirror settings the first time) and never touches staging: staging (which deletes previous leftovers) is created inside the download task
     * on a background thread. The lock is held until the task ends completely; abandoning staging and releasing the lock are hooked to the task's own completion ([VerifiedDownload.start]'s onEnd),
     * not to a separate coroutine, so a cancelled scope cannot miss them.
     */
    fun download(entry: VoicePackEntry): Boolean {
        // Bundled packs are already in the APK; there is nothing to download (and they have no release assets to manage)
        if (entry.bundled) return false
        val lock = lock(entry)
        if (!lock.tryLock()) return false
        var started = false
        try {
            val sources = entry.files.map { sources(entry, it) }
            if (sources.any { it.isEmpty() }) return false
            val staging = store.stagingPath(entry)
            val files = entry.files.mapIndexed { i, f ->
                DownloadFile(File(staging, f.name), sources[i], verify = { verify(it, f) }, size = f.size)
            }
            started = download.start(
                key(entry), files,
                prepare = {
                    // A fresh empty directory, registered as in use; only this locked operation touches it
                    check(store.stagingDir(entry) == staging) { "unexpected staging dir" }
                },
                onEnd = {
                    // On success staging has been renamed away and this does nothing; on failure or cancellation it clears staging and releases the registration.
                    try {
                        store.abandon(entry)
                    } finally {
                        lock.unlock()
                    }
                },
            ) { install(entry, staging) }
        } finally {
            // Did not start (no source, key held, start threw): staging was never created, so just release the lock
            if (!started) lock.unlock()
        }
        return started
    }

    fun progress(entry: VoicePackEntry): StateFlow<DownloadProgress> = download.progress(key(entry))

    /** Cancels the download; staging is removed once the task stops completely, and [busy] turns false afterwards. */
    fun cancel(entry: VoicePackEntry) = download.cancel(key(entry))

    /**
     * Deletes this pack: if a download is running, cancel it and wait for it to fully stop; then release the loaded model, delete files, and remove it from the voice catalog
     * (if it was selected, voice input returns to "Auto"). If deleting files fails it is still removed from the catalog, and the error is rethrown.
     */
    suspend fun delete(entry: VoicePackEntry) {
        // Bundled files are part of the APK; deleting them would only hide the model until the next launch restores it
        if (entry.bundled) return
        download.cancel(key(entry))
        val lock = lock(entry)
        lock.lock()
        try {
            download.join(key(entry))
            engines.release(entry.id)
            withContext(io) {
                try {
                    store.abandon(entry)
                    store.delete(entry.id)
                } finally {
                    voiceCatalog.removeVoicePack(entry.id)
                }
            }
        } finally {
            lock.unlock()
        }
    }

    /**
     * Lists the model in the voice catalog first, then commits staging, then releases the pack's loaded model (so an old model does not stay in memory after a version change; the next use loads the new one).
     * Listing first means a catalog that cannot be written fails the download before any files are renamed into place, instead of leaving a finished pack that never shows up in the voice lists;
     * the model then stays visible as "Needs download" until a retry succeeds.
     * If the commit throws while staging is gone (the rename succeeded) and the new version is complete, deleting old versions failed afterwards and it counts as success;
     * otherwise the error is rethrown and the old version stays. When re-downloading the same version the rename can fail and the old copy is moved back, so `installed` is not empty either;
     * checking `installed` alone is not enough; check whether staging still exists.
     */
    private fun install(entry: VoicePackEntry, staging: File) {
        check(voiceCatalog.installVoicePack(entry)) { "voice catalog could not register ${entry.id}" }
        try {
            store.commit(entry, staging)
        } catch (e: IOException) {
            if (staging.exists() || store.installed(entry) == null) throw e
        }
        engines.release(entry.id)
    }

    private fun verify(file: File, manifest: VoicePackFile) = ApkIntegrity.verify(file, manifest.size, "sha256:" + manifest.sha256)

    private fun supported(entry: VoicePackEntry): Boolean =
        backends.find(entry.backend)?.let { it.supports(entry.family) && it.abiSupported() } == true

    /** Returns (needed, free) when space is short. */
    private fun space(entry: VoicePackEntry): Pair<Long, Long>? {
        val needed = entry.totalBytes + VoicePackStore.SPACE_MARGIN
        val free = store.freeBytes()
        return if (free < needed) needed to free else null
    }

    companion object {
        fun key(entry: VoicePackEntry) = "voice-pack:${entry.id}"

        /**
         * Called at app start, after [VoicePackStore.cleanup] (on a background thread): registers packs whose files are present (any version) but which have no model in the voice catalog.
         * This happens when the process is killed after a commit renames the new version but before the catalog is written; without this the pack would be installed but unselectable. Registered packs are left alone and nothing is written.
         */
        fun restoreInstalled(
            catalog: VoicePackCatalog,
            store: VoicePackStore,
            voiceCatalog: VoiceCatalogStore,
            runnable: (VoicePackEntry) -> Boolean = { true },
        ) {
            // A bundled pack is always "installed", but only add it where this device can actually run it
            voiceCatalog.restoreVoicePacks(catalog.packs.filter { (!it.bundled || runnable(it)) && store.installedAny(it) != null })
        }

        @Volatile
        private var shared: VoicePackInstaller? = null

        /** One shared instance in the app (same [VoicePackStore], manifest and voice catalog as [VoiceModelEnvironment]). */
        fun get(context: Context): VoicePackInstaller = shared ?: synchronized(this) {
            shared ?: create(context.applicationContext).also { shared = it }
        }

        private fun create(context: Context): VoicePackInstaller {
            val env = VoiceModelEnvironment.get(context)
            val app = context as MikaApp
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            return VoicePackInstaller(
                catalog = env.voicePackCatalog!!(),
                store = env.voicePacks!!,
                // Go through the app proxy (including SOCKS), no Wi-Fi binding: downloads start only when the user taps
                download = VerifiedDownload(NetProxy.shared.client(OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS))),
                mirrors = app.updateMirrors::snapshot,
                // Treat unknown network info as metered; better to ask once too often
                metered = { connectivity?.isActiveNetworkMetered ?: true },
                voiceCatalog = env.catalog,
                engines = OnDeviceEngines.shared,
            )
        }
    }
}
