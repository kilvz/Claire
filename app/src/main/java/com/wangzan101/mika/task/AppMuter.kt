package com.wangzan101.mika.task

import com.wangzan101.mika.cap.phone.shell.AppAudioKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Keeps the apps on Claire's display silent during a task. PLAY_AUDIO is set per "package + user" ([AppAudioKey]), so the original instance and the other one (clone, work profile) are muted separately.
 *
 *- [beforeOpen]: When Claire wants to start an App, it will be silent before launching it. There will be no sound for the first few seconds. If this step fails, it will not report until it is actually opened and try again.。
 *- [opened]: An App pops up on Claire's screen (the target of activation, or clicked from another App, or another copy on top): If it is not silent, it will be silent. If it is not silent, it will be recorded as "may make noise"。
 *- [notOpened]: The startup is refused (not installed, the user is using...), the one that has been silenced in advance but not started will be restored immediately to prevent it from being silent during the task.。
 *- [release]: Return the sound of this App when the user takes over; then [opened] will silence it again。
 *- [unmute]: The user explicitly restores the sound; it will no longer automatically mute it after this task, and the sound will remain even if it is taken over and handed back.。
 *- [muteAgain]: The user explicitly mutes again (the reverse of [unmute]); without automatic mute judgment, the home screen can be seen and still mute。
 *- [releaseShownOnMain]: The muted app is visible on the user's home screen (the user opens it, moves it, clicks on the notification): return the sound,
 *Regardless of whether the task is working, paused, or waiting for the user at the moment; when it comes back to Claire's screen [opened] it will still be open as usual。
 * - [check]: every few seconds, check what the system reports as "actually producing sound right now". Muted yet still producing sound two checks in a row means this phone's PLAY_AUDIO didn't stop it:
 *   first take the second path (apply a mute curve to its player); if it's still producing sound, record it as "may produce sound"; other apps producing sound on Claire's screen that haven't been muted yet are muted as usual.
 *   The mini window's sound button looks at [silenced] (actually muted), not just whether the mute command succeeded. When the system doesn't report the mute reason (before Android 14), skip the check and go by the command result.
 *
 * Never touched: Claire itself; system packages with no launcher entry (system UI, chooser, permission dialogs and the like, where muting also silences system sounds);
 * What the user can see on the home screen right now (muting works per package, so muting it would silence what's in the user's hands too).
 * At teardown everything is restored together by [AudioMute.restoreAll], including whatever was muted mid-task.
 */
