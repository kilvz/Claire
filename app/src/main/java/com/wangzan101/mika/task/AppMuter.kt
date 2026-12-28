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
 * - [check]:每隔几秒核对一次系统报告的「此刻真在出声」。静上了却连着两次都在出声的,是这台手机的 PLAY_AUDIO 没拦住它:
 *   先走第二条路(给它的播放器套静音曲线),还在出声就记成「可能出声」;Mika 屏上在出声、还没静过的别的 App 照常静。
 *   小窗的声音按钮看 [silenced](真静着的),不只看静音命令成没成。系统不报静音原因(安卓 14 以前)时不核对,照命令结果算。
 *
 * Never touched: Claire itself; system packages with no launcher entry (system UI, chooser, permission dialogs and the like, where muting also silences system sounds);
 * 用户此刻在主屏上看得见的(静音按包作用,静了用户手上的也没声)。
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
    /** [keys] 和屏 [displayId] 上的 App 里此刻真在出声的键;分不清(系统不报静音原因、读不到)时为 null。 */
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

    /** 上一次 [check] 时在出声的键。 */
    private var heardBefore: Set<String> = emptySet()

    /** 静上了、却连着两次 [check] 都在出声的键:PLAY_AUDIO 没拦住它。 */
    private val loud = HashSet<String>()

    /** 已走过第二条路(给播放器套静音曲线)的键;声音还回去时外壳一并撤掉,这里也忘掉。 */
    private val shaped = HashSet<String>()

    /** 核对后提示过「可能出声」的键,不每次核对都提示。 */
    private val warned = HashSet<String>()

    private val _silenced = MutableStateFlow<Set<String>>(emptySet())

    /** 此刻真静着的键:静上了,且核对下来没在出声。小窗的声音按钮按它显示。 */
    val silenced: StateFlow<Set<String>> = _silenced.asStateFlow()

    /** 用户明确恢复过声音、还没再静上的键(这次任务里不再自动静它)。 */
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
        // 用户要它静:先按静上显示,之后的核对还听得到再照实改回来
        loud -= key
        _userUnmuted.value = unmuted.toSet()
        publish()
        return true
    }

    /**
     * 核对一次(任务进行中每隔几秒;规则见类说明)。系统读数在锁外取,免得等外壳时挡住别的静音操作。
     * 连着两次在出声才算数:刚静上、刚开始播的那一下,系统可能还没来得及记上静音原因。
     */
    fun check(displayId: Int) {
        val keys = synchronized(this) { muted.toSet() }
        val heard = audible(displayId, keys) ?: return
        // Mika 屏上在出声、还没静过的别的 App(同一屏上不在最前面的那个):第一次听到时照常静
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
                    // 已套过静音曲线:新冒出来的播放器也套上;套过了还连着在出声,就是两条路都没拦住
                    key in shaped -> {
                        audio.silence(key)
                        if (twice) warn(key, pkg)
                    }
                    // PLAY_AUDIO 没拦住:走第二条路,下次核对再看;套不上就照实提示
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

    /** 声音还回去了:不再算静着,也忘掉核对的结果(外壳恢复时已撤掉静音曲线)。 */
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
