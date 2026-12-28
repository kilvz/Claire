package com.wangzan101.mika.cap.phone.a11y

import android.content.Context
import com.wangzan101.mika.core.screen.uistate.SplashMemory
import java.util.concurrent.ConcurrentHashMap

/**
 *The "skip" button id of each App that is remembered on this phone (see [SplashMemory]) is stored in a small SharedPreferences of this machine.,
 *The key is the package name and the value is the newline separated id. Claire's screen shares a copy with the user's own screen; what has been read is retained in the memory and does not touch the disk when opening the app.disk。
 */
internal class SplashButtons private constructor(context: Context) : SplashMemory {
    private val prefs = context.getSharedPreferences("splash_buttons", Context.MODE_PRIVATE)
    private val cache = ConcurrentHashMap<String, List<String>>()

    override fun ids(pkg: String): List<String> = cache.getOrPut(pkg) {
        prefs.getString(pkg, null)?.split('\n')?.filter(String::isNotBlank).orEmpty()
    }

    override fun remember(pkg: String, id: String) {
        val now = (listOf(id) + ids(pkg)).distinct().take(MAX_IDS)
        if (now == ids(pkg)) return
        cache[pkg] = now
        prefs.edit().putString(pkg, now.joinToString("\n")).apply()
    }

    companion object {
        /** The maximum number of records for each App: the same App uses several advertising SDKs in rotation, and the button IDs are different; if you remember too many, you need to check several times in each round.*/
        const val MAX_IDS = 3

        @Volatile private var instance: SplashButtons? = null
        fun of(context: Context): SplashButtons =
            instance ?: synchronized(this) { instance ?: SplashButtons(context.applicationContext).also { instance = it } }
    }
}
