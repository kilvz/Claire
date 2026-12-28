package com.wangzan101.mika.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Generation tokens for playback requests: every new playback request (begin) invalidates all earlier generations, and so does an explicit stop (invalidate).
 * The file-writing completion callback and the MediaPlayer callbacks of an old request (prepared/completion/error/focus) are first compared with [owns]
 * and dropped outright when they do not match — across screens and fast switching, an old request never leaks into a new one.
 * Read and written on the main thread only.
 */
internal class PlaybackTickets {
    private var generation = 0L
    private val _reading = MutableStateFlow(false)
    /** 聊天页和通知共用，合成、分段间隙和播放都可以停。普通音频不显示朗读控制。 */
    val reading = _reading.asStateFlow()

    /** New playback request: invalidates all earlier generations and returns this request's generation. */
    fun begin(readAloud: Boolean = false): Long {
        val ticket = ++generation
        _reading.value = readAloud
        return ticket
    }

    /** Explicit stop: callbacks already issued and still in flight (such as prepare completing) are all invalidated. */
    fun invalidate() {
        generation++
        _reading.value = false
    }

    /** Whether [ticket] is the current generation: only then may it change player state. */
    fun owns(ticket: Long): Boolean = ticket == generation
}
