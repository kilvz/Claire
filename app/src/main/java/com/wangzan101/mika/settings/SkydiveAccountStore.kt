package com.wangzan101.mika.settings

import android.content.Context
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveAccount
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveAuth
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveTokens
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File

/**
 * ChatGPT Skydive login (chat page top-right ⋯ menu › Skydive live control): the whole token is encrypted and stored in settings/skydive.bin.
 * skydive_operate is only available in tasks after login; logging out deletes the file.
 */
class SkydiveAccountStore private constructor(dir: File) {
    private val file = File(dir, "skydive.bin")
    private val cipher = KeystoreKeyCipher("mika-skydive-account")
    val auth = SkydiveAuth(ProviderStore.shortHttp)
    private val _account = MutableStateFlow(read())
    /** Currently logged-in account; null when not logged in. */
    val account: StateFlow<SkydiveAccount?> = _account.asStateFlow()
    val tokens = SkydiveTokens(auth, load = { _account.value }, save = ::save)

    @Synchronized private fun read(): SkydiveAccount? = runCatching {
        if (!file.exists()) null else SkydiveAccount.fromJson(cipher.decrypt(file.readBytes()).toString(Charsets.UTF_8))
    }.getOrNull()

    @Synchronized fun save(account: SkydiveAccount?) {
        if (account == null) file.delete() else {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            try { AtomicFiles.write(file, cipher.encrypt(account.toJson().toByteArray(Charsets.UTF_8)), durable = false, temp = tmp) } finally { tmp.delete() }
        }
        _account.value = account
    }

    companion object {
        @Volatile private var instance: SkydiveAccountStore? = null
        fun get(context: Context): SkydiveAccountStore = instance ?: synchronized(this) {
            instance ?: SkydiveAccountStore(File(context.applicationContext.filesDir, "settings")).also { instance = it }
        }
    }
}
