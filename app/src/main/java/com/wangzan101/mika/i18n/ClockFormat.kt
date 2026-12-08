package com.wangzan101.mika.i18n

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale

/**
 *The unified method for displaying the clock on the interface: take the short time format of the interface language, then change it to the 12/24 hour format set by the system, and put AM/PM in whichever side to follow the language. go。
 *Just focus on the text for people to see; logs, file names, and time for models to see will not go into this.。
 */
object ClockFormat {
    /** Is the system in 24-hour mode at the moment? Implementation of reading system settings when the app is started; the default is 24-hour time in a single test.*/
    @Volatile
    var uses24Hour: () -> Boolean = { true }

    /** The hour format of [locale] is changed to the hour format required by [use24Hour]; [withSeconds] is used with seconds. Literal text within quotation marks (such as 'h' in Canadian French) is left intact.*/
    fun timePattern(locale: Locale, use24Hour: Boolean, withSeconds: Boolean = false): String {
        val base = DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, FormatStyle.SHORT, IsoChronology.INSTANCE, locale)
        val hasDayPeriod = unquoted(base).any { it in DAY_PERIOD }
        val out = StringBuilder()
        var quoted = false
        var i = 0
        while (i < base.length) {
            val ch = base[i]
            if (ch == '\'') {
                quoted = !quoted
                out.append(ch)
                i++
                continue
            }
            if (quoted) {
                out.append(ch)
                i++
                continue
            }
            var j = i
            while (j < base.length && base[j] == ch) j++
            when (ch) {
                in HOURS -> out.append(
                    when {
                        use24Hour -> "HH"
                        (ch == 'h' || ch == 'K') && j - i >= 2 -> "hh"
                        else -> "h"
                    },
                )
                in DAY_PERIOD -> if (!use24Hour) out.append('a')
                'm' -> out.append(base, i, j).append(if (withSeconds) ":ss" else "")
                else -> out.append(base, i, j)
            }
            i = j
        }
        val pattern = out.toString().trim { it.isWhitespace() || Character.isSpaceChar(it) }
        return when {
            use24Hour || hasDayPeriod -> pattern
            dayPeriodLeads(locale) -> "a$pattern"
            else -> "$pattern a"
        }
    }

    fun formatTime(time: LocalTime, use24Hour: Boolean, locale: Locale, withSeconds: Boolean = false): String =
        DateTimeFormatter.ofPattern(timePattern(locale, use24Hour, withSeconds), locale).format(time)

    /** The hour of a certain moment in [zone], written in the interface language and system hour format.*/
    fun clock(atMs: Long, zone: ZoneId = ZoneId.systemDefault(), withSeconds: Boolean = false): String =
        formatTime(Instant.ofEpochMilli(atMs).atZone(zone).toLocalTime(), uses24Hour(), uiLocale(), withSeconds)

    /** "2026-03-05 3:20 PM": Use numbers for the date and press [clock] for the hour.*/
    fun dateTime(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "${DATE.format(Instant.ofEpochMilli(atMs).atZone(zone))} ${clock(atMs, zone)}"

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val HOURS = setOf('h', 'H', 'k', 'K')
    private val DAY_PERIOD = setOf('a', 'b', 'B')

    /** The 12-hour clock in China, Japan, and Korea puts AM/PM first ("9:05 AM"). Only used when this language defaults to 24-hour clock and wants to add AM/PM.*/
    private fun dayPeriodLeads(locale: Locale) = locale.language in setOf("zh", "ja", "ko")

    internal fun unquoted(pattern: String): String =
        pattern.split('\'').filterIndexed { i, _ -> i % 2 == 0 }.joinToString("")
}
