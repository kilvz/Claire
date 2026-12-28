package com.wangzan101.mika.core.model

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Pcm16Test {
    /** Stereo header for call recording and system audio capture: block align 4, bytes per second = sample rate × 4. */
    @Test fun stereoHeaderIsStandard() {
        val h = Pcm16.wavHeader(4_000, 16_000, channels = 2)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44, h.size)
        assertEquals("RIFF", String(h, 0, 4, Charsets.ISO_8859_1))
        assertEquals(36 + 4_000, b.getInt(4))
        assertEquals("WAVEfmt ", String(h, 8, 8, Charsets.ISO_8859_1))
        assertEquals(16, b.getInt(16))
        assertEquals(1, b.getShort(20).toInt())
        assertEquals(2, b.getShort(22).toInt())
        assertEquals(16_000, b.getInt(24))
        assertEquals(64_000, b.getInt(28))
        assertEquals(4, b.getShort(32).toInt())
        assertEquals(16, b.getShort(34).toInt())
        assertEquals("data", String(h, 36, 4, Charsets.ISO_8859_1))
        assertEquals(4_000, b.getInt(40))
        assertArrayEquals(Pcm16.wavHeader(2, 16_000, 2) + byteArrayOf(1, 2), Pcm16.wav(byteArrayOf(1, 2), 16_000, 2))
    }

    /** Both readers share one chunk-finding routine: parseWav validates the format and mixes down to mono, rawSamples takes data as-is. */
    @Test fun bothReadersFindDataAfterOtherChunks() {
        val wav = Pcm16.wav(Pcm16.toBytes(shortArrayOf(10, 30, -10, -30)), 8_000, channels = 2)
        val list = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put("LIST".toByteArray(Charsets.ISO_8859_1)).putInt(4).put("INFO".toByteArray(Charsets.ISO_8859_1)).array()
        val withList = wav.copyOfRange(0, 36) + list + wav.copyOfRange(36, wav.size)
        val parsed = Pcm16.parseWav(withList)!!
        assertEquals(8_000, parsed.sampleRate)
        assertArrayEquals(shortArrayOf(20, -20), parsed.samples)
        assertArrayEquals(shortArrayOf(10, 30, -10, -30), Pcm16.rawSamples(withList))
        assertNull(Pcm16.parseWav(ByteArray(10)))
        assertArrayEquals(ShortArray(0), Pcm16.rawSamples(ByteArray(10)))
    }

    @Test fun levelUsesTheGivenFullScale() {
        val loud = ShortArray(4) { 8_000 }
        assertEquals(8_000 / 32768f, Pcm16.level(loud), 1e-6f)
        assertEquals(1f, Pcm16.level(loud, fullScale = 8_000.0), 1e-6f)
        assertEquals(1f, Pcm16.level(ShortArray(4) { 16_000 }, fullScale = 8_000.0), 1e-6f)
        assertEquals(1f, Pcm16.level(Pcm16.toBytes(loud), 8, 8_000.0), 1e-6f)
    }
}
