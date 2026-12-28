package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.diag.MikaLog
import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import com.wangzan101.mika.core.screen.uistate.normalize
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Both built-in models run on-device; the same frame is recognized in parallel, and the bitmap is released only after both finish. If both fail, throw an exception (do not treat it as no text).
 * When the UI language is Uyghur, add one more that recognizes Arabic script ([ArabicScriptOcr]); if it fails or isn't installed, the other two are unaffected.
 */
internal object PhoneOcr {
    private const val TAG = "PhoneOcr"

    /** Installed at app startup; if not installed (tests, other processes) only the two built-in models are available. */
    @Volatile var arabicScript: ArabicScriptOcr? = null
    private val arabicThread by lazy { Executors.newSingleThreadExecutor { Thread(it, "arabic-ocr").apply { isDaemon = true } } }

    private val chinese: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    private val latin: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun read(bitmap: Bitmap): List<VisibleTextLine> {
        val recognizers = try { listOf(chinese, latin) } catch (e: Exception) {
            bitmap.recycle()
            throw e
        }
        val image = try { InputImage.fromBitmap(bitmap, 0) } catch (e: Exception) {
            bitmap.recycle()
            throw e
        }
        return suspendCancellableCoroutine { continuation ->
            val configured = arabicScript
            val arabicEnabled = configured != null && runCatching { configured.enabled() }.getOrDefault(false)
            if (configured != null && !arabicEnabled) configured.release()
            val arabic = configured?.takeIf { arabicEnabled }
            val remaining = AtomicInteger(recognizers.size + if (arabic != null) 1 else 0)
            val succeeded = AtomicInteger(0)
            val lines = Collections.synchronizedList(mutableListOf<VisibleTextLine>())
            val arabicLines = Collections.synchronizedList(mutableListOf<VisibleTextLine>())

            fun finish(result: Text?) {
                if (result != null) succeeded.incrementAndGet()
                result?.textBlocks?.forEach { block -> block.lines.forEach { line ->
                    val box = line.boundingBox ?: return@forEach
                    val value = line.text.trim()
                    // Some recognizers report no confidence (0); treat that as absent
                    if (value.isNotEmpty()) lines += VisibleTextLine(value, listOf(
                        normalize(box.left, bitmap.width), normalize(box.top, bitmap.height),
                        normalize(box.right, bitmap.width), normalize(box.bottom, bitmap.height),
                    ), line.confidence.takeIf { it > 0f })
                } }
                if (remaining.decrementAndGet() == 0) {
                    val complete = ArabicScriptLines.merge(lines.toList(), arabicLines.toList())
                    bitmap.recycle()
                    // Both failing is not "no text on screen": report the error as it is, so the screen-read result can write ocr: failed
                    if (continuation.isActive) {
                        if (succeeded.get() == 0) continuation.resumeWithException(IllegalStateException("text recognition failed"))
                        else continuation.resume(complete)
                    }
                }
            }

            if (arabic != null) try {
                arabicThread.execute {
                    try {
                        val found = arabic.read(bitmap)
                        if (found != null) {
                            arabicLines += found
                            succeeded.incrementAndGet()
                        }
                    } catch (e: Throwable) {
                        MikaLog.w(TAG, "Arabic-script recognizer failed", e)
                    }
                    finish(null)
                }
            } catch (e: Exception) {
                MikaLog.w(TAG, "Arabic-script recognizer failed", e)
                finish(null)
            }

            for (recognizer in recognizers) try {
                val task: Task<Text> = recognizer.process(image)
                task.addOnCompleteListener { done ->
                    if (!done.isSuccessful) MikaLog.w(TAG, "recognizer failed", done.exception)
                    finish(if (done.isSuccessful) done.result else null)
                }
            } catch (e: Exception) {
                MikaLog.w(TAG, "recognizer failed", e)
                finish(null)
            }
        }
    }
}
