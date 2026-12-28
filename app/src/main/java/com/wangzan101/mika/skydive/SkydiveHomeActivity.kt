package com.wangzan101.mika.skydive

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.wangzan101.mika.cap.phone.skydive.SkydiveRecents
import com.wangzan101.mika.cap.phone.skydive.SkydiveStage
import com.wangzan101.mika.skydive.ui.HomeApp
import com.wangzan101.mika.skydive.ui.HomeSearchRequest
import com.wangzan101.mika.skydive.ui.SkydiveHome
import com.wangzan101.mika.skydive.ui.loadLaunchableApps
import com.wangzan101.mika.skydive.ui.nextHomeSearchRequest
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The "desktop" on the virtual screen of the live control page: a search box at the top, a row of recently used apps, and below it every app that can be opened on the phone; tapping one opens it on this screen.
 * Only placed on Claire's virtual screen by the built-in assistant (exported so that am start as the shell user can launch it); it does not appear in recents.
 * When opened with [SkydiveStage.EXTRA_SEARCH] (Skydive pressed Cmd+Space), the cursor goes straight into the search box.
 */
class SkydiveHomeActivity : ComponentActivity() {
    /** Incremented each time search is requested; the UI uses it to clear and refocus the search box. */
    private val searchRequest = mutableStateOf(HomeSearchRequest())
    private val apps = mutableStateOf<List<HomeApp>>(emptyList())
    private val recents = mutableStateOf<List<String>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The desktop page is the bottom of this screen: back must not close it, or the screen would be empty while Skydive still thinks it is on the desktop
        onBackPressedDispatcher.addCallback(this) {}
        if (savedInstanceState == null) noteSearch(intent)
        setContent {
            MikaTheme(dark = false) {
                SkydiveHome(
                    apps = apps.value,
                    recents = recents.value,
                    searchRequest = searchRequest.value,
                    onSearchReady = { token -> SkydiveStage.current?.onSearchReady(token) },
                    onOpen = ::open,
                )
            }
        }
        lifecycleScope.launch {
            loadLaunchableApps(applicationContext) { loaded -> apps.value = loaded }
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            recents.value = withContext(Dispatchers.IO) { SkydiveRecents.list(applicationContext) }
        }
    }

    /** Launching an app takes a moment, so don't hold the main thread: key injection waits for this to finish, and waiting too long is treated as a failed press. */
    private fun open(pkg: String) {
        lifecycleScope.launch {
            val opened = withContext(Dispatchers.IO) { SkydiveStage.current?.openAppNow(pkg) == true }
            if (!opened) packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        noteSearch(intent)
    }

    private fun noteSearch(intent: Intent?) {
        val search = intent?.getBooleanExtra(SkydiveStage.EXTRA_SEARCH, false) == true
        val token = intent?.getIntExtra(SkydiveStage.EXTRA_SEARCH_ID, 0) ?: 0
        searchRequest.value = nextHomeSearchRequest(searchRequest.value, search, token)
    }
}
