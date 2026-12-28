package com.wangzan101.mika.proactive

import com.wangzan101.mika.core.proactive.ContactPoolData
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * 归纳出来的联系人,整份存成 `proactive/contacts.bin`(明文,正式用 `PlainData.codec("mika-proactive-contacts")`),
 * 和话题池([TopicPoolFile])分开放、各用各的密钥。里面有别人的显示名(通知标题)、类型和关系的票、日子、连着的话题 id,
 * 还有删掉后「不再记录」的身份 id;没有消息原文。照 [com.wangzan101.mika.memory.EncryptedMemoryFile] 的做法:
 * 写临时文件后原子改名;确实坏了就改名另存,从空开始;这会儿读不了的(密钥库忙、取钥出错)照常抛出,文件不动(哪些算坏见 [StoreCodec])。
 * 另存的旧文件和 [TopicPoolFile] 的一样,用户删东西时一并删掉。
 */
class ContactPoolFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : ContactPoolStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    /** Reads it out; empty when there is no file. After a corrupt file is moved aside it is empty too. */
    @Synchronized
    override fun load(): ContactPoolData {
        if (!file.exists()) return ContactPoolData()
        val bytes = file.readBytes() // Failure to read is an IO fault, so throw as usual
        return StoreCodec.read(bytes, cipher, ContactPoolData.serializer(), VERSION) ?: run {
            moveAside()
            ContactPoolData()
        }
    }

    @Synchronized
    override fun save(data: ContactPoolData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(ContactPoolData.serializer(), data, VERSION))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    /** Deletes the old files that were moved aside (`$FILE.broken-…`). */
    @Synchronized
    override fun dropBroken() {
        poolDir.listFiles { f -> f.name.startsWith("$FILE.broken-") }.orEmpty().forEach(::delete)
    }

    /** Deletes everything: the file, the temporary file, and the old files moved aside. */
    @Synchronized
    override fun wipe() {
        delete(file)
        delete(tmp)
        dropBroken()
    }

    private fun delete(f: File) {
        if (f.exists() && !f.delete()) throw IOException("could not delete ${f.name}")
    }

    private fun moveAside() {
        AtomicFiles.quarantine(file, AtomicFiles.Quarantine.MoveBroken, now = clock())
    }

    companion object {
        /** Which version of the on-disk format this is; if a newer one is read, leave it alone (see [StoreCodec]). Bump this when the format changes such that old code would fail or lose data when reading it. */
        const val VERSION = 1
        const val FILE = "contacts.bin"
        const val KEY_ALIAS = "mika-proactive-contacts"
    }
}
