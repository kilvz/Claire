package com.wangzan101.mika.cap.web

import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 *data: the content in the URL: the type of header, followed by Base64 or percent-encoded positive text。
 *Before decoding, first determine the upper limit according to the length (Base64 every 4 words is 3 bytes, percent encoding each byte is at least 1 word), the excess is not solved;
 *In the process of solving, check the solved size once every time you write a paragraph. If it exceeds the limit, stop immediately. Do not solve the entire content first and then reject it. After solving, check the actual size again. Small。
 * Unsolvable (bad Base64, incomplete percent sign) gives [BAD]。
 */
internal object DataUrl {
    /** It is written in the same way as the reasons recorded there.*/
    const val TOO_LARGE = WebDownloads.TOO_LARGE
    const val BAD = "bad_data_url"

    /** The output buffer is reserved according to this number of words first, not according to the length of the main text in the URL (the maximum text length can be up to 60 MiB).*/
    private const val INITIAL_CAPACITY = 65_536
    /** Unescaped ordinary characters are written in this number to avoid compiling a large UTF-8 temporary array for an entire long text.*/
    private const val PLAIN_CHUNK = 8_192

    sealed interface Content {
        data class Ok(val mime: String?, val bytes: ByteArray) : Content

        /** [mime] Try to extract it from the head and give it a name for the failure record.*/
        data class Failed(val mime: String?, val error: String) : Content
    }

    fun decode(url: String, maxBytes: Long): Content {
        val comma = url.indexOf(',')
        val header = if (comma < 0) "" else url.substring(0, comma)
        // The protocol name can be in either upper or lower case (the download monitor is usually given by data:); remove it and then get the type
        val meta = header.dropWhile { it != ':' }.drop(1)
        val mime = meta.substringBefore(';').ifBlank { null }
        val base64 = header.endsWith(";base64", true)
        val payloadLength = if (comma < 0) 0L else (url.length - comma - 1).toLong()
        val limit = if (base64) maxBytes * 4 / 3 + 8 else maxBytes * 3
        if (payloadLength > limit) return Content.Failed(mime, TOO_LARGE)
        val bytes = try {
            if (base64) {
                Base64.getDecoder().decode(if (comma < 0) "" else url.substring(comma + 1))
            } else {
                // Read directly from the entire URL by range, without making another copy for the main text.
                decodePayload(url, if (comma < 0) url.length else comma + 1, url.length, maxBytes)
            }
        } catch (_: TooLarge) {
            return Content.Failed(mime, TOO_LARGE)
        } catch (_: Exception) {
            return Content.Failed(mime, BAD)
        }
        if (bytes.size > maxBytes) return Content.Failed(mime, TOO_LARGE)
        return Content.Ok(mime, bytes)
    }

    /** When half of the solution exceeds the upper limit: [decode] is recorded as [TOO_LARGE] to distinguish it from bad content.*/
    private class TooLarge : Exception()

    /**
   * Non-Base64 content: + and spaces are retained as they are, %HH directly gives a byte, unescaped Unicode is compiled according to UTF-8 code。
   * Starting from [from] and ending with [to] (exclusive) are the text; check the size every time you write a paragraph, and stop immediately if it exceeds [maxBytes]。
     */
    private fun decodePayload(url: String, from: Int, to: Int, maxBytes: Long): ByteArray {
        fun hex(c: Char) = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }
        val out = ByteArrayOutputStream(minOf(to - from, INITIAL_CAPACITY))
        fun check() {
            if (out.size().toLong() > maxBytes) throw TooLarge()
        }
        fun write(bytes: ByteArray) {
            out.write(bytes)
            check()
        }
        var start = from
        while (start < to) {
            if (url[start] != '%') {
                val end = url.indexOf('%', start).let { if (it < 0 || it > to) to else it }
                var i = start
                while (i < end) {
                    var j = minOf(end, i + PLAIN_CHUNK)
                    // Should the agent be split? If split, the two halves will be encoded as ?
                    if (j < end && Character.isHighSurrogate(url[j - 1]) && Character.isLowSurrogate(url[j])) j++
                    write(url.substring(i, j).toByteArray(Charsets.UTF_8))
                    i = j
                }
                start = end
            } else {
                require(start + 2 < to) { "incomplete percent escape" }
                val high = hex(url[start + 1])
                val low = hex(url[start + 2])
                require(high >= 0 && low >= 0) { "invalid percent escape" }
                write(byteArrayOf(((high shl 4) or low).toByte()))
                start += 3
            }
        }
        return out.toByteArray()
    }
}
