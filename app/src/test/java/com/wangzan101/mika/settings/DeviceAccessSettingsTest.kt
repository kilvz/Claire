package com.wangzan101.mika.settings

import com.wangzan101.mika.core.device.CredentialKind
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class DeviceAccessSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun settings() = DeviceAccessSettings(tmp.root, AesGcmKeyCipher { key })

    @Test fun defaultsOpenAndPersistsEncrypted() {
        val s = settings()
        assertTrue(s.enabled)
        assertTrue(s.localEnabled)
        s.setCredential(CredentialKind.Password, "Test pass!4")
        assertFalse(tmp.root.resolve("device-access.bin").readText(Charsets.ISO_8859_1).contains("Test pass!4"))
        val reloaded = settings()
        assertTrue(reloaded.enabled)
        reloaded.credential()!!.use { assertEquals("Test pass!4", String(it.value)) }
    }

    @Test fun failureAndProcessRestartCannotResetAttemptPermission() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456"); s.setEnabled(true)
        s.credential()!!.use { assertTrue(s.beginAttempt(it)); assertFalse(s.beginAttempt(it)) }
        val next = settings()
        assertTrue(next.attemptBlocked)
        next.setEnabled(false); next.setEnabled(true)
        assertTrue(next.attemptBlocked)
        next.setCredential(CredentialKind.Pin, "123456")
        assertFalse(next.attemptBlocked)
    }

    @Test fun replacingCredentialInvalidatesAnInFlightCopy() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456"); s.setEnabled(true)
        s.credential()!!.use { old ->
            s.setCredential(CredentialKind.Pin, "654321")
            assertFalse(s.beginAttempt(old))
        }
    }

    @Test fun completionDoesNotUndoConcurrentDisable() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456"); s.setEnabled(true)
        s.credential()!!.use {
            assertTrue(s.beginAttempt(it)); s.setEnabled(false); s.completeAttempt(it)
            assertFalse(s.enabled); assertFalse(s.attemptBlocked)
        }
        s.clearCredential()
        assertNull(settings().credential())
    }

    /** One switch governs both local and remote; the two latches still don't unlock each other: a remote latch doesn't block the local one, and the local latch allows only one attempt and survives restarts. */
    @Test fun oneSwitchServesBothSourcesWithSeparateAttemptLatches() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456")
        s.setEnabled(false)
        assertFalse(s.enabled); assertFalse(s.localEnabled); assertFalse(settings().localEnabled)
        s.setEnabled(true)
        val latching = settings()
        assertTrue(latching.localEnabled)
        latching.credential()!!.use { assertTrue(latching.beginAttempt(it)) }
        assertTrue(latching.attemptBlocked)
        assertTrue(latching.beginLocalAttempt())
        assertFalse(latching.beginLocalAttempt())
        val fresh = settings()
        assertTrue(fresh.attemptBlocked)
        assertFalse(fresh.beginLocalAttempt())
        fresh.credential()!!.use { assertFalse(fresh.beginAttempt(it)) }
    }

    /** Old files have two switches, remote and local: enabled if either is on or a lock-screen password was stored; stays off when both are off and no password was stored. */
    @Test fun oldTwoSwitchFilesMigrateToTheOneSwitch() {
        fun old(remote: Boolean, local: Boolean, pin: Boolean): Boolean {
            val o = buildString {
                append("""{"enabled":$remote,"local_enabled":$local,"blocked":false,"local_blocked":false""")
                append(if (pin) ""","revision":"r1","kind":"Pin","credential":"123456"}""" else ""","revision":""}""")
            }
            tmp.root.resolve("device-access.bin").writeBytes(AesGcmKeyCipher { key }.encrypt(o.toByteArray()))
            return settings().enabled
        }
        assertTrue(old(remote = true, local = false, pin = false))
        assertTrue(old(remote = false, local = true, pin = false))
        assertTrue(old(remote = false, local = false, pin = true))
        assertFalse(old(remote = false, local = false, pin = false))
    }

    @Test fun corruptCiphertextAndLostKeyFailClosed() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456"); s.setEnabled(true)
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertFalse(DeviceAccessSettings(tmp.root, AesGcmKeyCipher { other }).enabled)
        tmp.root.resolve("device-access.bin").writeText("broken")
        assertFalse(settings().enabled)
        assertNull(settings().credential())
    }

    /** "Run on virtual display while locked" defaults to on, persists across restarts, and is independent of "screen on and unlocked". */
    @Test fun virtualDisplayWhileLockedPersistsIndependently() {
        val s = settings()
        assertTrue(s.config.value.virtualDisplayWhileLocked)
        s.setVirtualDisplayWhileLocked(false)
        assertFalse(s.config.value.virtualDisplayWhileLocked)
        assertFalse(settings().config.value.virtualDisplayWhileLocked)
        s.setEnabled(false)
        assertFalse(s.config.value.virtualDisplayWhileLocked)
        assertFalse(s.enabled)
    }

    /** Old files from 0.1.66 with "default off false" are treated as default on after upgrade; only after migration, when the user explicitly turns it off, is off saved. */
    @Test fun virtualDisplayWhileLockedMigratesOldDefaultOffToOn() {
        fun oldWithFalse(): DeviceAccessSettings {
            val o = """{"unlock":true,"virtual_display_while_locked":false,"blocked":false,"local_blocked":false,"revision":""}"""
            tmp.root.resolve("device-access.bin").writeBytes(AesGcmKeyCipher { key }.encrypt(o.toByteArray()))
            return settings()
        }
        assertTrue(oldWithFalse().config.value.virtualDisplayWhileLocked)
        val s = oldWithFalse()
        s.setVirtualDisplayWhileLocked(false)
        assertFalse(settings().config.value.virtualDisplayWhileLocked)
    }
}
