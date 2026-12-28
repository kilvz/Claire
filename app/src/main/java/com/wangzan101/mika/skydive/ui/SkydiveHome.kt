package com.wangzan101.mika.skydive.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.ui.theme.MikaIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** An app on the home screen; [english] is its English name (null when same as [label]); [icon] may be null until background decoding finishes. */
class HomeApp(val packageName: String, val label: String, val icon: Bitmap? = null, val english: String? = null) {
    /**
     * Whether the query matches: any of the Chinese name, English name or package name containing it counts; a query mixing the English or Chinese name (e.g. in Skydive typing WeChat then the first character of its Chinese name) also counts.
     */
    fun matches(query: String): Boolean = homeAppMatches(label, english, packageName, query)

    /** The query is exactly its full name: ranks before partial matches (searching the Chinese word for WeChat ranks WeChat before WeChat Read). */
    fun named(query: String): Boolean = listOfNotNull(label, english).any { it.trim().equals(query.trim(), ignoreCase = true) }
}

/** The rules of [HomeApp.matches], extracted so they are easy to test. */
internal fun homeAppMatches(label: String, english: String?, packageName: String, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    val names = listOfNotNull(label, english).map { it.trim() }.filter { it.isNotEmpty() }
    return names.any { it.contains(q, ignoreCase = true) || (it.length >= 2 && q.contains(it, ignoreCase = true)) } ||
        packageName.contains(q, ignoreCase = true) ||
        q.split(' ', '\u3000').filter { it.length >= 2 }.any { w -> names.any { it.contains(w, ignoreCase = true) } }
}

/** Reads this app's name resource in English locale (models often look up apps by English name); null if same as [label] or unreadable. */
internal fun englishLabel(pm: android.content.pm.PackageManager, ri: android.content.pm.ResolveInfo, en: android.content.res.Configuration, label: String): String? =
    runCatching {
        val res = ri.activityInfo.labelRes.takeIf { it != 0 } ?: ri.activityInfo.applicationInfo.labelRes
        if (res == 0) null else pm.getResourcesForApplication(ri.activityInfo.applicationInfo).let { r ->
            android.content.res.Resources(r.assets, r.displayMetrics, en).getString(res)
        }
    }.getOrNull()?.takeIf { it.isNotBlank() && it != label }

/** One home-to-search request: [seq] increments to drive the UI to clear and refocus, [token] is passed back with the ready callback to match on the stage side. */
data class HomeSearchRequest(val seq: Int = 0, val token: Int = 0)

/** Advances the search request state after a new intent: only increments the sequence and records the new token when search is requested. */
internal fun nextHomeSearchRequest(current: HomeSearchRequest, search: Boolean, token: Int): HomeSearchRequest =
    if (search) HomeSearchRequest(seq = current.seq + 1, token = token) else current

private const val HOME_TAG = "SkydiveHome"

private fun queryLaunchableEntries(
    context: Context,
    pm: PackageManager,
    checkActive: () -> Unit = {},
): List<Pair<ResolveInfo, HomeApp>> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val en = android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) }
    val resolved = try {
        pm.queryIntentActivities(intent, 0)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MikaLog.w(HOME_TAG, "queryIntentActivities failed", e)
        return emptyList()
    }
    return resolved
        .filter { it.activityInfo.packageName != context.packageName }
        .distinctBy { it.activityInfo.packageName }
        .map { ri ->
            checkActive()
            val pkg = ri.activityInfo.packageName
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            ri to HomeApp(pkg, label, icon = null, english = englishLabel(pm, ri, en, label))
        }
        .sortedBy { it.second.label }
}

private fun loadAppIcon(pm: PackageManager, ri: ResolveInfo): Bitmap? = try {
    ri.loadIcon(pm).toBitmap(144, 144)
} catch (e: CancellationException) {
    throw e
} catch (_: Throwable) {
    null
}

/**
 * Loads the apps launchable from the home screen on this phone in two steps on a background thread (excluding Claire itself):
 * 1. First load names and English names (without decoding icons), so search filtering and Enter-to-open-first-result are ready ASAP;
 * 2. Then decode all icon bitmaps and fill them in, avoiding blocking the main thread on cold start or slowing search box focus.
 */
