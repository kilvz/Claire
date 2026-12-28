package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 *Column value conversion: action parameter (JSON) → value stored in the library, value in the library → JSON for the interface and model (design draft §6.3)。
 *Storage method: money integer minutes, time milliseconds, date yyyy-MM-dd, bool 0/1, json compact text, relative path under file data/files/。
 *JSON null will always store NULL; required fields are checked by actions and are not ignored here.。
 */
object Values {
    /**
     *Convert [v] to the value to be stored in the [col] column. When failed, the message is an English sentence, starting with the column name [name], such as `amount: expected a number`。
     *The ISO local time of time is interpreted according to [zone], "now" is [nowMs]; "today" of date is the day of [nowMs] in [zone]。
     */
    fun toDb(name: String, col: ColumnDecl, v: JsonElement, nowMs: Long, zone: ZoneId): Result<Any?> {
        if (v is JsonNull) return Result.success(null)
        if (col.type == ColType.json) return Result.success(Json.encodeToString(JsonElement.serializer(), v))
        val p = v as? JsonPrimitive
        val text = p?.content?.trim()
        val value: Any? = when (col.type) {
            ColType.text -> p?.content
            ColType.number -> text?.let(::decimal)?.toDouble()?.takeIf { it.isFinite() }
            //Convert to minutes according to the original decimal text to avoid binary errors such as 1.005; use scaleByPowerOfTen to only change the decimal places.
            //movePointRight will fill negative decimal places into integers (1e100000000 is hundreds of millions of digits)
            ColType.money -> text?.let(::decimal)?.let { roundToLong(it.scaleByPowerOfTen(2)) }
            ColType.bool -> when (text) {
                "true", "1" -> 1L
                "false", "0" -> 0L
                else -> null
            }
            ColType.time -> text?.let { time(it, nowMs, zone) }
            ColType.date -> text?.let { date(it, nowMs, zone) }
            ColType.enum -> text?.takeIf { p.isString && it in col.values }
            ColType.ref -> text?.let(::decimal)?.let { runCatching { it.longValueExact() }.getOrNull() }
            ColType.file -> text?.takeIf { p.isString && isRelativePath(it) }
            ColType.json -> error("handled above")
        }
        return if (value != null) Result.success(value) else Result.failure(IllegalArgumentException("$name: ${expected(col)}"))
    }

    /**The values in the library are converted back to JSON; money outputs elements, bool outputs true/false, and json is parsed back to the original structure. If the type does not match (old data), the original value is given.*/
    fun fromDb(col: ColumnDecl, v: Any?): JsonElement = when {
        v == null -> JsonNull
        col.type == ColType.money && v is Number -> JsonPrimitive(v.toLong() / 100.0)
        col.type == ColType.bool && v is Number -> JsonPrimitive(v.toLong() != 0L)
        (col.type == ColType.time || col.type == ColType.ref) && v is Number -> JsonPrimitive(v.toLong())
        col.type == ColType.number && v is Number -> JsonPrimitive(v.toDouble())
        col.type == ColType.json && v is String ->
            runCatching { Json.parseToJsonElement(v) }.getOrElse { JsonPrimitive(v) }
        v is Number -> JsonPrimitive(v)
        v is ByteArray -> JsonPrimitive("<${v.size} bytes>")
        else -> JsonPrimitive(v.toString())
    }

    /**
     *The values already stored in other people's libraries (imported data.db) are stored in the same set [toDb] as when written. Go through it again: first restore it to the way the action parameters will look like according to the saving method.，
     *Then convert it into the value to be saved. The storage type is wrong, the enumeration is not in the options, the bool is not 0/1, the date or JSON is written bad, and the file path is out of bounds. It all fails.；
     *The date must already be written in the standard way ("today" in the library is not a date). Messages start with column name [name] like [toDb]。
     */
    fun fromStored(name: String, col: ColumnDecl, v: Any?): Result<Any?> {
        if (v == null) return Result.success(null)
        val input: JsonElement? = when (col.type) {
            ColType.text, ColType.date, ColType.enum, ColType.file -> (v as? String)?.let(::JsonPrimitive)
            ColType.json -> (v as? String)?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            //What is saved is points, which are restored to the original decimal text of yuan, so as not to lose precision through Double
            ColType.money -> (v as? Long)?.let { JsonPrimitive(BigDecimal.valueOf(it, 2).toPlainString()) }
            ColType.number -> (v as? Number)?.let(::JsonPrimitive)
            ColType.bool, ColType.time, ColType.ref -> (v as? Long)?.let(::JsonPrimitive)
        }
        val fail = { Result.failure<Any?>(IllegalArgumentException("$name: ${expected(col)}")) }
        if (input == null) return fail()
        //The time and date are already stored, and "now" and time zone are not needed; they are fixed to 0 and UTC, and the result does not change with the device.
        val out = toDb(name, col, input, 0L, ZoneOffset.UTC)
        return if (col.type == ColType.date && out.getOrNull() != v) fail() else out
    }

