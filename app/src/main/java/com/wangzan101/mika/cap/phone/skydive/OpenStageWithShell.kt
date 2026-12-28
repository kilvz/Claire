package com.wangzan101.mika.cap.phone.skydive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** After the screen is created, the screen holds the shell reference. Cleanup is placed outside withContext, also covering the case where the screen is created but cancelled while switching back to the caller. */
internal suspend fun <C : Any, S : Any> openStageWithShell(
    acquire: () -> C,
    release: () -> Unit,
    close: (S) -> Unit,
    create: suspend (C) -> S?,
): S? {
    var acquired = false
    var pending: S? = null
    try {
        withContext(Dispatchers.IO) {
            val connection = acquire()
            acquired = true
            pending = create(connection)
        }
        return pending?.also { acquired = false }
    } finally {
        if (acquired) {
            val stage = pending
            if (stage == null) release() else close(stage)
        }
    }
}
