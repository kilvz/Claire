package com.wangzan101.mika.cap.phone.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArrayList
import com.wangzan101.mika.shell.ShellProbeActivity
import com.wangzan101.mika.cap.phone.a11y.DeviceSupport
import com.wangzan101.mika.core.tool.LinkPolicy

/** One record sent by the probe page. */
data class ProbeEvent(
    val kind: String,
    val display: Int,
    val task: Int,
    val pid: Int,
    val action: Int,
    val x: Int,
    val y: Int,
    val keyCode: Int,
)

/** Receives broadcasts from [ShellProbeActivity] inside the Claire process. Call close when done. */
class ShellProbe(private val context: Context) : AutoCloseable {
    private val events = CopyOnWriteArrayList<ProbeEvent>()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            events += ProbeEvent(
                kind = i.getStringExtra(KIND).orEmpty(),
                display = i.getIntExtra(DISPLAY, -1),
                task = i.getIntExtra(TASK, -1),
                pid = i.getIntExtra(PID, -1),
                action = i.getIntExtra(ACTION, -1),
                x = i.getIntExtra(X, -1),
                y = i.getIntExtra(Y, -1),
                keyCode = i.getIntExtra(KEY_CODE, -1),
            )
        }
    }

    init {
        val filter = IntentFilter(BROADCAST)
        // The broadcast comes from the shell process, so it must be receivable from outside
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    fun all(): List<ProbeEvent> = events.toList()

    /** Wait for the most recent record that matches; returns null on timeout. */
    fun await(timeoutMs: Long = 10_000, match: (ProbeEvent) -> Boolean): ProbeEvent? {
        val end = System.currentTimeMillis() + timeoutMs
        while (true) {
            events.lastOrNull(match)?.let { return it }
            if (System.currentTimeMillis() >= end) return null
            Thread.sleep(50)
        }
    }

    fun clear() = events.clear()

    override fun close() {
        runCatching { context.unregisterReceiver(receiver) }
    }

    companion object {
        const val BROADCAST = ShellProbeActivity.BROADCAST
        val COMPONENT get() = "${DeviceSupport.TEST_PACKAGE}/com.wangzan101.mika.shell.ShellProbeActivity"
        /**
         * Link the probe page accepts (the manifest only matches the scheme). The other test package installed side by side (the .dev.test from `-PdevInstall`) also accepts it,
         * when no App is specified the shell gets two candidates and the system pops up a "which one" chooser, so the probe page won't start: to open it, pass [DeviceSupport.TEST_PACKAGE].
         */
        const val LINK = "mika-parity://probe"

        /**
         * Links the shell should refuse: one per scheme blocked by [LinkPolicy], plus a web link with no App specified.
         * Generated from [LinkPolicy] as the source of truth, not written separately in the test; communication links like phone and SMS are allowed and not included.
         */
        val REFUSED_LINKS: List<String> get() =
            LinkPolicy.BLOCKED_SCHEMES.sorted().map { "$it:mika-refused" } + "https://example.com/"

        const val RESUMED = ShellProbeActivity.RESUMED
        const val FOCUSED = ShellProbeActivity.FOCUSED
        const val TOUCH = ShellProbeActivity.TOUCH
        const val KEY = ShellProbeActivity.KEY

        private const val KIND = ShellProbeActivity.KIND
        private const val DISPLAY = ShellProbeActivity.DISPLAY
        private const val TASK = ShellProbeActivity.TASK
        private const val PID = ShellProbeActivity.PID
        private const val ACTION = ShellProbeActivity.ACTION
        private const val X = ShellProbeActivity.X
        private const val Y = ShellProbeActivity.Y
        private const val KEY_CODE = ShellProbeActivity.KEY_CODE
    }
}