    /**
     *The default value of the column declaration is replaced by the value stored in the library; if not written, the default value is null. The default value itself is illegal (such as enum changed values）
     *If an IllegalArgumentException is thrown, the migration will be rolled back as a whole. "today" is calculated by [zone]。
     */
    fun defaultOf(col: ColumnDecl, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Any? =
        col.default?.let { toDb("default", col, it, nowMs, zone).getOrThrow() }

    /**
     * Whether [col]'s default value changes with the moment of writing (time's "now", "today", date's "today"). No separate keyword list:
     * convert once at each of two different moments, sharing the same source as the forms [time] and [date] accept, so any extra form recognized there is picked up here automatically.
     * Throws like [defaultOf] when the default value is invalid.
     */
    fun defaultDependsOnNow(col: ColumnDecl, zone: ZoneId): Boolean =
        col.default != null && defaultOf(col, 0L, zone) != defaultOf(col, TWO_DAYS_MS, zone)

    /** The second moment [defaultDependsOnNow] compares against: two days apart, so "today" lands on another day in any time zone. */
    private const val TWO_DAYS_MS = 2 * 86_400_000L

    private fun expected(col: ColumnDecl): String = when (col.type) {
        ColType.text -> "expected a string"
        ColType.number, ColType.money -> "expected a number"
        ColType.bool -> "expected true, false, 0 or 1"
        ColType.time -> "expected milliseconds, \"now\", a local time like 2026-11-30T12:00, a date like 2026-11-30 or \"today\""
        ColType.date -> "expected a date like 2026-11-30 or \"today\""
        ColType.enum -> "expected one of ${col.values.joinToString(", ")}"
        ColType.ref -> "expected an integer row id"
        ColType.file -> "expected a relative path under data/files/"
        ColType.json -> "expected JSON"
    }

    /**Numbers or numeric strings; BigDecimals such as NaN and Infinity are not recognized and will be rejected.*/
    private fun decimal(s: String): BigDecimal? = s.toBigDecimalOrNull()

    /**
     *Rounded to Long, or null if it cannot fit. First block by order of magnitude: short strings like 1e100000000 can be directly setScale
     *It will create an integer with hundreds of millions of digits (it will be stuck for tens of seconds before the memory overflows), and 1e-100000000 will need to be divided by 10 raised to the power of 100 million.。
     */
    private fun roundToLong(d: BigDecimal): Long? {
        val intDigits = d.precision() - d.scale()
        return when {
            intDigits > 19 -> null
            //If the absolute value is less than 0.1, it must be rounded to 0
            intDigits < 0 -> 0L
            else -> runCatching { d.setScale(0, RoundingMode.HALF_UP).longValueExact() }.getOrNull()
        }
    }

    /**
     *Only values ​​for date (2026-12-01, "today"): when given a time column it says that whole day. The caller accordingly sets the upper bound to the end of that day ([ActionEngine] filtering)；
     *It is null if it is not a string or has a time.。
     */
    fun dayOnly(v: JsonElement, nowMs: Long, zone: ZoneId): LocalDate? {
        val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return null
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return runCatching { LocalDate.parse(s) }.getOrNull()
    }

    /**
     *Time: milliseconds, "now", ISO local time (press [zone]) or time with time zone; spaces are also accepted between the date and time. When only the date (or "today") is given, it is 0 o'clock that day。
     *Time parameters and date parameters are all passed here, and several common writing methods for models and interfaces are collected in one place.。
     */
    private fun time(s: String, nowMs: Long, zone: ZoneId): Long? {
        if (s == "now") return nowMs
        //The date column accepts "today", and the time column also accepts: it is the same as giving only the date, it is 0 o'clock today
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        decimal(s)?.let { return roundToLong(it) }
        instant(s, zone)?.let { return it }
        return runCatching { LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
    }

    /**Time written in ISO (locally press [zone], or with time zone); "2026-11-30 12:00" with a space in the middle, and single-digit hours such as "9:00" are also recognized. Not moment is null.*/
    private fun instant(s: String, zone: ZoneId): Long? {
        val iso = DATE_TIME.matchEntire(s)?.let { "${it.groupValues[1]}T${it.groupValues[2].padStart(2, '0')}${it.groupValues[3]}" } ?: s
        return try {
            LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            //The writing method with time zone (2026-11-30T04:00:00Z, +08:00) is also included
            runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()
        }
    }

    /**Date: yyyy-MM-dd, "today", or a time (whichever day it is in [zone]).*/
    private fun date(s: String, nowMs: Long, zone: ZoneId): String? {
        if (s == "today") return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toString()
        runCatching { LocalDate.parse(s).toString() }.getOrNull()?.let { return it }
        return instant(s, zone)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }
    }

    /**Date, separator (T or space), hour, and the rest; the one-digit hour is supplemented with two digits, and LocalDateTime only recognizes two digits.*/
    private val DATE_TIME = Regex("""(\d{4}-\d{2}-\d{2})(?:T| +)(\d{1,2})(:\d{2}.*)""")

    /**Only relative paths under data/files/ are collected: they cannot start with / and cannot have .. segments or empty segments.*/
    private fun isRelativePath(s: String): Boolean =
        s.isNotEmpty() && !s.startsWith("/") && '\\' !in s && s.split('/').none { it.isEmpty() || it == "." || it == ".." }
}
