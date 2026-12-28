package com.wangzan101.mika.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class McpSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun settings() = McpSettings(tmp.root, AesGcmKeyCipher { key })

    @Test fun offByDefaultAndTheSwitchSurvivesARestart() {
        assertFalse(settings().enabled.value)
        assertEquals(McpSettings.DEFAULT_PORT, settings().port)
        settings().setEnabled(true)
        assertTrue(settings().enabled.value)
        settings().setEnabled(false)
        assertFalse(settings().enabled.value)
    }

    @Test fun unreadableFileMeansOff() {
        tmp.root.resolve("mcp.json").writeText("{oops")
        assertFalse(settings().enabled.value)
    }

    @Test fun tokenIsRandomStableAndStoredEncrypted() {
        val token = settings().token()
        assertTrue(token.length >= 40)
        assertEquals(token, settings().token())
        // The file holds ciphertext, so the plaintext cannot be read from it
        val raw = tmp.root.resolve("mcp-token.bin").readBytes()
        assertFalse(String(raw, Charsets.ISO_8859_1).contains(token))
        // With a different key (for example the keystore is gone after a reinstall) the old token can no longer be decrypted, and a new one is generated
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertNotEquals(token, McpSettings(tmp.root, AesGcmKeyCipher { other }).token())
    }

    @Test fun startupHandsTheLegacyTokenDigestOverForMigration() {
        val token = settings().token()
        val migrated = mutableListOf<String>()
        McpSettings(tmp.root, AesGcmKeyCipher { key }, migrateTaskOwner = { migrated += it })
        assertEquals(listOf(com.wangzan101.mika.core.remote.RemoteOwnership.of(token)), migrated)
        // Do not generate or migrate when no token file exists yet
        val empty = tmp.newFolder()
        McpSettings(empty, AesGcmKeyCipher { key }, migrateTaskOwner = { migrated += it })
        assertFalse(empty.resolve("mcp-token.bin").exists())
    }

    @Test fun regenerateReplacesTheToken() {
        val s = settings()
        val old = s.token()
        val fresh = s.regenerate()
        assertNotEquals(old, fresh)
        assertEquals(fresh, s.token())
        assertEquals(fresh, settings().token())
    }

    @Test fun portChangePersistsAndReloads() {
        val s = settings()
        assertEquals(McpSettings.DEFAULT_PORT, s.port)
        s.setPort(9123)
        assertEquals(9123, s.port)
        // Re-reading (at the next start) keeps the same value, and other settings such as the switch are unaffected
        s.setEnabled(true)
        val reloaded = settings()
        assertEquals(9123, reloaded.port)
        assertTrue(reloaded.enabled.value)
    }

    @Test fun portOutsideRangeIsRejected() {
        val s = settings()
        for (bad in listOf(1023, 65536, 0, -1)) {
            try {
                s.setPort(bad); fail("port $bad should be rejected")
            } catch (_: IllegalArgumentException) {}
        }
        assertEquals(McpSettings.DEFAULT_PORT, s.port)
        assertEquals(McpSettings.DEFAULT_PORT, settings().port)
    }

    @Test fun handEditedPortInFileStillRead() {
        // Before this change, port in mcp.json could only be edited by hand; such existing configs keep being read from it
        tmp.root.resolve("mcp.json").writeText("""{"enabled":false,"port":9123,"historyEnabled":false}""")
        assertEquals(9123, settings().port)
    }
}
