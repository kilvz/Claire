package com.wangzan101.mika.device

import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock

/**
 * "Home screen" is recognized by the system's HOME intent, not hardcoded package names. There are two questions, with different answers, each used for its own purpose:
 * - [default]: the home screen the user currently uses. Used to judge "is this on screen the home screen": Settings and other apps also register HOME (boot fallback page), counting them all in would treat them as home screens.
 * - [handlers]: all packages that handle HOME. Used to judge "where did the user launch the app from" and "did we return to the home screen": on a phone with several home screens installed any of them counts, one extra Settings doesn't hurt.
 */
internal object HomeApps {
    private const val REFRESH_MS = 60_000L
    private val all = Refreshing<Set<String>>(REFRESH_MS, SystemClock::elapsedRealtime)

    private fun home() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    /** Package of the current default home screen; when the user hasn't picked a default yet (the system shows a chooser), it's the chooser's package. Queried fresh each time. */
    fun default(pm: PackageManager): String? =
        pm.resolveActivity(home(), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName

    /** All packages that handle HOME; empty set if none found. Re-queried every [REFRESH_MS], so newly installed or removed home screens are picked up. */
    fun handlers(pm: PackageManager): Set<String> = all.get {
        runCatching { pm.queryIntentActivities(home(), 0).mapNotNull { it.activityInfo?.packageName }.toSet() }.getOrDefault(emptySet())
    }
}

/** Remember a value that is expensive to query, re-query when used again after [ttlMs]. */
internal class Refreshing<T : Any>(private val ttlMs: Long, private val now: () -> Long) {
    private var value: T? = null
    private var at = 0L

    @Synchronized fun get(load: () -> T): T {
        val t = now()
        value?.takeIf { t - at < ttlMs }?.let { return it }
        return load().also { value = it; at = t }
    }
}
