package com.wangzan101.mika.capsule.region

import kotlinx.coroutines.Job

/**
 *An ongoing frame selection: running its coroutine and a freeze frame window spread out on the screen. Freeze frames are opened directly on the floating host and are not returned to several windows of the capsule.,
 *Therefore, when the capsule is put away or removed (the screen is locked, the screen is turned off, the full-screen app, Claire comes to the front desk, the capsule is closed, the service is changed), it must be closed together by [end] off:
 *Cancel the coroutine and select your own ending (restore the hidden floating layer, reset the screenshot mark), and then turn off the freeze frame。
 */
internal class RegionSession {
    private var job: Job? = null
    private var close: (() -> Unit)? = null

    /** Start by box selection: note down the coroutine running it.*/
    fun begin(job: Job) {
        this.job = job
        close = null
    }

    /** The Freeze Frame window opens: note how to close it.*/
    fun attach(close: () -> Unit) {
        this.close = close
    }

    /** This time the box selection ends by itself (completed, canceled, or canceled by [end]).*/
    fun finished(job: Job) {
        if (this.job !== job) return
        this.job = null
        close = null
    }

    /** To fold or remove the capsule: Cancel the ongoing selection and turn off the freeze frame. Do nothing if there is no box selected.*/
    fun end() {
        val j = job
        val c = close
        job = null
        close = null
        j?.cancel()
        c?.invoke()
    }
}
