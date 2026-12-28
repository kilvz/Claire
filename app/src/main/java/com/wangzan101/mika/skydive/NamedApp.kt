package com.wangzan101.mika.skydive

/**
 * Which apps on the phone are mentioned in the speech: [apps] is (package name, name); returns names (one per app, in order of appearance).
 * "WeChat Read" is not also counted as "WeChat"; names shorter than two characters are ignored (too easy to hit by mistake).
 * This only says "mentioned"; whether to open one is decided by Skydive from the meaning of the whole sentence ("don't open WeChat" and "make the font bigger" both mention an app name).
 */
internal fun mentionedApps(text: String, apps: List<Pair<String, String>>): List<String> {
    val taken = mutableListOf<IntRange>()
    val found = mutableListOf<Triple<Int, String, String>>()
    for ((pkg, raw) in apps.sortedByDescending { it.second.trim().length }) {
        val label = raw.trim()
        if (label.length < 2) continue
        var at = text.indexOf(label, ignoreCase = true)
        while (at >= 0) {
            val range = at until at + label.length
            if (taken.none { it.first <= range.last && range.first <= it.last }) {
                taken += range
                found += Triple(at, pkg, label)
            }
            at = text.indexOf(label, at + label.length, ignoreCase = true)
        }
    }
    return found.sortedBy { it.first }.distinctBy { it.second }.map { it.third }
}

/** What is handed to Skydive: the user's own words, plus a note on what the mentioned installed apps are called on this phone. */
internal fun withAppHint(text: String, mentioned: List<String>): String =
    if (mentioned.isEmpty()) text
    else "$text\n\n(Installed on this phone, as named here: ${mentioned.joinToString(", ")}. If the request needs one opened and it is not on screen, use Cmd+Space.)"
