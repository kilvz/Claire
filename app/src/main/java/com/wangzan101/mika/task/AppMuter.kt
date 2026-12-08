package com.wangzan101.mika.task

import com.wangzan101.mika.cap.phone.shell.AppAudioKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Keeps the apps on Claire's display silent during a task. PLAY_AUDIO is set per "package + user" ([AppAudioKey]), so the original instance and the other one (clone, work profile) are muted separately.
 *
 * - [beforeOpen]:Mika 要启动某个 App 时,发出启动之前先静上,开头几秒就没声;这一步失败先不报,等它真开出来再试。
 * - [opened]:Mika 屏上冒出一个 App(启动的目标,或从别的 App 里点开、另一份顶上来的):没静过就静,静不了记成「可能出声」。
 * - [notOpened]:启动被拒(没装、用户正用着…),提前静上又没开出来的那个马上还原,不让它在任务期间白白没声。
 * - [release]:用户接管时把这个 App 的声音还回去;之后再 [opened] 又会静上。
 * - [unmute]:用户明确恢复声音;这次任务里之后不再自动静它,即使接管交回也保持有声。
 * - [muteAgain]:用户明确再静上([unmute] 的反向);不走自动静音的判定,主屏上看得见也静着。
 * - [releaseShownOnMain]:已静的 App 跑到了用户主屏上看得见(用户自己打开、挪过去、通知点开):把声音还回去,
 *   不管任务此刻在干活、暂停还是等用户;它再回到 Mika 屏上时 [opened] 照常静上。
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

    /** 用户明确再静上的键([muteAgain]):主屏上看得见也不还原。 */
    private val forced = HashSet<String>()

    /** 用户明确恢复过声音、还没再静上的键;小窗的声音按钮据此显示方向,只反映真实音频记录。 */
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

    /** 已静的 App 里此刻在主屏上看得见的(用户明确再静上的除外),把声音还回去;还原不了的留着下次再试。 */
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
