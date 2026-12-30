package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.diag.MikaLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * PRoot uses seccomp acceleration by default: it only stops on syscalls that need translation. It guesses event ordering from the kernel version, and some systems guess wrong (old kernels backporting new behavior,
 * version numbers not in Linux style), and some systems don't deliver seccomp events to it; in both cases not a single command starts, and the errors differ (#1429, #1602, #1612).
 * Turning off acceleration (`PROOT_NO_SECCOMP`) makes it stop on every syscall: slower, but not dependent on these behaviors.
 *
 * No decision by device model or version: the first time the process uses the sandbox, run one probe command; if acceleration fails but turning it off works, keep it off from then on. If neither works, draw no conclusion: start as usual and report the error as is.
 */
internal object ProotAcceleration {
    private const val TAG = "MikaSandbox"
    private const val MARK = "mika-proot-ok"
    private const val TIMEOUT_SEC = 10

    /** Recorded per sandbox program directory (only one on a phone): whether to turn acceleration off. */
    private val decided = ConcurrentHashMap<String, Boolean>()
    private val lock = Mutex()

    fun isOff(dirs: SandboxDirs): Boolean = decided[dirs.nativeDir.path] == true

    /** Probe if not yet probed. Callers must ensure the root filesystem is not swapped during this. */
    suspend fun settle(dirs: SandboxDirs, network: Boolean) {
        val key = dirs.nativeDir.path
        if (decided.containsKey(key) || !dirs.lib("libmikarun.so").exists()) return
        lock.withLock {
            if (decided.containsKey(key)) return
            if (starts(dirs, network)) {
                decided[key] = false
                return
            }
            decided[key] = true
            if (starts(dirs, network)) MikaLog.w(TAG, "PRoot cannot start commands with seccomp acceleration here; using plain ptrace")
            else decided.remove(key)
        }
    }

    /** Start a shell with the current settings, then have it start a program. */
    private suspend fun starts(dirs: SandboxDirs, network: Boolean): Boolean = try {
        val ws = File(dirs.tmp, "probe")
        dirs.ensureBindSources(ws)
        val cmd = ProcRunner.argv(dirs, ws, "", TIMEOUT_SEC, network, emptyList(), listOf("/bin/sh", "-c", "/bin/echo $MARK; exit 0"))
        val o = AndroidSandbox.launch(cmd, ProcRunner.env(dirs, null, null, ""), TIMEOUT_SEC * 1000L + 5_000)
        MARK in String(o.output, Charsets.UTF_8)
    } catch (e: IOException) {
        MikaLog.w(TAG, "could not probe the sandbox", e)
        false
    }
}
