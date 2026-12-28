package com.wangzan101.mika.browser

import com.wangzan101.mika.cap.web.DataUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** Routing, naming, and content decoding for blob:/data: downloads in the built-in browser; does not run on a device. */
class PageDownloadsTest {
    @Test
    fun routesOnlyWebBlobAndDataAddresses() {
        assertEquals(PageDownloads.Kind.WEB, PageDownloads.kind("https://example.com/a.pdf"))
        assertEquals(PageDownloads.Kind.WEB, PageDownloads.kind("HTTP://example.com/a.pdf"))
        assertEquals(PageDownloads.Kind.BLOB, PageDownloads.kind("blob:https://example.com/1a2b"))
        assertEquals(PageDownloads.Kind.DATA, PageDownloads.kind("DATA:text/plain,hi"))
        assertNull(PageDownloads.kind("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(PageDownloads.kind("file:///sdcard/a.pdf"))
        assertNull(PageDownloads.kind("content://com.example/a.pdf"))
        assertNull(PageDownloads.kind(""))
    }

    @Test
    fun schemeCaseIsNormalizedBeforeRouting() {
        assertEquals("http://example.com/a.pdf", PageDownloads.normalized("HTTP://example.com/a.pdf"))
        assertEquals("https://example.com/a.pdf", PageDownloads.normalized("HtTpS://example.com/a.pdf"))
        assertEquals("data:text/plain,hi", PageDownloads.normalized("DATA:text/plain,hi"))
        assertEquals("blob:https://a/1", PageDownloads.normalized("blob:https://a/1"))
        // Unrecognized schemes and missing schemes are returned as-is
        assertEquals("not a url", PageDownloads.normalized("not a url"))
        assertEquals("", PageDownloads.normalized(""))
        assertEquals("intent://scan/#Intent;scheme=zxing;end", PageDownloads.normalized("intent://scan/#Intent;scheme=zxing;end"))
        // Only change the scheme name, leave the host and path that follow untouched
        assertEquals("http://Example.COM/A?B=C", PageDownloads.normalized("HTTP://Example.COM/A?B=C"))
        // Routing and decoding use the same address: an uppercase scheme is recognized as WEB, and normalizing it yields lowercase
        assertEquals(PageDownloads.Kind.WEB, PageDownloads.kind("HtTpS://example.com/a.pdf"))
        assertEquals("https://example.com/a.pdf", PageDownloads.normalized("HtTpS://example.com/a.pdf"))
    }

    @Test
    fun pickedNameFollowsHeaderThenPageThenMime() {
        assertEquals("from-header.pdf", PageDownloads.name("attachment; filename=\"from-header.pdf\"", "page.csv", "text/plain"))
        assertEquals("page.csv", PageDownloads.name(null, "page.csv", "text/plain"))
        // Names from the page are sanitized the same way: strip the path
        assertEquals("x.sh", PageDownloads.name(null, "../../x.sh", null))
        // Fall back to download when nothing is available, and add an extension by type when missing
        assertEquals("download", PageDownloads.name(null, null, null))
        assertEquals("download.csv", PageDownloads.name(null, "", "text/csv"))
        assertEquals("report.csv", PageDownloads.name(null, "report", "text/csv"))
        // Overly long names are truncated, keeping the extension
        val capped = PageDownloads.name(null, "a".repeat(200) + ".pdf", null)
        assertTrue(capped, capped.length <= 80 && capped.endsWith(".pdf"))
    }

    @Test
    fun overlongPageDownloadNameStaysBounded() {
        // An overlong name from <a download> stays bounded and keeps its extension
        val name = PageDownloads.name(null, "a".repeat(5_000) + ".pdf", null)
        assertTrue(name, name.length <= 100)
        assertTrue(name, name.endsWith(".pdf"))
    }

    @Test
    fun contentTypeIsKeptOnlyWhenItLooksLikeOne() {
        assertEquals("text/csv", PageDownloads.mimeOf("text/csv; charset=utf-8"))
        assertEquals("image/png", PageDownloads.mimeOf("IMAGE/PNG"))
        assertNull(PageDownloads.mimeOf(""))
        assertNull(PageDownloads.mimeOf(null))
        // Weird types reported by the page are not passed to the download library
        assertNull(PageDownloads.mimeOf("<script>"))
        assertNull(PageDownloads.mimeOf("text"))
        assertNull(PageDownloads.mimeOf("text/"))
    }

    @Test
    fun dataUrlDecodesBase64AndPercentPayloads() {
        val base64 = DataUrl.decode("data:text/plain;base64,aGVsbG8=", 1024) as DataUrl.Content.Ok
        assertEquals("text/plain", base64.mime)
        assertArrayEquals("hello".toByteArray(), base64.bytes)

        val raw = DataUrl.decode("data:application/octet-stream,%FF%80+a", 1024) as DataUrl.Content.Ok
        assertEquals("application/octet-stream", raw.mime)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x80.toByte(), 0x2B, 0x61), raw.bytes)

        // Without a type header there is no type; the content is still the raw text
        val plain = DataUrl.decode("data:,abc", 1024) as DataUrl.Content.Ok
        assertNull(plain.mime)
        assertEquals("abc", String(plain.bytes))

        // The scheme is recognized in any case; the type does not carry "DATA:" into the name
        val upper = DataUrl.decode("DATA:text/csv;base64,YSxi", 1024) as DataUrl.Content.Ok
        assertEquals("text/csv", upper.mime)
        assertArrayEquals("a,b".toByteArray(), upper.bytes)
        assertEquals("download.csv", PageDownloads.name(null, null, upper.mime))
    }

