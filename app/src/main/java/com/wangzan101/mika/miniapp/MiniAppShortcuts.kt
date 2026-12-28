package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Icon
import com.wangzan101.mika.R
import com.wangzan101.mika.core.miniapp.MiniAppEntry
import com.wangzan101.mika.core.miniapp.MiniAppStore

/**
 * Put the small application on the desktop (Design Draft §8.4): A small application has a fixed shortcut. Click it to open its own interface ([MiniAppActivity], start a new task)。
 * The number is determined by the mini-application id ([shortcutId]). If you put it again, it will update that one; if the mini-application is deleted, it will be deactivated according to the number ([remove])。
 * minSdk 29, directly use the system's ShortcutManager。
 */
object MiniAppShortcuts {
    private const val TAG = "MiniAppShortcuts"
    internal const val ICON_PX = 192
    private const val ACCENT = 0xFF0A7CFF.toInt()

    /** The shortcut number: `miniapp:<id>`, is the same every time for the same small application.*/
    fun shortcutId(appId: String): String = "miniapp:$appId"

    /** The character drawn in the circle when there is no icon.png: the first character after removing the blanks from the name (expressions, etc. are not separated), use "small" for empty names. English to uppercase.*/
    fun letter(name: String): String {
        val t = name.trim()
        if (t.isEmpty()) return "S"
        val end = t.offsetByCodePoints(0, 1)
        return t.substring(0, end).uppercase()
    }

    /**
   * The image solved by the current version of icon.png; it is null when it does not exist, cannot be solved, or the size is outrageous. Read the disk and put it in the background thread。
   * icon.png comes from the small application package (the imported one is not trustworthy): a few KB PNG can also declare tens of thousands of pixels on the side, and the whole picture will be solved or exploded,
   * Either "too large bitmap" is thrown when drawing (it cannot be connected on the drawing path, and the sidebar collapses as soon as it is opened). So first read only the size, press [sampleSize]
   * Reject the outrageous ones and shrink them to near [ICON_PX]Solution。
     */
    fun icon(store: MiniAppStore, appId: String): Bitmap? = runCatching {
        store.read(appId, "icon.png")?.let { bytes ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sample = sampleSize(bounds.outWidth, bounds.outHeight) ?: return@let null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }.onFailure { MikaLog.w(TAG, "icon of $appId", it) }.getOrNull()

    /** The upper limit of the icon side length: it is incomprehensible if it exceeds it (a few hundred pixels for normal icons).*/
    internal const val MAX_ICON_SIDE = 4096

    /** The solved image can only have this many pixels at most (within 4 MB), and the same applies to long and thin images.*/
    internal const val MAX_DECODED_PIXELS = 1024L * 1024L

    /**
   * Use inSampleSize (power of 2) to solve the icon of [width]×[height]: shrink to the smallest one that is not less than [ICON_PX] on both sides,
   * And the solved pixels do not exceed [MAX_DECODED_PIXELS]. When the size cannot be read (≤0) or one side exceeds [MAX_ICON_SIDE], it is null. solution。
     */
    internal fun sampleSize(width: Int, height: Int): Int? {
        if (width <= 0 || height <= 0 || width > MAX_ICON_SIDE || height > MAX_ICON_SIDE) return null
        var sample = 1
        while (width / (sample * 2) >= ICON_PX && height / (sample * 2) >= ICON_PX) sample *= 2
        while ((width / sample).toLong() * (height / sample) > MAX_DECODED_PIXELS) sample *= 2
        return sample
    }

    /**
   * Please add a shortcut to open [entry] on your desktop (draw the first character of the name when [icon] is null). The desktop does not support fixed shortcuts and returns false when the request is not sent.e。
   * Rreturning true only means that the desktop has accepted the request (it will ask the user if he wants to add it), but it does not guarantee that the user clicks Add.。
     */
    fun pin(context: Context, entry: MiniAppEntry, icon: Bitmap?): Boolean {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
        if (!manager.isRequestPinShortcutSupported) return false
        // The shortcut's intent must have an action; start a new task, and each mini-application has a recent task grid (intent is distinguished by id)
        val open = MiniAppActivity.intent(context, entry.id).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val info = ShortcutInfo.Builder(context, shortcutId(entry.id))
            .setShortLabel(entry.name.ifBlank { context.getString(R.string.miniapp_flag_title) })
            .setLongLabel(entry.name.ifBlank { context.getString(R.string.miniapp_flag_title) })
            .setIcon(Icon.createWithAdaptiveBitmap(adaptive(icon ?: letterIcon(entry.name))))
            .setIntent(open)
            .build()
        return runCatching {
            // The one that has been let go (still enabled): update the name and icon, and the one on the desktop will change accordingly.
            if (manager.pinnedShortcuts.any { it.id == info.id && it.isEnabled }) manager.updateShortcuts(listOf(info))
            manager.requestPinShortcut(info, null)
        }.onFailure { MikaLog.w(TAG, "pin ${entry.id}", it) }.getOrDefault(false)
    }

    /** The small application is deleted: The shortcut on the desktop is deactivated (clicking on it prompts "This small application is no longer available"), and nothing is done until it is released.*/
    fun remove(context: Context, appId: String) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        runCatching { manager.disableShortcuts(listOf(shortcutId(appId)), context.getString(R.string.miniapp_unavailable)) }
            .onFailure { MikaLog.w(TAG, "disable $appId", it) }
    }

    /** The first character of the name is painted on the background of the accent color (accent of the light theme); the desktop is cut according to its own shape.*/
    private fun letterIcon(name: String): Bitmap {
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(ACCENT)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = ICON_PX * 0.36f
        }
        val y = ICON_PX / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letter(name), ICON_PX / 2f, y, paint)
        return bmp
    }

    /** The safe area of ​​the adaptive icon only occupies the middle 72/108: The icon is indented and left blank around it, and the desktop does not cut off the image when it is rounded or squared.*/
    private fun adaptive(src: Bitmap): Bitmap {
        val size = ICON_PX * 108 / 72
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(src.getPixel(0, 0).takeIf { Color.alpha(it) == 0xff } ?: Color.WHITE)
        val inset = (size - ICON_PX) / 2f
        canvas.drawBitmap(Bitmap.createScaledBitmap(src, ICON_PX, ICON_PX, true), inset, inset, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
}
