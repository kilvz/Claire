package com.wangzan101.mika.cap.phonedata

import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Every time the built-in assistant connects (becomes running), this grants all phone data permissions at once, so what the settings page says — "can read directly" — is actually true.
 * Normally, when a kind of data is used, it is still granted first and then read ([ShellBroker.ensure]); this just does it ahead of time. Whatever cannot be granted is left alone, and the original path through the UI still works.
 */
internal object PhoneDataAutoGrant {
    suspend fun watch(status: Flow<BuiltinShellStatus>, grant: suspend () -> Unit) {
        status.distinctUntilChanged().collect { s ->
            if (s == BuiltinShellStatus.Running) runCatching { grant() }
        }
    }
}