class AppMuter(
    private val audio: AudioMute,
    /** Whether this package can be muted (see the first two items under "never touched" in the class doc). */
    private val mutable: (packageName: String) -> Boolean,
    /** Whether this package (the [user] instance, or the original when null) is visible on the main screen right now. */
    private val onMainScreen: (packageName: String, user: Int?) -> Boolean,
    /** Should have been muted but wasn't: report "this app may produce sound" in the task progress. */
    private val failed: (packageName: String) -> Unit,
    /** Keys among [keys] on screen [displayId] that are actually producing sound right now; null when it can't be told (system doesn't report the mute reason, or unreadable). */
    private val audible: (displayId: Int, keys: Set<String>) -> Set<String>? = { _, _ -> null },
) {
    /** Keys already muted (not yet restored) in this task. */
    private val muted = HashSet<String>()

    /** Keys muted before launch that have not been seen opening yet: used to restore them when the launch is rejected. */
    private val early = HashSet<String>()

    /** Keys whose sound the user explicitly restored; they are no longer auto-muted in this task. */
    private val unmuted = HashSet<String>()

    /**The user explicitly mutes the key ([muteAgain]): the home screen is visible and will not be restored.*/
    private val forced = HashSet<String>()

    /** Keys that were producing sound at the last [check]. */
    private var heardBefore: Set<String> = emptySet()

    /** Keys that were muted yet produced sound on two [check]s in a row: PLAY_AUDIO didn't stop them. */
    private val loud = HashSet<String>()

    /** Keys that have taken the second path (mute curve applied to the player); when sound is restored the shell is removed too and they're forgotten here. */
    private val shaped = HashSet<String>()

    /** Keys already warned as "may produce sound" after a check, so we don't warn on every check. */
    private val warned = HashSet<String>()

    private val _silenced = MutableStateFlow<Set<String>>(emptySet())

    /** Keys actually muted right now: muted, and the check found no sound. The mini window's sound button displays based on this. */
    val silenced: StateFlow<Set<String>> = _silenced.asStateFlow()

    /** Keys the user explicitly unmuted and that haven't been muted again (not auto-muted again in this task). */
    private val _userUnmuted = MutableStateFlow<Set<String>>(emptySet())
    val userUnmuted: StateFlow<Set<String>> = _userUnmuted.asStateFlow()

    @Synchronized
    fun beforeOpen(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (key in muted || key in unmuted || !wanted(packageName) || onMainScreen(packageName, user)) return
        if (audio.mute(key)) {
            muted += key
            early += key
            publish()
        }
    }

    @Synchronized
    fun opened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (key in muted || key in unmuted || !wanted(packageName)) return
        // The user is using it on the main screen right now: don't mute, and report truthfully that it may produce sound
        if (onMainScreen(packageName, user) || !audio.mute(key)) {
            failed(packageName)
            return
        }
        muted += key
        publish()
    }

    @Synchronized
    fun notOpened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (!early.remove(key)) return
        if (audio.restore(key)) forget(key)
    }

    /** Restores one app's sound (user takeover); returns false if it cannot be restored, leaving it in the record to retry at teardown. */
    @Synchronized
    fun release(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (!audio.restore(key, force = true)) return false
        forget(key)
        forced -= key
        return true
    }

    /**For apps that have been silenced and are currently visible on the home screen (except those that have been explicitly silenced by the user), return the sounds; if they cannot be restored, keep them and try again next time.*/
    @Synchronized
    fun releaseShownOnMain() {
        (muted - forced).forEach { key ->
            val (pkg, user) = AppAudioKey.parse(key) ?: return@forEach
            if (onMainScreen(pkg, user) && audio.restore(key, force = true)) {
                forget(key)
                early -= key
            }
        }
    }

    /**
     * The user explicitly restores sound. After success it is no longer auto-muted in this task; on failure the mute and the persisted record are kept,
     * so repeated taps can retry, and restoreAll at task teardown can still restore it.
     */
    @Synchronized
    fun unmute(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.restore(key, force = true)) return false
        early -= key
        forget(key)
        forced -= key
        unmuted += key
        _userUnmuted.value = unmuted.toSet()
        return true
    }

    /**
     * The user explicitly mutes again (the reverse action of the mini-window). The auto-mute decision is bypassed: explicit intent wins, so even apps visible on the main screen are muted.
     * After success it returns to automatic management, consistent with the mute ledger and restored as usual at teardown; on failure the restored state is kept so it can be retried.
     */
    @Synchronized
    fun muteAgain(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.mute(key)) return false
        early -= key
        unmuted -= key
        muted += key
        forced += key
        // User wants it silent: show it as muted first; if later checks still hear it, correct it truthfully
        loud -= key
        _userUnmuted.value = unmuted.toSet()
        publish()
        return true
    }

    /**
     * Check once (every few seconds while a task is running; rules in the class doc). System readings are taken outside the lock so waiting on the shell doesn't block other mute operations.
     * Must be audible two checks in a row to count: right after muting or when playback just started, the system may not have recorded the mute reason yet.
     */
    fun check(displayId: Int) {
        val keys = synchronized(this) { muted.toSet() }
        val heard = audible(displayId, keys) ?: return
        // Another app audible on Claire's screen that hasn't been muted yet (the one not in front on the same screen): mute it as usual the first time it's heard
        val newcomers = synchronized(this) { heard - muted - heardBefore }
        newcomers.forEach { key -> AppAudioKey.parse(key)?.let { (pkg, user) -> opened(pkg, user) } }
        synchronized(this) {
            val confirmed = HashSet<String>()
            for (key in heard) {
                if (key !in muted) continue
                val pkg = AppAudioKey.parse(key)?.first ?: continue
                val twice = key in heardBefore
                if (twice) confirmed += key
                when {
                    // Mute curve already applied: apply it to newly appearing players too; still audible after that means both paths failed
                    key in shaped -> {
                        audio.silence(key)
                        if (twice) warn(key, pkg)
                    }
                    // PLAY_AUDIO didn't stop it: take the second path, check again next time; if it can't be applied, warn truthfully
                    twice -> {
                        shaped += key
                        if (!audio.silence(key)) warn(key, pkg)
                    }
                }
            }
            loud.clear()
            loud += confirmed
            heardBefore = heard
            publish()
        }
    }

    private fun warn(key: String, packageName: String) {
        if (warned.add(key)) failed(packageName)
    }

    /** Sound is back: no longer counted as muted, and forget the check results (the mute curve was already removed when the shell recovered). */
    private fun forget(key: String) {
        muted -= key
        loud -= key
        shaped -= key
        publish()
    }

    private fun publish() {
        _silenced.value = muted - loud
    }

    private fun wanted(packageName: String) = mutable(packageName)
}
