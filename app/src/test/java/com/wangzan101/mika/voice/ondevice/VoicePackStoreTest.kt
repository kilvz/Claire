package com.wangzan101.mika.voice.ondevice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

class VoicePackStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val root by lazy { File(tmp.root, "voice-models") }
    private val store by lazy { VoicePackStore(root, freeSpace = { 1234L }) }

    private fun entry(id: String = "a", version: Int = 2) = VoicePackEntry(
        id = id, version = version, backend = "sherpa-onnx", family = "sense_voice", displayName = id,
        languages = listOf("en"), recommendedFor = listOf("en"),
        files = listOf(
            VoicePackFile("model.onnx", "model", 10, "0".repeat(64)),
            VoicePackFile("tokens.txt", "tokens", 4, "1".repeat(64)),
            VoicePackFile("LICENSE", "license", 3, "2".repeat(64)),
        ),
        license = VoicePackLicense("MIT", "LICENSE", "x"),
        upstream = "https://up.example.com/$id/",
    )

    private fun catalog(vararg entries: VoicePackEntry) = VoicePackCatalog("https://example.com/r/", entries.toList())

    /** Writes [e]'s files into [dir] at the sizes listed in the manifest; files in [skip] are skipped, and files in [short] are written one byte short. */
    private fun fill(dir: File, e: VoicePackEntry, skip: Set<String> = emptySet(), short: Set<String> = emptySet()): File {
        dir.mkdirs()
        e.files.filter { it.name !in skip }.forEach { f ->
            File(dir, f.name).writeBytes(ByteArray((f.size - if (f.name in short) 1 else 0).toInt()))
        }
        return dir
    }

    private fun versionDir(e: VoicePackEntry, version: Int = e.version) = File(root, "${e.id}/$version")

    @Test
    fun installedRequiresAllFilesWithManifestSizes() {
        val e = entry()
        assertNull(store.installed(e))
        assertEquals(VoicePackStatus.NotInstalled, store.status(e))

        fill(versionDir(e), e, skip = setOf("LICENSE"))
        assertNull("missing license file", store.installed(e))

        fill(versionDir(e), e)
        val pack = store.installed(e)
        assertNotNull(pack)
        assertEquals(versionDir(e), pack!!.dir)
        assertEquals(File(versionDir(e), "model.onnx"), pack.file("model"))
        assertEquals(VoicePackStatus.Installed, store.status(e))
        assertEquals(versionDir(e), store.installedAny(e)!!.dir)
    }

    @Test
    fun bundledPackIsInstalledWithoutFilesOnDisk() {
        val e = entry().copy(bundled = true)
        val pack = store.installed(e)
        assertNotNull(pack)
        assertTrue(pack!!.bundled)
        assertEquals(VoicePackStatus.Installed, store.status(e))
        assertNotNull(store.installedAny(e))
        // cleanup must not resurrect or delete anything for a pack that lives in the APK
        store.cleanup(VoicePackCatalog("https://example.invalid/", listOf(e)))
        assertFalse(File(root, e.id).exists())
        assertNotNull(store.installed(e))
    }

    @Test
    fun sizeMismatchIsCorrupt() {
        val e = entry()
        fill(versionDir(e), e, short = setOf("model.onnx"))
        assertNull(store.installed(e))
        assertEquals(VoicePackStatus.Corrupt, store.status(e))

        File(versionDir(e), "model.onnx").delete()
        assertEquals(VoicePackStatus.Corrupt, store.status(e))
    }

    @Test
    fun commitIsAtomicAndRemovesOldVersion() {
        val old = entry(version = 1)
        val e = entry(version = 2)
        fill(versionDir(old), old)
        val staging = store.stagingDir(e)
        assertEquals(File(root, ".staging/a-2"), staging)
        assertTrue(staging.isDirectory)
        assertEquals(0, staging.listFiles()!!.size)

        // An incomplete staging must not take effect; the old version is left untouched
        fill(staging, e, skip = setOf("tokens.txt"))
        try {
            store.commit(e, staging)
            fail("incomplete staging must not commit")
        } catch (_: IOException) {}
        assertFalse(versionDir(e).exists())
        assertTrue(File(versionDir(old), "model.onnx").isFile)

        fill(staging, e)
        val pack = store.commit(e, staging)
        assertEquals(versionDir(e), pack.dir)
        assertFalse(staging.exists())
        assertFalse(versionDir(old).exists())
        assertEquals(VoicePackStatus.Installed, store.status(e))

        // Re-downloading the same version: the new staging overwrites the existing one
        val again = store.stagingDir(e)
        fill(again, e)
        File(again, "tokens.txt").writeText("new!")
        store.commit(e, again)
        assertEquals("new!", File(versionDir(e), "tokens.txt").readText())
        assertEquals(listOf("2"), File(root, "a").list()!!.toList())
    }

    @Test
    fun stagingDirStartsEmpty() {
        val e = entry()
        File(store.stagingDir(e), "leftover.part").writeText("x")
        assertEquals(0, store.stagingDir(e).listFiles()!!.size)
    }

    @Test
    fun olderVersionReportsUpdateAvailableAndStillLoads() {
        val old = entry(version = 1)
        val e = entry(version = 2)
        fill(versionDir(old), old)
        assertNull(store.installed(e))
        assertEquals(VoicePackStatus.UpdateAvailable, store.status(e))
        val pack = store.installedAny(e)
        assertNotNull(pack)
        assertEquals(versionDir(old), pack!!.dir)
    }

    @Test
    fun cleanupRemovesStagingAndStaleVersions() {
        val e = entry("a", version = 3)
        val b = entry("b", version = 2)
        fill(versionDir(e, 1), e)
        fill(versionDir(e, 2), e)
        fill(versionDir(b, 1), b)   // b only has an old version: keep it for use as usual
        fill(File(root, "gone/1"), entry("gone"))
        fill(File(root, ".staging/a-3"), e)   // leftover from a previous process that didn't finish downloading (not registered as in use)
        File(root, "a/junk").mkdirs()

        store.cleanup(catalog(e, b))

        assertFalse(File(root, ".staging").exists())
        assertFalse(File(root, "gone").exists())
        assertEquals(listOf("2"), File(root, "a").list()!!.toList())
        assertEquals(listOf("1"), File(root, "b").list()!!.toList())
        assertEquals(VoicePackStatus.UpdateAvailable, store.status(e))
    }

    @Test
    fun cleanupKeepsCurrentOverOlderAndOnNothingInstalled() {
        val e = entry(version = 2)
        fill(versionDir(e, 1), e)
        fill(versionDir(e), e)
        store.cleanup(catalog(e))
        assertEquals(listOf("2"), File(root, "a").list()!!.toList())

        VoicePackStore(File(tmp.root, "never-created")).cleanup(catalog(e))
        assertFalse(File(tmp.root, "never-created").exists())
    }

    @Test
    fun crashMidCommitOfSameVersionKeepsAUsablePack() {
        val e = entry()
        // process is killed right after commit moves the installed copy aside but before the new one is renamed in
        fill(File(root, "a/2.previous"), e)
        fill(File(root, ".staging/a-2"), e)
        VoicePackStore(root).cleanup(catalog(e))
        assertEquals(VoicePackStatus.Installed, store.status(e))
        assertEquals(listOf("2"), File(root, "a").list()!!.toList())
        assertFalse(File(root, ".staging").exists())

        // process is killed after the new one is renamed in but before the old copy is deleted: keep the new one
        fill(File(root, "a/2.previous"), e)
        File(root, "a/2/tokens.txt").writeText("new!")
        VoicePackStore(root).cleanup(catalog(e))
        assertEquals(listOf("2"), File(root, "a").list()!!.toList())
        assertEquals("new!", File(root, "a/2/tokens.txt").readText())
    }

    @Test
    fun asideCopyIsNotAnOlderVersion() {
        val e = entry()
        fill(File(root, "a/2.previous"), e)
        assertNull(store.installedAny(e))
        assertEquals(VoicePackStatus.NotInstalled, store.status(e))
    }

    @Test
    fun cleanupAndDeleteDoNotFollowSymlinks() {
        val e = entry()
        val outside = File(tmp.root, "outside").apply { mkdirs() }
        val precious = File(outside, "precious.txt").apply { writeText("keep") }
        root.mkdirs()
        // A "pack" under root that isn't in the manifest is actually a link pointing outside; same for a version directory inside a pack
        Files.createSymbolicLink(File(root, "gone").toPath(), outside.toPath())
        File(root, "a").mkdirs()
        Files.createSymbolicLink(File(root, "a/1").toPath(), outside.toPath())
        fill(versionDir(e), e)
        Files.createSymbolicLink(File(versionDir(e), "extra").toPath(), outside.toPath())

        store.cleanup(catalog(e))
        assertTrue(precious.isFile)
        assertFalse(Files.exists(File(root, "gone").toPath(), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(File(root, "a/1").toPath(), LinkOption.NOFOLLOW_LINKS))

        store.delete("a")
        assertTrue(precious.isFile)
        assertFalse(File(root, "a").exists())

        // The pack directory itself is a link: delete the link, not the outside content
        Files.createSymbolicLink(File(root, "a").toPath(), outside.toPath())
        store.delete("a")
        assertTrue(precious.isFile)
        assertFalse(Files.exists(File(root, "a").toPath(), LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun cleanupLeavesActiveStagingAlone() {
        val e = entry()
        val other = entry("b")
        val staging = store.stagingDir(e)
        fill(staging, e, skip = setOf("LICENSE"))
        // When another instance (the one from app startup) cleans up, a staging dir still being downloaded is left untouched
        VoicePackStore(root).cleanup(catalog(e, other))
        assertTrue(File(staging, "model.onnx").isFile)

        store.abandon(e)
        assertFalse(staging.exists())
        fill(store.stagingDir(other), other)
        store.commit(other, File(root, ".staging/b-2"))
        File(root, ".staging/stray").mkdirs()
        VoicePackStore(root).cleanup(catalog(e, other))
        assertFalse(File(root, ".staging").exists())
        assertEquals(VoicePackStatus.Installed, store.status(other))
    }

    @Test
    fun deleteRemovesOnlyThatPack() {
        val a = entry("a")
        val b = entry("b")
        fill(versionDir(a), a)
        fill(versionDir(b), b)
        store.delete("a")
        assertFalse(File(root, "a").exists())
        assertEquals(VoicePackStatus.NotInstalled, store.status(a))
        assertEquals(VoicePackStatus.Installed, store.status(b))
    }

    @Test
    fun unsafeIdsAreRejected() {
        for (id in listOf("", ".", "..", ".staging", "a/b", "..\\x")) {
            try {
                store.delete(id)
                fail("id '$id' accepted")
            } catch (_: IllegalArgumentException) {}
        }
        assertTrue(tmp.root.exists())
    }

    @Test
    fun freeBytesComesFromTheFilesystem() {
        assertEquals(1234L, store.freeBytes())
        assertEquals(50L * 1024 * 1024, VoicePackStore.SPACE_MARGIN)
    }
}
