package com.wangzan101.mika.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.app.ActivityCompat
import com.wangzan101.mika.browser.ui.findActivity

/**
 * Marker for a runtime permission that has been denied, plus the check for "the system no longer shows a dialog, only the App info page can turn it on"; shared by all entry points (microphone, camera, photos...).
 *
 * Usage: in the permission request callback only [record], don't judge on the spot — when the first dialog is dismissed with Back or cancelled by tapping outside, rationale is also false,
 * on some systems rationale is always false, so judging on the spot would throw the user straight into Settings. Next time the user taps again, ask [blocked]:
 * only when it was denied and none of [permissions] still needs "explain before asking" does it mean the system won't show the dialog again; only then go to the App info page ([appDetailsIntent]).
 *
 * The marker is stored under [key] in the [prefs] file; the file names and keys of entry points already shipped live on users' phones and must not change.
 */
internal class PermissionDenial(
    private val prefs: String,
    private val key: String,
    private vararg val permissions: String,
) {
    fun denied(context: Context): Boolean =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).getBoolean(key, false)

    fun record(context: Context, denied: Boolean) =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().putBoolean(key, denied).apply()

    /** Denied, and the system won't show a dialog nor should we explain again: the only way is to open the app's permission page. */
    fun blocked(context: Context): Boolean {
        val activity = context.findActivity() ?: return false
        return isBlocked(denied(context)) { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
    }

    /** The check itself: denied, and the system doesn't require "explain before asking" for any permission. */
    internal fun isBlocked(denied: Boolean, showRationale: (String) -> Boolean): Boolean =
        denied && permissions.none(showRationale)
}

/** This app's system "App info" page, where the user turns on the denied permissions. */
internal fun appDetailsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
