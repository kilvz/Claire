package com.wangzan101.mika.task

import com.wangzan101.mika.cap.phone.shell.AppAudioKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Keeps the apps on Claire's display silent during a task. PLAY_AUDIO is set per "package + user" ([AppAudioKey]), so the original instance and the other one (clone, work profile) are muted separately.
 *
 *- [beforeOpen]: When Mika wants to start an App, it will be silent before launching it. There will be no sound for the first few seconds. If this step fails, it will not report until it is actually opened and try again.。
 *- [opened]: An App pops up on Mika's screen (the target of activation, or clicked from another App, or another copy on top): If it is not silent, it will be silent. If it is not silent, it will be recorded as "may make noise"。
 *- [notOpened]: The startup is refused (not installed, the user is using...), the one that has been silenced in advance but not started will be restored immediately to prevent it from being silent during the task.。
 *- [release]: Return the sound of this App when the user takes over; then [opened] will silence it again。
 *- [unmute]: The user explicitly restores the sound; it will no longer automatically mute it after this task, and the sound will remain even if it is taken over and handed back.。
 *- [muteAgain]: The user explicitly mutes again (the reverse of [unmute]); without automatic mute judgment, the home screen can be seen and still mute。
 *- [releaseShownOnMain]: The muted app is visible on the user's home screen (the user opens it, moves it, clicks on the notification): return the sound,
 *Regardless of whether the task is working, paused, or waiting for the user at the moment; when it comes back to Mika's screen [opened] it will still be open as usual。
 *
 * Never touched: Claire itself; system packages with no launcher entry (system UI, chooser, permission dialogs and the like, where muting also silences system sounds);
 * and whatever the user can see on the main screen right now (muting works per package, so muting would silence what is in the user's hands too). When muting is turned off in settings, nothing is muted.
 * At teardown everything is restored together by [AudioMute.restoreAll], including whatever was muted mid-task.
 */
class AppMuter(
    private val audio: AudioMute,
    /** Settings › Task run › "mute opened apps"; read fresh every time, so turning it off mid-task counts too. */
    private val enabled: () -> Boolean,
    /** Whether this package can be muted (see the first two items under "never touched" in the class doc). */
    private val mutable: (packageName: String) -> Boolean,
    /** Whether this package (the [user] instance, or the original when null) is visible on the main screen right now. */
    private val onMainScreen: (packageName: String, user: Int?) -> Boolean,
    /** Should have been muted but wasn't: report "this app may produce sound" in the task progress. */
    private val failed: (packageName: String) -> Unit,
) {
    /** Keys already muted (not yet restored) in this task. */
    private val muted = HashSet<String>()

    /** Keys muted before launch that have not been seen opening yet: used to restore them when the launch is rejected. */
    private val early = HashSet<String>()

    /** Keys whose sound the user explicitly restored; they are no longer auto-muted in this task. */
    private val unmuted = HashSet<String>()

    /**The user explicitly mutes the key ([muteAgain]): the home screen is visible and will not be restored.*/
    private val forced = HashSet<String>()

    /**The user has clearly restored the sound and has not yet pressed the key; the sound button in the small window displays the direction accordingly, and only reflects the real audio record.*/
    private val _userUnmuted = MutableStateFlow<Set<String>>(emptySet())
    val userUnmuted: StateFlow<Set<String>> = _userUnmuted.asStateFlow()

    @Synchronized
    fun beforeOpen(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (key in muted || key in unmuted || !wanted(packageName) || onMainScreen(packageName, user)) return
        if (audio.mute(key)) {
            muted += key
            early += key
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
    }

    @Synchronized
    fun notOpened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (!early.remove(key)) return
        if (audio.restore(key)) muted -= key
    }

    /** Restores one app's sound (user takeover); returns false if it cannot be restored, leaving it in the record to retry at teardown. */
    @Synchronized
    fun release(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (!audio.restore(key, force = true)) return false
        muted -= key
        forced -= key
        return true
    }

    /**For apps that have been silenced and are currently visible on the home screen (except those that have been explicitly silenced by the user), return the sounds; if they cannot be restored, keep them and try again next time.*/
    @Synchronized
    fun releaseShownOnMain() {
        (muted - forced).forEach { key ->
            val (pkg, user) = AppAudioKey.parse(key) ?: return@forEach
            if (onMainScreen(pkg, user) && audio.restore(key, force = true)) {
                muted -= key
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
        muted -= key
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
        _userUnmuted.value = unmuted.toSet()
        return true
    }

    private fun wanted(packageName: String) = enabled() && mutable(packageName)
}