    @Test
    fun dataUrlRejectsBadPayloadsAndOversizedContent() {
        for (payload in listOf("%", "%0", "%GG", "%G0", "abc%2")) {
            val failed = DataUrl.decode("data:application/octet-stream,$payload", 1024) as DataUrl.Content.Failed
            assertEquals(payload, DataUrl.BAD, failed.error)
        }
        assertEquals(DataUrl.BAD, (DataUrl.decode("data:text/plain;base64,!!!!", 1024) as DataUrl.Content.Failed).error)
        // Judged by length: oversized base64 is rejected before decoding
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain;base64," + "A".repeat(200), 30) as DataUrl.Content.Failed).error)
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain," + "a".repeat(100), 30) as DataUrl.Content.Failed).error)
        // Still verify the actual size after decoding: 64 bytes of content passes the length check at a limit of 60, but is rejected after decoding
        val b64 = Base64.getEncoder().encodeToString(ByteArray(64))
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain;base64,$b64", 60) as DataUrl.Content.Failed).error)
        // The failure record still carries the type, which makes naming easier
        assertEquals("text/plain", (DataUrl.decode("data:text/plain;base64,!!!!", 1024) as DataUrl.Content.Failed).mime)
    }

    @Test
    fun dataUrlStopsAtByteLimitWhileDecoding() {
        // Non-Base64: passes the length check (300 chars < 3x the limit of 200), but the decoded bytes exceed 200, so it stops after writing a bit past 200
        val payload = "雪".repeat(100) // each char is 3 bytes, 300 bytes total
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain,$payload", 200) as DataUrl.Content.Failed).error)
        // Small content within the limit works as before
        assertEquals(300, (DataUrl.decode("data:text/plain,$payload", 400) as DataUrl.Content.Ok).bytes.size)
        // Exactly at the limit is also allowed
        assertEquals(300, (DataUrl.decode("data:text/plain,$payload", 300) as DataUrl.Content.Ok).bytes.size)
        // Mixing percent escapes and multi-byte chars: 32 chars passes the length check (at a limit of 60, up to 180 chars are allowed), but the actual decoded bytes exceed the limit, so it stops halfway
        assertEquals(
            DataUrl.TOO_LARGE,
            (DataUrl.decode("data:text/plain,%41" + "雪".repeat(30), 60) as DataUrl.Content.Failed).error,
        )
    }
}
