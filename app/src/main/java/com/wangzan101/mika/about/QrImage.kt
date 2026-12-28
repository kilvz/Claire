package com.wangzan101.mika.about

import android.content.Context
import com.wangzan101.mika.R
import com.wangzan101.mika.media.MediaStoreWriter

/** The author's WeChat QR code (bundled with the app; replacing the code only means replacing res/drawable-nodpi/wechat_qr.jpg). */
object QrImage {
    val RES = R.drawable.wechat_qr
    private const val FILE_NAME = "Claire-author-wechat.jpg"

    /**
     * Saved into the gallery's Pictures/Claire. Writing a newly created image through MediaStore needs no storage permission (true
     * since Android 10, and Claire supports Android 11 as its minimum).
     * It stays pending until fully written, so other apps never see half an image; the row is deleted on failure.
     */
    fun saveToPictures(context: Context): Boolean = runCatching {
        MediaStoreWriter.pictures(context).write(FILE_NAME, "image/jpeg") { out ->
            context.resources.openRawResource(RES).use { it.copyTo(out) }
        }
        true
    }.getOrDefault(false)
}
