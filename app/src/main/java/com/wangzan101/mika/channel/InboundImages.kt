package com.wangzan101.mika.channel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.IOException

data class PreparedInboundImage(val bytes: ByteArray, val extension: String)

/**
 * The images received by the chat channel are shrunk before entering the task workspace, and fall within the image budget of read_file (5 MiB, see MAX_IMAGE of SandboxTools),
 *The format is only png/jpg/webp recognized by read_file. png, jpg, and webp that were originally in the budget are returned as they are; the rest (gif, over-budget, and other formats))
 *Decode and re-encode according to boundary sampling, the longest side is 4096, the pixels do not exceed 8M, and the entire image is not reduced to its original size. [IOException] cannot be solved and the caller cannot close the image. Reasoning。
 */
fun prepareInboundImage(bytes: ByteArray, extension: String): PreparedInboundImage {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0 || width.toLong() * height > 64L * 1024 * 1024)
        throw IOException("Invalid image dimensions")
    var sample = 1
    // Round up: an odd dimension such as 8193 must not decode to 4097 at sample=2.
    while ((width + sample - 1) / sample > 4096 || (height + sample - 1) / sample > 4096 ||
        ((width + sample - 1) / sample).toLong() * ((height + sample - 1) / sample) > 8L * 1024 * 1024) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    var bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: throw IOException("Cannot decode image")
    try {
        if (sample == 1 && bytes.size <= MODEL_IMAGE_BYTES && extension in setOf("png", "jpg", "jpeg", "webp"))
            return PreparedInboundImage(bytes, extension)
        val png = bitmap.hasAlpha()
        while (true) {
            val output = ByteArrayOutputStream()
            if (!bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, output))
                throw IOException("Cannot prepare image")
            if (output.size() <= MODEL_IMAGE_BYTES)
                return PreparedInboundImage(output.toByteArray(), if (png) "png" else "jpg")
            val smaller = Bitmap.createScaledBitmap(bitmap, (bitmap.width / 2).coerceAtLeast(1),
                (bitmap.height / 2).coerceAtLeast(1), true)
            if (smaller === bitmap) throw IOException("Cannot fit image into task input")
            bitmap.recycle()
            bitmap = smaller
        }
    } finally { bitmap.recycle() }
}

/** Image extension (lowercase): Use the familiar image extension in the file name (IMG.jpg will not become .jpeg because the Content-Type is image/jpeg),
 * Otherwise, if you look at Content-Type(image/heic → heic), you won’t be able to press [fallback].*/
fun inboundImageExtension(contentType: String?, filename: String, fallback: String = "jpg"): String {
    val fromName = filename.lowercase().substringAfterLast('.', "").takeIf { it in IMAGE_EXTENSIONS }
    val type = contentType?.lowercase().orEmpty()
    return fromName ?: type.takeIf { it.startsWith("image/") && it.length > "image/".length }
        ?.removePrefix("image/")?.substringBefore(';') ?: fallback
}

/** Replace the extension of the file name with [extension]; if the original name does not have an extension, just follow it.*/
fun withInboundExtension(name: String, extension: String): String = name.substringBeforeLast('.', name) + "." + extension

private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")
private const val MODEL_IMAGE_BYTES = 5 * 1024 * 1024
