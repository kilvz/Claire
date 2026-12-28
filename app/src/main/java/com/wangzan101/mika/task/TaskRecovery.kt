package com.wangzan101.mika.task

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import com.wangzan101.mika.shell.IMikaShell
import com.wangzan101.mika.cap.phone.shell.AppAudioKey
import com.wangzan101.mika.cap.phone.a11y.AppCopyReader
import com.wangzan101.mika.cap.phone.shell.SharedShell
import com.wangzan101.mika.shell.shellCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** A persisted set of "original values"; a null value means the entry didn't exist originally. [load] returns null when there is no record. */
interface MarkerStore {
    fun load(): Map<String, String?>?
    fun save(values: Map<String, String?>)
    fun clear()
}

/** Stored in SharedPreferences with a synchronous commit: it must hit disk before the system state is changed. */
class PrefsMarker(private val prefs: SharedPreferences, private val name: String) : MarkerStore {
    override fun load(): Map<String, String?>? {
        val keys = prefs.getStringSet("$name.keys", null) ?: return null
        return keys.associateWith { prefs.getString("$name.v.$it", null) }
    }

    override fun save(values: Map<String, String?>) {
        val e = prefs.edit()
        clearInto(e)
        e.putStringSet("$name.keys", values.keys.toSet())
        values.forEach { (k, v) -> e.putString("$name.v.$k", v) }
        e.commit()
    }

    override fun clear() {
        prefs.edit().also { clearInto(it) }.commit()
    }

    private fun clearInto(e: SharedPreferences.Editor) {
        prefs.all.keys.filter { it.startsWith("$name.") }.forEach { e.remove(it) }
    }
}

/** The shell ability needed for muting. The parameter is the mute key (see [AppAudioKey]): the original copy is the package name, while the copy in another user profile carries the user ID. */
interface AudioPort {
    /** The current PLAY_AUDIO mode; null when it can't be read. */
    fun mode(packageName: String): String?
    fun mute(packageName: String): Boolean
    fun setMode(packageName: String, mode: String): Boolean
    /** Second path when PLAY_AUDIO can't block it: apply a mute curve to whatever player is playing right now; removed together when the mode is restored. Returns false if it can't be applied. */
    fun silence(packageName: String): Boolean = false
}

class ShellAudio(private val shell: IMikaShell) : AudioPort {
    override fun mode(packageName: String): String? = runCatching {
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return null
        if (user == null) shell.getAudioMode(pkg) else shell.getAudioModeInUser(pkg, user)
    }.getOrNull()

    override fun mute(packageName: String): Boolean = runCatching {
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return false
        if (user == null) shell.setAudioMuted(pkg, true) else shell.setAudioMutedInUser(pkg, user, true)
    }.getOrDefault(false)

    override fun setMode(packageName: String, mode: String): Boolean = runCatching {
        // Treat a malformed key as already restored: keeping it won't restore anything
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return true
        if (user == null) shell.setAudioMode(pkg, mode) else shell.setAudioModeInUser(pkg, user, mode)
    }.getOrDefault(false)

    override fun silence(packageName: String): Boolean = runCatching {
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return false
        shell.silencePlayers(pkg, user ?: AppCopyReader.myUser)
    }.getOrDefault(false)
}

/**
 *Turn off the target app's sound during the task. Write the original mode into the persistent record before muting: the shell service ends together with the Claire process,
 *The original value in its memory will be lost, and only this record can be restored at the next startup.。
 *
 *When several tasks mute the same App (same key) one after another, they share the same original value: subsequent tasks do not read the current mode (it was already the mute value written by Claire),
 *Instead, it copies the original value in the existing record ([priorElsewhere]); at the end, when other running tasks are still waiting for it ([heldElsewhere]), it only deletes its own record and does not write it back.,
 *The last task to let go is written back to its original value. When the user wants it to make a sound (take over, be visible on the home screen, restore explicitly), use the force of [restore], or write it back。
 */
