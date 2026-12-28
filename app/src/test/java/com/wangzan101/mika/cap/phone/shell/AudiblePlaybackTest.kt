package com.wangzan101.mika.cap.phone.shell

import com.wangzan101.mika.cap.phone.shell.AudiblePlayback.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Actually audible" = playing and not silenced for any reason; when the mute reason can't be read we can't tell, so started alone doesn't count as audible. */
class AudiblePlaybackTest {
    @Test fun startedAndUnmutedIsAudibleMutedOrPausedIsNot() {
        val players = listOf(
            Player(1, 10123, started = true, mutedBy = 0),
            // Blocked by PLAY_AUDIO (MUTED_BY_OP_PLAY_AUDIO): the player still exists, but there's no sound
            Player(2, 10124, started = true, mutedBy = 1 shl 3),
            // The app itself turned the volume down to 0
            Player(3, 10125, started = true, mutedBy = 1 shl 4),
            Player(4, 10126, started = false, mutedBy = 0),
        )
        assertEquals(setOf(10123), AudiblePlayback.audibleUids(players))
    }

    @Test fun unknownMuteReasonMeansCannotTell() {
        assertNull(AudiblePlayback.audibleUids(listOf(Player(1, 10123, started = true, mutedBy = null))))
        // For something not playing, an unreadable mute reason doesn't matter
        assertEquals(emptySet<Int>(), AudiblePlayback.audibleUids(listOf(Player(1, 10123, started = false, mutedBy = null))))
    }

    @Test fun keysMatchPackageAndUser() {
        val owners = mapOf(10123 to setOf("shop.app"), 1010123 to setOf("shop.app"), 10200 to setOf("a.app", "a.helper"))
        val candidates = mapOf("shop.app" to ("shop.app" to 0), "shop.app@10" to ("shop.app" to 10), "a.helper" to ("a.helper" to 0))
        assertEquals(setOf("shop.app"), AudiblePlayback.audibleKeys(setOf(10123), candidates) { owners[it].orEmpty() })
        assertEquals(setOf("shop.app@10"), AudiblePlayback.audibleKeys(setOf(1010123), candidates) { owners[it].orEmpty() })
        // Packages sharing a uid count as the same
        assertEquals(setOf("a.helper"), AudiblePlayback.audibleKeys(setOf(10200), candidates) { owners[it].orEmpty() })
    }

    @Test fun readsMuteReasonsFromAudioDump() {
        val dump = """
            PlaybackActivityMonitor dump time: 10:00:00.000
              players:
              AudioPlaybackConfiguration piid:15 deviceIds:[2] type:android.media.AudioTrack u/pid:10123/4567 state:started attr:AudioAttributes: usage=USAGE_MEDIA sessionId:33 mutedState:none  FormatInfo{}
              AudioPlaybackConfiguration piid:16 deviceIds:[2] type:android.media.AudioTrack u/pid:10124/4568 state:started attr:AudioAttributes: usage=USAGE_MEDIA sessionId:34 mutedState:opPlayAudio clientVolume  FormatInfo{}
              AudioPlaybackConfiguration piid:17 deviceIds:[2] type:android.media.AudioTrack u/pid:10125/4569 state:started attr:AudioAttributes: usage=USAGE_MEDIA sessionId:35 mutedState:appOps  FormatInfo{}
        """.trimIndent()
        val players = AudiblePlayback.parseDumpsys(dump)!!
        assertEquals(listOf(0, 1, 1), players.map { it.mutedBy })
        assertEquals(setOf(10123), AudiblePlayback.audibleUids(players))
        // Before Android 14 there is no mutedState: can't tell
        val old = "PlaybackActivityMonitor\n  AudioPlaybackConfiguration piid:15 deviceId:2 type:android.media.AudioTrack u/pid:10123/4567 state:started attr:AudioAttributes: usage=USAGE_MEDIA sessionId:33"
        assertNull(AudiblePlayback.audibleUids(AudiblePlayback.parseDumpsys(old)!!))
        assertNull(AudiblePlayback.parseDumpsys("Can't find service: audio"))
    }
}
