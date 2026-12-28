package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * How long the phone may hold back a single call from another AI (waiting for Claire's reply, waiting for important new progress): decided by the phone, learned per client.
 * Each client has a different limit for a call, and its model doesn't know it either, so don't make the other side guess: use [START_MS] until it's seen giving up;
 * once it's seen giving up after some time (connection closed), hold until 3/4 of that, leaving headroom for network and forwarding. Giving up loses nothing: Claire keeps working,
 * the next look resumes from the cursor. Stored in [file], so a new process doesn't have to learn again; when [file] is null, kept in memory only.
 */
class ClientHolds(private val file: File? = null) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), Long.serializer())
    private val gaveUpAfter: MutableMap<String, Long> by lazy {
        file?.takeIf { it.isFile }?.let { runCatching { json.decodeFromString(serializer, it.readText()).toMutableMap() }.getOrNull() } ?: mutableMapOf()
    }

    /** How long a single call from this client ([key] identifies who) may be held at most. */
    @Synchronized fun holdMs(key: String): Long = gaveUpAfter[key]?.let { minOf(START_MS, it * 3 / 4) } ?: START_MS

    /** This client gave up on a call after waiting [afterMs]: record the latest one, and hold shorter than that from now on. */
    @Synchronized fun gaveUp(key: String, afterMs: Long) {
        if (afterMs <= 0) return
        gaveUpAfter[key] = afterMs
        val f = file ?: return
        try {
            f.parentFile?.mkdirs()
            AtomicFiles.write(f, json.encodeToString(serializer, gaveUpAfter), durable = false)
        } catch (_: IOException) {
        }
    }

    companion object {
        /** How long to hold when no client has been seen giving up yet: shorter than common clients' limits (30s and up), yet long enough for the front desk to finish a sentence. */
        const val START_MS = 20_000L
    }
}