class AudioMute(
    private val port: AudioPort,
    private val store: MarkerStore,
    /**The original value of this key in the records of other tasks (running or not restored); if not, it is null.*/
    private val priorElsewhere: (key: String) -> String? = { null },
    /**Other running tasks still use this key.*/
    private val heldElsewhere: (key: String) -> Boolean = { false },
    /**Instances of each task share a lock, and read and write records are not interleaved.*/
    private val lock: Any = Any(),
) {
    fun mute(packageName: String): Boolean = synchronized(lock) {
        val saved = store.load().orEmpty()
        if (packageName !in saved) {
            val prior = priorElsewhere(packageName) ?: port.mode(packageName) ?: return false
            store.save(saved + (packageName to prior))
        }
        port.mute(packageName)
    }

    /** Second path when it's muted but still making sound (see [AudioPort.silence]); the undo is done by the shell along with [restore]. */
    fun silence(packageName: String): Boolean = port.silence(packageName)

    /**
     *Only restore one app; if it cannot be restored, leave it in the record. Those that have not been muted are deemed to have been restored.。
     * Without [force], it will only delete its own records while other running tasks are still running; with [force], it will still write back the original value.
     */
    fun restore(packageName: String, force: Boolean = false): Boolean = synchronized(lock) {
        val saved = store.load().orEmpty()
        if (packageName !in saved) return true
        if ((force || !heldElsewhere(packageName)) && !port.setMode(packageName, saved[packageName] ?: "default")) return false
        val left = saved - packageName
        if (left.isEmpty()) store.clear() else store.save(left)
        true
    }

    /**Restore all apps in the record (only delete the records if other running tasks are still running); leave those that cannot be restored in the records and try again next time.*/
    fun restoreAll(setMode: (String, String) -> Boolean = port::setMode): Boolean = synchronized(lock) {
        val saved = store.load() ?: return true
        val left = saved.filterNot { (pkg, mode) -> heldElsewhere(pkg) || setMode(pkg, mode ?: "default") }
        if (left.isEmpty()) store.clear() else store.save(left)
        left.isEmpty()
    }
}

/**
 * Encrypted backup of the user's original clipboard text (and of the text Claire put in) while Claire borrows the clipboard to paste: if the shell process is killed together with Claire,
 * the original clipboard held in its memory is lost, and only this backup can return the user's content on the next start. It is encrypted with [cipher] and stored as one string, then deleted after restoring.
 */
class ClipBackup(private val read: () -> String?, private val write: (String?) -> Unit, private val cipher: KeyCipher) {
    fun save(original: String, ours: String) {
        val plain = buildJsonObject { put("original", original); put("ours", ours) }.toString().toByteArray()
        write(Base64.getEncoder().encodeToString(cipher.encrypt(plain)))
    }

    /** (original text, text Claire put in); null when there is no backup or it can't be decrypted (the key has changed). */
    fun load(): Pair<String, String>? = runCatching {
        val data = read() ?: return null
        val o = Json.parseToJsonElement(String(cipher.decrypt(Base64.getDecoder().decode(data)))).jsonObject
        o.getValue("original").jsonPrimitive.content to o.getValue("ours").jsonPrimitive.content
    }.getOrNull()

    fun clear() = write(null)
}

/**
 *System changes left after Claire exits abnormally (App mute, clipboard temporarily replaced during pasting, system animation turned off) will be restored the next time it is started.。
 *Silently record one copy of each task (press [TaskRun.key]). When several tasks are run at the same time, each package will be recorded.。
 *Changes during the task are completed by the task itself, and restoration only processes those that no one has completed: the records of tasks that are still running ([live]) are not moved,
 *The clipboard is not restored when a task is running (it may be pasting through the clipboard at that time)。
 *Create a copy from the App and give it through [Owner] ([live] should be shared between tasks); when waiting for the assistant, use the one shared in the process [sharedShell]。
 */
class TaskRecovery(context: Context, private val sharedShell: SharedShell) {
    private val app = context.applicationContext
    private val clipCipher by lazy { KeystoreKeyCipher(CLIP_KEY_ALIAS) }

    /** Shared with the registration at task start, so the two never interleave. */
    val lock = Mutex()

    /** Tasks still running; empty after the process is killed, so every record falls to recovery. */
    private val live = ConcurrentHashMap.newKeySet<String>()

