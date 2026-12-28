package com.wangzan101.mika.core.screen.vision

import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.prompt.Feedback
import kotlinx.coroutines.CancellationException
import java.util.Base64
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Images sent to any model (main model's screen reading, screenshots, look-back, vision model) all use this one encoding:
 * JPEG with the long side capped at [MAX_SIDE] and quality [QUALITY]. A full-resolution PNG costs thousands of tokens and megabytes in one image, whereas screen reads rely on the control tree,
 * the image only needs to show layout and text clearly. JPEG is also a format every model service (including local services running on the phone) can decode; originals may be WebP, HEIC, etc.,
 * many services cannot decode them. Which screens must not be sent (protected pages, payment pages) is decided by the caller; this only handles encoding.
 */
object ModelImage {
    const val MAX_SIDE = 1280
    const val QUALITY = 80

    /**
     * In-process image processing implementation, installed at app startup. Used when the caller doesn't pass [ImageOps]: whichever path (sub-agent, future additions)
     * forgets to pass it still sends JPEG, never the original image as-is. Not installed in a pure JVM environment (unit tests), so it is null.
     */
    @Volatile var installed: ImageOps? = null

    /**
     * Encodes into one image to send to the model; uses [installed] when [ops] is null. [screenshotId]: which screen read the image came from; null when not a screen image.
     * When an encoder exists but can't decode (corrupt, format the system doesn't recognize), don't send the original (sending in the original format often makes the service fail the whole request); send a note instead so the model can tell the user truthfully.
     * When neither exists (unit tests), send as-is, detect mime from the file header, and include dimensions if readable.
     */
    fun part(img: ByteArray, ops: ImageOps?, screenshotId: Int? = null): Part {
        val encoder = ops ?: installed ?: return raw(img, screenshotId)
        val jpeg = attempt { encoder.toJpeg(img, MAX_SIDE, QUALITY) } ?: return Part.Text(Feedback["image_unreadable"])
        val size = attempt { encoder.size(jpeg) }
        return Part.Image(Base64.getEncoder().encodeToString(jpeg), "image/jpeg", size?.first ?: 0, size?.second ?: 0, screenshotId)
    }

    private fun raw(img: ByteArray, screenshotId: Int?): Part.Image {
        val size = pngSize(img)
        return Part.Image(Base64.getEncoder().encodeToString(img), mimeOf(img), size?.first ?: 0, size?.second ?: 0, screenshotId)
    }

    /** The size after scaling to [MAX_SIDE] (same algorithm as [ImageOps.toJpeg]); for estimation. */
    fun scaled(width: Int, height: Int): Pair<Int, Int> {
        val f = MAX_SIDE.toDouble() / max(width, height)
        if (f >= 1.0) return width to height
        return max(1, (width * f).roundToInt()) to max(1, (height * f).roundToInt())
    }

    private inline fun <T> attempt(block: () -> T): T? = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    private fun mimeOf(b: ByteArray): String = when {
        b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> "image/jpeg"
        b.size >= 12 && String(b, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "image/webp"
        b.size >= 4 && String(b, 0, 4, Charsets.ISO_8859_1) == "GIF8" -> "image/gif"
        else -> "image/png"
    }

    /** Reads width and height directly from the PNG's IHDR; null when it is not a PNG. */
    private fun pngSize(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 24 || b[0] != 0x89.toByte() || b[1] != 'P'.code.toByte() || b[2] != 'N'.code.toByte() || b[3] != 'G'.code.toByte()) return null
        fun int(at: Int) = ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
        return int(16) to int(20)
    }
}
