package com.wangzan101.mika.proactive

import com.wangzan101.mika.core.proactive.ContactPoolData
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import java.io.File
import java.io.IOException

/**
 * Summarized contacts, stored whole as `proactive/contacts.bin` (plaintext; production uses `PlainData.codec("mika-proactive-contacts")`),
 * kept separate from the topic pool ([TopicPoolFile]), each with its own key. It holds other people's display names (notification titles), type and relationship votes, dates, linked topic ids,
 * plus identity ids that are "no longer recorded" after deletion; no message text. Following [com.wangzan101.mika.memory.EncryptedMemoryFile]:
 * write a temp file then atomically rename; if truly corrupt, rename it aside and start empty; if it can't be read right now (keystore busy, key fetch error) throw as usual and leave the file untouched (what counts as corrupt: see [StoreCodec]).
 * The set-aside old files are the same as [TopicPoolFile]'s; deleted along with the user's deletions.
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