    /**[AudioMute] lock shared by each task: When the same App is muted one after another, the original value and release order are calculated based on all records.*/
    private val audioLock = Any()

    fun audioMute(shell: IMikaShell, runKey: String): AudioMute {
        val own = "${MUTED}_$runKey"
        fun records(names: Collection<String>) = names.filter { it != own }.mapNotNull { PrefsMarker(prefs(), it).load() }
        return AudioMute(
            ShellAudio(shell), marker(runKey),
            priorElsewhere = { key -> records(markerNames()).firstOrNull { key in it }?.let { it[key] ?: "default" } },
            heldElsewhere = { key -> records(liveNames()).any { key in it } },
            lock = audioLock,
        )
    }

    private fun marker(runKey: String) = PrefsMarker(prefs(), "${MUTED}_$runKey")

    /** The names of all existing mute records (including the single legacy one). */
    private fun markerNames(): List<String> =
        prefs().all.keys.filter { it.startsWith(MUTED) && it.endsWith(".keys") }.map { it.removeSuffix(".keys") }

    private fun liveNames() = live.mapTo(HashSet()) { "${MUTED}_$it" }

    fun pending(): Boolean =
        markerNames().any { it !in liveNames() } ||
            (live.isEmpty() && (prefs().getBoolean(CLIP_HELD, false) || animations(null).holding))

    /**System animation switch; [shell] is only used when this process does not have WRITE_SECURE_SETTINGS.*/
    private fun animations(shell: IMikaShell?) = AnimationHold(GlobalSettings(app) { shell }, PrefsMarker(prefs(), ANIMATIONS))

    /**Task ending (after [endRun]): Restore the system animation if there are no other tasks running; leave those that cannot be restored to the next restoration.*/
    suspend fun releaseAnimations(shell: IMikaShell?) = lock.withLock {
        if (live.isEmpty()) withContext(Dispatchers.IO) {
            if (runCatching { animations(shell).restore() }.getOrDefault(false) != true) MikaLog.w(TAG, "animations not restored yet")
        }
    }

    /** Task start: first restore leftovers nobody cleaned up, then register as running. */
    suspend fun beginRun(shell: IMikaShell, runKey: String) = lock.withLock {
        withContext(Dispatchers.IO) { recoverWith(shell) }
        live += runKey
    }

    /** Called after task teardown (with its own muting already restored); anything not restored stays in the record for recovery next time. */
    fun endRun(runKey: String) {
        live -= runKey
    }

    /** The clipboard belongs to Claire while pasting; if the process ends meanwhile, the next start makes the shell put the user's original clipboard back. */
    fun markClipHeld(held: Boolean) {
        prefs().edit().putBoolean(CLIP_HELD, held).apply { if (!held) remove(CLIP_BACKUP) }.commit()
    }

    private fun clipBackup() = ClipBackup(
        { prefs().getString(CLIP_BACKUP, null) },
        { v -> prefs().edit().apply { if (v == null) remove(CLIP_BACKUP) else putString(CLIP_BACKUP, v) }.commit() },
        clipCipher,
    )

    /** Back up after the clipboard swap succeeds; if encryption fails no backup is kept (only losing the restore after the process is killed). */
    fun saveClip(original: String, ours: String) {
        runCatching { clipBackup().save(original, ours) }.onFailure { MikaLog.w(TAG, "clipboard backup not saved", it) }
    }

    /** Called while [lock] is already held. */
    fun recoverWith(shell: IMikaShell) {
        val records = markerNames().associateWith { PrefsMarker(prefs(), it) }
        val restored = synchronized(audioLock) { restoreRuns(records, ShellAudio(shell), liveNames()) }
        if (!restored) MikaLog.w(TAG, "muted apps not restored yet")
        if (live.isNotEmpty()) return
        if (!runCatching { animations(shell).restore() }.getOrDefault(false)) MikaLog.w(TAG, "animations not restored yet")
        //The shell process will restore the original clipboard it remembers while the shell process is still there (it will not move when the clipboard has been replaced by the user);
        //If the shell has also been killed, press Encrypt and leave the bottom to restore. In both steps, only change the clipboard when it is still Claire's.
        val inShell = shellCall("restoreClip", false) { shell.restoreClip() }
        val fromBackup = restoreClip(clipBackup()) { o, u -> shell.restoreClipText(o, u) }
        if (inShell && fromBackup) markClipHeld(false)
    }

