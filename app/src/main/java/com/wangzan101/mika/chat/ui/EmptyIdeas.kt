package com.wangzan101.mika.chat.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.ui.theme.MikaIcons
import kotlin.random.Random

/**
 * An example in an empty conversation: tapping fills [task]'s prompt into the input box, and the capsule shows [task]'s title; [icon] is a small gray line icon.
 * [scene] is used to spread out items of the same kind; a non-null [promoId] marks a promo, which is no longer placed first once tapped.
 */
internal data class Idea(val task: RecommendedTask, val icon: ImageVector, val scene: String? = null, val promoId: String? = null)

/** How many examples an empty conversation shows at most. */
internal const val EMPTY_IDEAS = 3

/** Fallback examples used when the library isn't enough: text + which system action finds an app that handles it, available on any Android phone. Ones with no app found are not used. */
private class Seed(val id: String, val text: Int, val intent: () -> Intent, val icon: ImageVector)

private val seeds = listOf(
    Seed("maps", R.string.chat_idea_maps, { Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=coffee")) }, MikaIcons.Car),
    Seed("camera", R.string.chat_idea_camera, { Intent(MediaStore.ACTION_IMAGE_CAPTURE) }, MikaIcons.Camera),
    Seed("sms", R.string.chat_idea_sms, { Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")) }, MikaIcons.Message),
    Seed("news", R.string.chat_idea_news, { Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")) }, MikaIcons.Search),
    Seed("dark", R.string.chat_idea_dark, { Intent(Settings.ACTION_SETTINGS) }, MikaIcons.Moon),
    Seed("music", R.string.chat_idea_music, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC) }, MikaIcons.Video),
    Seed("email", R.string.chat_idea_email, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL) }, MikaIcons.Message),
    Seed("screenshot", R.string.chat_idea_screenshot, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY) }, MikaIcons.Photo),
    Seed("meeting", R.string.chat_idea_meeting, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR) }, MikaIcons.Calendar),
)

/** Promotions that users click on are recorded here and will no longer be ranked at the top in the future.*/
internal object PromoSeen {
    private const val PREFS = "chat_empty_state"
    private const val KEY = "promos_done"
    fun all(context: Context): Set<String> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet()).orEmpty()
    fun mark(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY, prefs.getStringSet(KEY, emptySet()).orEmpty() + id).apply()
    }
}

/**
 * Pick the examples for an empty conversation: untapped promos first; the remaining slots are picked randomly from the library, trying to keep each scene different;
 * if the library isn't enough (those apps aren't installed on the phone), fill in with system-action examples.
 */
internal fun pickIdeas(promos: List<Idea>, library: List<Idea>, random: Random, filler: () -> List<Idea>): List<Idea> {
    val out = promos.take(EMPTY_IDEAS).toMutableList()
    val pool = library.shuffled(random).toMutableList()
    while (out.size < EMPTY_IDEAS && pool.isNotEmpty()) {
        val used = out.mapNotNullTo(HashSet()) { it.scene }
        val next = pool.firstOrNull { it.scene !in used } ?: pool.first()
        out += next
        pool -= next
    }
    if (out.size < EMPTY_IDEAS) out += filler().shuffled(random).take(EMPTY_IDEAS - out.size)
    return out
}

/** Reads PackageManager; call on a background thread. */
internal fun loadEmptyIdeas(context: Context, random: Random): List<Idea> {
    val pm = context.packageManager
    fun installed(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0); true }.getOrDefault(false)
    fun handler(intent: Intent): String? = runCatching {
        pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.firstOrNull { it != "android" && !isOwn(context, it) }
    }.getOrNull()

    // Promos: following a blogger on the Chinese UI needs Xiaohongshu installed, summarizing group chats needs WeChat; GitHub star and share work on any phone
    val zh = uiLocale().language == "zh"
    val seen = PromoSeen.all(context)
    val promos = ChatCopy.promos.mapIndexedNotNull { i, p ->
        val needs = when (p.kind) {
            ChatCopy.ExampleKind.Follow -> "com.xingin.xhs".takeIf { zh }
            ChatCopy.ExampleKind.GroupChat -> "com.tencent.mm"
            else -> null
        }
        if (p.kind.name in seen || (needs != null && !installed(needs))) return@mapIndexedNotNull null
        Idea(RecommendedTask("promo-$i", p.title, p.prompt), promoIcon(p.kind), promoId = p.kind.name)
    }
    val library = IdeaLibrary.load(context, uiLocale()).mapIndexedNotNull { i, e ->
        if (e.packages.none(::installed)) return@mapIndexedNotNull null
        Idea(RecommendedTask("idea-lib-$i", e.text, e.text), sceneIcon(e.scene), e.scene)
    }
    return pickIdeas(promos, library, random) {
        seeds.mapNotNull { seed ->
            handler(seed.intent()) ?: return@mapNotNull null
            val text = tr(seed.text)
            Idea(RecommendedTask("idea-${seed.id}", text, text), seed.icon)
        }
    }
}

/** Claire itself (plus dev and test builds) doesn't count as an app to hook examples to. */
private fun isOwn(context: Context, pkg: String) = pkg == context.packageName || pkg.startsWith("com.wangzan101.mika")

private fun promoIcon(kind: ChatCopy.ExampleKind): ImageVector = when (kind) {
    ChatCopy.ExampleKind.Web -> MikaIcons.Star
    ChatCopy.ExampleKind.Follow -> MikaIcons.Person
    ChatCopy.ExampleKind.GroupChat -> MikaIcons.Message
    ChatCopy.ExampleKind.Share -> MikaIcons.Share
    ChatCopy.ExampleKind.Alarm -> MikaIcons.Alarm
    ChatCopy.ExampleKind.Schedule -> MikaIcons.Calendar
}

/** Library scene → icon. */
internal fun sceneIcon(scene: String): ImageVector = when (scene) {
    "food" -> MikaIcons.Cup
    "shop" -> MikaIcons.Bag
    "go" -> MikaIcons.Car
    "fun" -> MikaIcons.Video
    "social" -> MikaIcons.Message
    "news" -> MikaIcons.Search
    else -> MikaIcons.Spark
}
