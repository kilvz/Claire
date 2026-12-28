package com.wangzan101.mika.channel

import android.app.Service
import android.content.Context
import android.content.Intent
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.diag.MikaLog

/**
 *The running time of a remote channel (WeChat, Telegram...) in the app: the sending and receiving interface, the front-end service used to keep alive, whether it can be remotely unlocked, and started。
 * 各渠道自己管绑定、长轮询和连接状态;任务服务、解锁判定、启动恢复和关闭只经 [RemoteChannels] 找它们。
 */
interface ChannelRuntime {
    val channel: Channel
    /** Channel name (string resource), used for prompt copywriting.*/
    val titleRes: Int
    /** 保活长连接的前台服务;导入备份后关闭 Mika 时按它停掉。 */
    val service: Class<out Service>
    /** 这个渠道的任务能否自动亮屏解锁(还要「手机操作 › 亮屏和解锁」开着,并按 [canUnlock] 认人)。 */
    val remoteUnlock: Boolean get() = false
    /** 实际解锁时每次复核:当前绑定、主人与私聊线程都对得上才行。 */
    fun canUnlock(peer: ChannelPeer): Boolean = false
    /**
     * 这一方能不能让 Mika 用手机和主人的资料(记忆、资料卡、技能……)办事。私聊的主人一律能;
     * 群里别人 @Mika 而主人没打开「别人也能用手机」时不能,那一轮只聊天(见 RunSpec.guest)。
     */
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null
    /** 发这条消息的是不是主人:私聊一律是;群里看发言人是不是绑定的那个人。 */
    fun isOwnerSender(peer: ChannelPeer): Boolean = peer.group == null
    /** 已绑定并打开时拉起保活服务。 */
    fun ensureRunning()
    /** 保活服务每次启动时调:已绑定且打开就开始(或继续)监听并返回 true,否则返回 false 让服务停下。 */
    fun sync(): Boolean
    /** The user's receiving switch ("off" on the settings page, notifications). Stop monitoring and stop services when turned off.*/
    fun setEnabled(enabled: Boolean)
    /** Stop monitoring and remove gateway registration; do not change user bindings and switches.*/
    fun stop()
    /** 主动发给主人(推送结果、提醒、通话总结)的目标;没绑定、没打开或还没法发时为 null。 */
    fun ownerDeliveryPeer(): ChannelPeer? = null
}

/** An item in the registration form. Runtime creation on demand: Only checking the ID will not create runtimes for other channels.*/
class RemoteChannel(val id: String, runtime: () -> ChannelRuntime) {
    val runtime: ChannelRuntime by lazy(runtime)
}

/**
 *Registration form (`MikaApp.channels`) for all remote channels in the app. New channels only add one to the registration office,
 * 按渠道 id 找收发接口、问能否解锁、启动时拉起、关闭时停下都遍历这里,不再逐个写死。
 */
class RemoteChannels(val all: List<RemoteChannel>) {
    private fun find(id: String) = all.firstOrNull { it.id == id }

    fun channelFor(id: String): Channel? = find(id)?.runtime?.channel

    fun runtimeFor(id: String): ChannelRuntime? = find(id)?.runtime

    /**
   * When this channel can be remotely unlocked, press it to review a peer's authorization determination; return nul for channels that do not support unlocking or do not recognize it.l,
   * Iwill not read any teaching channels。
     */
    fun unlockCheck(channelId: String): ((ChannelPeer) -> Boolean)? =
        find(channelId)?.runtime?.takeIf { it.remoteUnlock }?.let { runtime -> runtime::canUnlock }

    /** Each channel pulls up independently; one error does not block the others behind it.*/
    fun ensureRunning() = all.forEach { entry ->
        runCatching { entry.runtime.ensureRunning() }.onFailure { MikaLog.w("MikaChannel", "${entry.id} could not start", it) }
    }

    /** 导入备份后关闭 Mika:每个渠道停下监听,再停掉它的前台服务。 */
    fun stopAll(stopService: (Class<out Service>) -> Unit) = all.forEach {
        runCatching { it.runtime.stop() }
        runCatching { stopService(it.runtime.service) }
    }
}

/**
 *Channel keep-alive services are unified from here. Android 12+ does not allow the background to start the foreground service, and an exception will be thrown:
 * The catch here is handed over to [onFailure] (the channel changes the status to failure accordingly) to prevent exceptions from popping up on the startup or settings page.
 */
fun Context.startChannelService(service: Class<out Service>, onFailure: (Throwable) -> Unit) {
    runCatching { startForegroundService(Intent(this, service)) }
        .onSuccess { if (it == null) onFailure(IllegalStateException("startForegroundService returned null")) }
        .onFailure(onFailure)
}
