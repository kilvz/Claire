package com.wangzan101.mika.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Writes files into a MediaStore collection [collection] and a relative directory (e.g. `Pictures/Claire`), no storage permission needed.
 * Saving to gallery, music library, video library, downloads, pre-share copies and browser downloads all go through here; there is only this one flow:
 * first create a pending (IS_PENDING) record and publish only after writing finishes, so other apps never see half a file; on write failure or cancellation delete the record;
 * duplicate names get a sequence number from the system, the actual name is fetched via [displayName]; empty shells left when the process is killed mid-write are deleted by [cleanPending] on next start.
 */
internal class MediaStoreWriter(context: Context, val collection: Uri, directory: String) {
    /** Relative directory, without leading or trailing "/". */
    val directory: String = directory.trim('/')
    val resolver: ContentResolver = context.contentResolver
    private val packageName: String = context.packageName

    class Written<T>(val uri: Uri, val result: T)

    /** Create a pending record; null if the system refuses to create one. */
    fun create(name: String, mime: String?): Uri? = resolver.insert(collection, ContentValues().apply {
        put(MediaColumns.DISPLAY_NAME, name)
        put(MediaColumns.RELATIVE_PATH, "$directory/")
        mime?.takeIf { it.isNotBlank() }?.let { put(MediaColumns.MIME_TYPE, it) }
        put(MediaColumns.IS_PENDING, 1)
    })

    /** Publish after writing; returns whether exactly this row was updated. */
    fun publish(uri: Uri): Boolean =
        resolver.update(uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null) == 1

    /** Delete a record that was not written successfully. */
    fun discard(uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }

    /** The actual name of this row (the system may have changed it due to a duplicate). */
    fun displayName(uri: Uri): String? =
        resolver.query(uri, arrayOf(MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    /**
     * Create the record, let [body] write into it, publish; if any step throws, delete the record and rethrow.
     * When [requirePublished] is true, a publish that did not take effect (the record is gone) also counts as failure.
     */
    inline fun <T> write(name: String, mime: String?, requirePublished: Boolean = false, body: (OutputStream) -> T): Written<T> {
        val uri = create(name, mime) ?: throw IllegalStateException("MediaStore insert failed")
        try {
            val result = (resolver.openOutputStream(uri) ?: throw IllegalStateException("MediaStore openOutputStream failed")).use(body)
            if (!publish(uri) && requirePublished) throw IOException("MediaStore publish failed")
            return Written(uri, result)
        } catch (e: Throwable) {
            discard(uri)
            throw e
        }
    }

    /**
     * Read [input] and write it through without loading the whole file into memory; check coroutine cancellation between chunks, leaving no half file on cancellation.
     * Each chunk read is first handed to [onChunk] (size limit, digest); if it throws, abort the same way and delete the record. The result is the number of bytes written.
     */
    suspend fun copy(
        input: InputStream,
        name: String,
        mime: String?,
        requirePublished: Boolean = false,
        onChunk: (ByteArray, Int) -> Unit = { _, _ -> },
    ): Written<Long> = write(name, mime, requirePublished) { out ->
        val buf = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            size += n
            onChunk(buf, n)
            out.write(buf, 0, n)
        }
        currentCoroutineContext().ensureActive()
        size
    }

    /** Delete unfinished records this app left in this directory (including subdirectories): a process killed mid-write leaves an IS_PENDING shell. */
    fun cleanPending() {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${MediaColumns.IS_PENDING} = 1 AND ${MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaColumns.OWNER_PACKAGE_NAME} = ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("$directory/%", packageName))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        val ids = resolver.query(collection, arrayOf(MediaColumns._ID), args, null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }.orEmpty()
        for (id in ids) discard(ContentUris.withAppendedId(collection, id))
    }

    companion object {
        /** "Download/Claire": files saved to the phone. */
        fun downloads(context: Context) = MediaStoreWriter(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/Claire")
        /** "Download/Claire/share": standalone copies made before sharing with other apps. */
        fun shareCopies(context: Context) = MediaStoreWriter(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/Claire/share")
        /** "Pictures/Claire". */
        fun pictures(context: Context) = MediaStoreWriter(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/Claire")
        /** "Music/Claire". */
        fun music(context: Context) = MediaStoreWriter(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "Music/Claire")
        /** "Movies/Claire". */
        fun movies(context: Context) = MediaStoreWriter(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "Movies/Claire")

        /** On startup clean the shells left unfinished last time in each directory; "Download/Claire" is cleaned together with the share copies under it. A failure in one place does not affect the others. */
        fun cleanAllPending(context: Context) {
            for (target in listOf(downloads(context), pictures(context), music(context), movies(context))) {
                runCatching { target.cleanPending() }
            }
        }
    }
}
