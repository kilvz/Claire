package com.wangzan101.mika.miniapp

import android.content.Context
import com.wangzan101.mika.core.miniapp.MiniAppPackage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A small application in the directory: [bytes] and [sha256] are the size and summary of the package. If the download is not correct, it will not be accepted.*/
@Serializable
data class MarketApp(val name: String, val title: String, val description: String, val bytes: Long, val sha256: String)

@Serializable
private data class MarketIndex(val version: Int, val apps: List<MarketApp>)

/**
 * Small application directory (design draft §12.3), according to the skills market: `miniapps/index.json` and `miniapps/index.json` under the main branch of a public GitHub warehouse
 *`miniapps/<name>.mikaapp`. The warehouse name and item name are all checked against the whitelist, and no other addresses can be spelled out; they are not followed by relocation.；
 * The package is first read according to the registered size limit, and then the size and SHA-256 are checked. If they do not match, an [IllegalArgumentException is thrown]。
 *The downloaded package is only given to the import page for people to see, and the directory is never installed directly. They are all blocking calls on the IO thread.。
 */
class MiniAppMarket(private val http: OkHttpClient = client, private val base: HttpUrl = RAW) {
    companion object {
        /** The upper limit of the package is the same as when reading the package.*/
        const val MAX_PACKAGE_BYTES = MiniAppPackage.MAX_BYTES
        private const val MAX_INDEX_BYTES = 128L * 1024
        private const val MAX_APPS = 100
        private val RAW = "https://raw.githubusercontent.com/".toHttpUrl()
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(15, TimeUnit.SECONDS).build()
        private val repoPattern = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}")
        private val namePattern = Regex("[a-z0-9]+(-[a-z0-9]+)*")
        private val hash = Regex("[0-9a-f]{64}")
        private val json = Json { ignoreUnknownKeys = true }

        /** Warehouse names such as `owner/repository`; `.` and `..` are not accepted.*/
        fun validRepo(value: String) = repoPattern.matches(value) && value.substringAfter('/').trim('.').isNotEmpty()

        fun validName(value: String) = value.length <= 64 && namePattern.matches(value)

        private const val PREFS = "miniapp_market"
        private const val KEY_REPO = "repo"

        /** The directory warehouse filled in the settings is empty by default (no official directory).*/
        fun repo(context: Context): String =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_REPO, "").orEmpty()

        fun setRepo(context: Context, repo: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_REPO, repo.trim()).apply()
        }
    }

    /** Read the directory index; if the format, number of entries, names, sizes, and abstracts are incorrect, [IllegalArgumentException] will be thrown.*/
    fun list(repo: String): List<MarketApp> {
        require(validRepo(repo)) { "bad repository" }
        val bytes = fetch(repo, "miniapps/index.json", MAX_INDEX_BYTES)
        val doc = json.decodeFromString<MarketIndex>(bytes.decodeToString(throwOnInvalidSequence = true))
        require(doc.version == 1 && doc.apps.size <= MAX_APPS && doc.apps.distinctBy { it.name }.size == doc.apps.size) { "bad index" }
        require(doc.apps.all { a ->
            validName(a.name) && a.title.isNotBlank() && a.title.length <= 80 && a.description.length <= 300 &&
                a.bytes in 1..MAX_PACKAGE_BYTES && hash.matches(a.sha256)
        }) { "bad index entry" }
        return doc.apps
    }

    /** Download the [app] package: the maximum read size of the registration, the size and summary must match.*/
    fun download(repo: String, app: MarketApp): ByteArray {
        require(validRepo(repo)) { "bad repository" }
        require(validName(app.name) && app.bytes in 1..MAX_PACKAGE_BYTES && hash.matches(app.sha256)) { "bad entry" }
        val bytes = fetch(repo, "miniapps/${app.name}.mikaapp", app.bytes)
        require(bytes.size.toLong() == app.bytes) { "size does not match the directory" }
        require(sha256(bytes) == app.sha256) { "checksum does not match the directory" }
        return bytes
    }

    /** Read [path], throw [IllegalArgumentException] if [limit] bytes are exceeded.*/
    private fun fetch(repo: String, path: String, limit: Long): ByteArray {
        val (owner, name) = repo.split('/')
        val url = base.newBuilder().addPathSegment(owner).addPathSegment(name).addPathSegment("main")
            .addPathSegments(path).build()
        val request = Request.Builder().url(url).build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("Empty response")
            require(!source.request(limit + 1)) { "larger than $limit bytes" }
            source.readByteArray()
        }
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