    /**
     *Called at startup: If there are any remaining changes, wait for the built-in assistant to connect and restore them; if not, leave them until next time (the system animation process will not wait for the assistant when it can be written)。
     *Do not occupy the lock while waiting for the assistant to avoid new tasks waiting; after obtaining the lock, confirm again whether there is anything left.。
     */
    suspend fun recover() {
        if (!pending()) return
        //System animation does not rely on the assistant: if this process has WRITE_SECURE_SETTINGS, restore it first (the assistant is often not available after the phone is restarted)
        lock.withLock {
            if (live.isEmpty()) withContext(Dispatchers.IO) { runCatching { animations(null).restore() } }
        }
        if (!pending()) return
        val connection = sharedShell.acquire()
        try {
            val shell = withTimeoutOrNull(SHELL_WAIT_MS) { connection.shell.filterNotNull().first() } ?: return
            lock.withLock { if (pending()) recoverWith(shell) }
        } finally {
            sharedShell.release()
        }
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** An Application that provides the process-wide instance. */
    interface Owner {
        val taskRecovery: TaskRecovery
    }

    companion object {
        private const val TAG = "MikaTask"
        private const val PREFS = "task_recovery"
        private const val SHELL_WAIT_MS = 60_000L
        private const val CLIP_HELD = "clip_held"
        private const val CLIP_BACKUP = "clip_backup"
        private const val CLIP_KEY_ALIAS = "mika-clip-backup"
        /** Original values recorded by old versions before disabling animations (see [AnimationHold]); cleared once restored. */
        private const val ANIMATIONS = "animations"
        /**The mute record name of each task is muted_<task key>; the old version only has one copy, named muted, and it can still be restored.*/
        private const val MUTED = "muted"

        /**
         *When Claire turns off the system animation for work, the user's original animation duration is scaled (if not set to 1); when it is not turned off, it is null。
         *Claire's own interface decides whether to animate based on it, and does not follow Claire's temporary setting of 0.。
         */
        fun userAnimatorScale(context: Context): Float? {
            val saved = PrefsMarker(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE), ANIMATIONS).load() ?: return null
            val key = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
            //When this item has been restored (only other items have not been restored), press the current system value
            if (key !in saved) return null
            return saved[key]?.toFloatOrNull() ?: 1f
        }

        fun of(context: Context): TaskRecovery = (context.applicationContext as? Owner)?.taskRecovery
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TaskRecovery.Owner to give the task recovery")

        /**
         * Restore all mutes in [records](record name → record) that do not belong to [live]; return true when restored.
         *The key of the running task will only delete the remaining records and not write them back: that task remembers the same original value, and it will write it when it is finished.。
         */
        fun restoreRuns(records: Map<String, MarkerStore>, port: AudioPort, live: Set<String>): Boolean {
            val held = records.filterKeys { it in live }.values.flatMapTo(HashSet()) { it.load()?.keys.orEmpty() }
            //The same original value for the same package and user is only tried once. If different original values ​​are encountered, the records will still be restored in the order they were recorded.
            val attempts = HashMap<String, Pair<String, Boolean>>()
            return records.filterKeys { it !in live }.values.map { store ->
                AudioMute(port, store, heldElsewhere = { it in held }).restoreAll { pkg, mode ->
                    val previous = attempts[pkg]
                    if (previous?.first == mode) previous.second
                    else port.setMode(pkg, mode).also { attempts[pkg] = mode to it }
                }
            }.all { it }
        }

        /** Return the user's original clipboard from the backup; the backup is deleted only once it has been restored, the user has copied something else, or there is no backup, and it is kept for next time when it can't be read. */
        fun restoreClip(backup: ClipBackup, restore: (original: String, ours: String) -> Boolean): Boolean {
            val (original, ours) = backup.load() ?: return true.also { backup.clear() }
            return runCatching { restore(original, ours) }
                .onSuccess { finished -> if (finished) backup.clear() }
                .getOrDefault(false)
        }
    }
}
