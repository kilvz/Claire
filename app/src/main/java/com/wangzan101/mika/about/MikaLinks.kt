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

    /** 问题模板 .github/ISSUE_TEMPLATE/bug_report.yml;仓库关了空白问题,反馈必须指向模板。 */
    const val BUG_TEMPLATE = "bug_report.yml"

    /** 预先填进问题模板的字段(键是模板里的字段 id):Mika 版本、机型、安卓版本。 */
    fun issueFields(d: Device): Map<String, String> {
        val model = if (d.model.startsWith(d.manufacturer, ignoreCase = true)) d.model else "${d.manufacturer} ${d.model}"
        return linkedMapOf(
            "mika-version" to "${d.versionName} (${d.build})",
            "model" to model.trim(),
            "system" to "${d.androidRelease} (SDK ${d.sdk})",
        )
    }

    /** 新建问题的地址:打开问题模板并预填字段;参数按 URL 编码(空格写成 %20)。 */
    fun issueUrl(d: Device): String =
        "$NEW_ISSUE?template=$BUG_TEMPLATE&" + issueFields(d).entries.joinToString("&") { (k, v) -> "$k=${encode(v)}" }

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