internal suspend fun loadLaunchableApps(context: Context, onUpdate: (List<HomeApp>) -> Unit) {
    val pm = context.packageManager
    val entries = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        queryLaunchableEntries(context, pm) { ctx.ensureActive() }
    }
    onUpdate(entries.map { it.second })
    if (entries.isEmpty()) return
    val withIcons = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        entries.map { (ri, app) ->
            ctx.ensureActive()
            HomeApp(app.packageName, app.label, icon = loadAppIcon(pm, ri), english = app.english)
        }
    }
    onUpdate(withIcons)
}

/** Apps launchable from the home screen on this phone (excluding Claire itself), sorted by name. Expensive; call on a background thread. */
fun launchableApps(context: Context): List<HomeApp> {
    val pm = context.packageManager
    return queryLaunchableEntries(context, pm).map { (ri, app) ->
        HomeApp(app.packageName, app.label, icon = loadAppIcon(pm, ri), english = app.english)
    }
}

private val Ink = Color(0xFF1C1C1E)
private val Grey = Color(0xFF8E8E93)

/**
 * The home screen on the virtual screen, for Skydive: a search box at the top (tap to type directly, results filter live), a "recently used" row,
 * and all apps in three columns below. Skydive's view is small, so icons and names are enlarged and each cell is fully tappable, so a slightly off tap still lands.
 * Common ones are visible without scrolling, others are a search away. When [searchRequest] changes, clear and put the cursor in the search box.
 */
@Composable
fun SkydiveHome(
    apps: List<HomeApp>,
    recents: List<String>,
    searchRequest: HomeSearchRequest,
    onSearchReady: (Int) -> Unit = {},
    onOpen: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var fieldFocused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val gridState = rememberLazyGridState()
    val window = LocalWindowInfo.current
    LaunchedEffect(searchRequest) {
        if (searchRequest.seq > 0) {
            query = ""
            if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
                gridState.scrollToItem(0)
                withFrameNanos {}
            }
            // The window must gain focus first, only then do key events arrive here
            snapshotFlow { window.isWindowFocused }.first { it }
            runCatching { focus.requestFocus() }
            withFrameNanos {}
            repeat(2) {
                if (!fieldFocused) {
                    runCatching { focus.requestFocus() }
                    withFrameNanos {}
                }
            }
            if (fieldFocused) onSearchReady(searchRequest.token)
        }
    }
    val q = query.trim()
    val shown = if (q.isEmpty()) apps else apps.filter { it.matches(q) }.sortedByDescending { it.named(q) }
    val recent = if (q.isEmpty()) recents.mapNotNull { p -> apps.firstOrNull { it.packageName == p } } else emptyList()
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = Modifier.fillMaxSize().background(Color(0xFFEDEEF1)),
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 40.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(3) }) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(54.dp).clip(RoundedCornerShape(27.dp)).background(Color.White)
                    .clickable { runCatching { focus.requestFocus() } }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MikaIcons.Search, null, Modifier.size(20.dp), tint = Grey)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("Search apps", fontSize = 18.sp, color = Grey, maxLines = 1)
                    BasicTextField(
                        query,
                        { query = it },
                        Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { fieldFocused = it.isFocused },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 18.sp, color = Ink),
                        cursorBrush = SolidColor(Ink),
                        // Enter opens the first one in the list
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (q.isNotEmpty()) shown.firstOrNull()?.let { onOpen(it.packageName) } }),
                    )
                }
            }
        }
        if (recent.isNotEmpty()) {
            item(span = { GridItemSpan(3) }) { Label("Recent") }
            items(recent, key = { "r:" + it.packageName }) { AppCell(it, onOpen) }
            item(span = { GridItemSpan(3) }) { Label("All apps") }
        }
        items(shown, key = { it.packageName }) { AppCell(it, onOpen) }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, fontSize = 15.sp, color = Grey, modifier = Modifier.padding(start = 8.dp, top = 6.dp))
}

@Composable
private fun AppCell(app: HomeApp, onOpen: (String) -> Unit) {
    // The whole cell is clickable (not just the icon and text), no dead space between cells
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onOpen(app.packageName) }.padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val icon = app.icon
        if (icon != null) {
            Image(icon.asImageBitmap(), app.label, Modifier.size(64.dp))
        } else {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFDCDDE2)))
        }
        Spacer(Modifier.height(8.dp))
        Text(app.label, fontSize = 15.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
