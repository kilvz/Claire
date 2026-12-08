package com.wangzan101.mika.cap.phonedata

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.wangzan101.mika.core.device.shell.ShellCommandRunner
import com.wangzan101.mika.shell.IMikaShell
import com.wangzan101.mika.core.device.shell.PermissionCommands
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A set of runtime permissions and permission operations (appops) for data; a built-in helper (shell) grants Mika the permissions on your behalf.*/
internal enum class Access(val permissions: List<String>, val appOps: List<String> = emptyList()) {
    Sms(listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS), listOf("WRITE_SMS")),
    CallLog(listOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG)),
    Contacts(listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)),
    Calendar(listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)),
    Media(
        if (Build.VERSION.SDK_INT >= 33) listOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO")
        else listOf(Manifest.permission.READ_EXTERNAL_STORAGE),
        listOf("MANAGE_EXTERNAL_STORAGE"),
    ),
    Location(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)),
    Usage(emptyList(), listOf("GET_USAGE_STATS")),
    Phone(listOf(Manifest.permission.READ_PHONE_STATE)),
    Settings(listOf(PermissionCommands.WRITE_SECURE_SETTINGS), listOf("WRITE_SETTINGS")),
    Health(HealthData.permissions),
    None(emptyList());
}

/**
 *Run commands through the built-in assistant (shell) and grant permissions to Mika. If the assistant is not present and the command fails, nothing will be changed. The caller will proceed as usual.:
 *Reading and writing without permission will throw SecurityException, and the tool will report permission_missing truthfully. It turns out that it can still be accessed through the interface. Use。
 */
internal class ShellBroker(
    private val context: Context,
    private val runnerOf: () -> ShellCommandRunner?,
    /** Binder with built-in assistant (when connected); used for recording system sounds and reading the clipboard.*/
    val helper: () -> IMikaShell?,
) {
    private val pkg = context.packageName
    val user = Process.myUid() / 100_000
    private val runner get() = runCatching { runnerOf() }.getOrNull()

    /** Run a shell command; return (exit code, output). null if no helper is available.*/
    suspend fun run(command: String): Pair<Int?, String>? {
        currentCoroutineContext().ensureActive()
        val r = runner ?: return null
        val out = try {
            r.exec(PermissionCommands.checked(command))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return PermissionCommands.exitCode(out) to out.lines().filterNot { it.trim().startsWith(PermissionCommands.EXIT_MARK) }.joinToString("\n").trim()
    }

    suspend fun ok(command: String): Boolean = run(command)?.first == 0

    fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Whatever is missing, make up for it; if you have everything, don’t touch the assistant. Returns whether everything is available at this time (the permission operation is not checked, and is only set once).*/
    suspend fun ensure(access: Access): Boolean {
        val missing = access.permissions.filterNot(::has)
        val opsDone = access.appOps.isEmpty() || access in opsApplied
        if (missing.isEmpty() && opsDone) return true
        for (p in missing) run("pm grant --user $user $pkg $p")
        if (!opsDone) {
            access.appOps.forEach { run("appops set --user $user $pkg $it allow") }
            opsApplied += access
        }
        return access.permissions.all(::has)
    }

    /** Setting page "One-click authorization for all": Try each group once and return the permissions that have not been granted.*/
    suspend fun ensureAll(): List<String> {
        opsApplied.clear()
        Access.entries.forEach { ensure(it) }
        return Access.entries.flatMap { it.permissions }.filterNot(::has)
    }

    private companion object {
        val opsApplied = java.util.Collections.synchronizedSet(mutableSetOf<Access>())
    }
}

internal fun JsonObject.s(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.i(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.limit(default: Int = 50) = (i("limit") ?: default).coerceIn(1, 500)

/** ISO date, datetime (local time zone), or millisecond timestamp; null not recognized.*/
internal fun parseTime(raw: String?): Long? {
    val v = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    v.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
    val zone = ZoneId.systemDefault()
    return runCatching { OffsetDateTime.parse(v).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(v.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(v.replace(' ', 'T') + ":00").atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDate.parse(v).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
}

/** The end point of the time range: only the last millisecond of the day is taken for the date (click "not later than" for comparison at the call point), and the rest is the same as [parseTime].*/
internal fun parseTimeEnd(raw: String?): Long? {
    val day = raw?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return parseTime(raw)
    return day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
}

private val LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
internal fun iso(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(LOCAL)

/** Calendar time: All-day events are given in UTC date (the storage convention is UTC zero), and the rest are in local time.*/
internal fun calendarTime(ms: Long, allDay: Boolean): String =
    if (allDay) java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
    else iso(ms)

internal fun okResult(b: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject { put("ok", true); b() }
internal fun failResult(code: String, message: String) = buildJsonObject { put("ok", false); put("error", code); put("message", message) }

/**
 * Read back after writing: before and after are given as they are; changed to see if they are different before and after; verified to see if the read back is equal to [expected] (the same as changed if not given))。
 *If the verification fails, mark state_change_unconfirmed. The model must be read once before being concluded.。
 */
internal fun readback(before: JsonElement?, after: JsonElement?, expected: JsonElement? = null, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
    put("ok", true)
    before?.let { put("before", it) }
    after?.let { put("after", it) }
    expected?.let { put("expected", it) }
    val changed = before != after
    val verified = if (expected != null) after == expected else changed
    put("changed", changed)
    put("verified", verified)
    if (!verified) put("state_change_unconfirmed", true)
    extra()
}

internal fun prim(v: String?): JsonElement = JsonPrimitive(v)
