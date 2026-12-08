package com.wangzan101.mika.about

import java.net.URLEncoder

/** Every external address Claire uses lives here: repository, issues, and the two sources used to check for updates. Changing an address happens only in this one place. */
object MikaLinks {
    const val REPO = "https://github.com/kilvz/Claire"
    const val REPO_LABEL = "github.com/kilvz/Claire"
    const val README = "$REPO#readme"
    const val RELEASES = "$REPO/releases"
    const val NEW_ISSUE = "$REPO/issues/new"
    const val X = "https://x.com/KilZT"
    const val X_HANDLE = "@KilZT"
    /** Update checks ask only the GitHub releases endpoint (no sign-in, rate-limited per hour). */
    const val LATEST_RELEASE_API = "https://api.github.com/repos/kilvz/Claire/releases/latest"

    /** Device and version information pre-filled into the issue template when giving feedback. */
    data class Device(
        val manufacturer: String,
        val model: String,
        val androidRelease: String,
        val sdk: Int,
        val versionName: String,
        val build: String,
    )

    /** Issue template .github/ISSUE_TEMPLATE/bug_report.yml; the warehouse closes blank issues, and feedback must be directed to the template.*/
    const val BUG_TEMPLATE = "bug_report.yml"

    /** Pre-fill the fields of the question template (the key is the field id in the template): Mika version, model, and Android version.*/
    fun issueFields(d: Device): Map<String, String> {
        val model = if (d.model.startsWith(d.manufacturer, ignoreCase = true)) d.model else "${d.manufacturer} ${d.model}"
        return linkedMapOf(
            "mika-version" to "${d.versionName} (${d.build})",
            "model" to model.trim(),
            "system" to "${d.androidRelease} (SDK ${d.sdk})",
        )
    }

    /** Create the address of a new question: Open the question template and prefill the fields; parameters are URL-encoded (spaces are written as %20).*/
    fun issueUrl(d: Device): String =
        "$NEW_ISSUE?template=$BUG_TEMPLATE&" + issueFields(d).entries.joinToString("&") { (k, v) -> "$k=${encode(v)}" }

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
