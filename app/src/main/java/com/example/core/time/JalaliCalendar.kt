package com.example.core.time

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

data class JalaliDate(
    val year: Int,
    val month: Int,
    val day: Int,
    val dayOfWeek: Int // Calendar.SATURDAY .. Calendar.FRIDAY
) {
    fun toKey(): String = "%04d-%02d-%02d".format(year, month, day)

    fun monthNameFa(): String = PERSIAN_MONTHS.getOrElse(month - 1) { "" }

    fun dayOfWeekNameFa(): String = when (dayOfWeek) {
        Calendar.SATURDAY -> "شنبه"
        Calendar.SUNDAY -> "یکشنبه"
        Calendar.MONDAY -> "دوشنبه"
        Calendar.TUESDAY -> "سه‌شنبه"
        Calendar.WEDNESDAY -> "چهارشنبه"
        Calendar.THURSDAY -> "پنج‌شنبه"
        Calendar.FRIDAY -> "جمعه"
        else -> ""
    }

    fun formatFa(usePersianDigits: Boolean = true, includeDayOfWeek: Boolean = true): String {
        val base = if (includeDayOfWeek) {
            "${dayOfWeekNameFa()} $day ${monthNameFa()} $year"
        } else {
            "$day ${monthNameFa()} $year"
        }
        return if (usePersianDigits) JalaliCalendar.toPersianDigits(base) else base
    }

    fun formatShortFa(usePersianDigits: Boolean = true): String {
        val base = "$day ${monthNameFa()}"
        return if (usePersianDigits) JalaliCalendar.toPersianDigits(base) else base
    }

    companion object {
        val PERSIAN_MONTHS = listOf(
            "فروردین", "اردیبهشت", "خرداد",
            "تیر", "مرداد", "شهریور",
            "مهر", "آبان", "آذر",
            "دی", "بهمن", "اسفند"
        )
    }
}

object JalaliCalendar {
    private val PERSIAN_DIGITS = charArrayOf('۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹')
    private val ARABIC_DIGITS = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')

    fun toPersianDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch in '0'..'9') {
                sb.append(PERSIAN_DIGITS[ch - '0'])
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun toEnglishDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when {
                ch in '۰'..'۹' -> sb.append(('0' + (ch - '۰')))
                ch in '٠'..'٩' -> sb.append(('0' + (ch - '٠')))
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun fromUtcMillis(utcMillis: Long, timeZoneId: String = "Asia/Tehran"): JalaliDate {
        val tz = TimeZone.getTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = utcMillis }
        val gy = cal.get(Calendar.YEAR)
        val gm = cal.get(Calendar.MONTH) + 1
        val gd = cal.get(Calendar.DAY_OF_MONTH)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val (jy, jm, jd) = gregorianToJalali(gy, gm, gd)
        return JalaliDate(jy, jm, jd, dow)
    }

    fun startOfDayUtcMillis(utcMillis: Long, timeZoneId: String = "Asia/Tehran"): Long {
        val tz = TimeZone.getTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = utcMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun endOfDayUtcMillis(utcMillis: Long, timeZoneId: String = "Asia/Tehran"): Long {
        val tz = TimeZone.getTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = utcMillis
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
        return cal.timeInMillis
    }

    fun combineDayOffsetAndTime(
        baseUtcMillis: Long,
        dayOffset: Int,
        hour24: Int,
        minute: Int,
        timeZoneId: String = "Asia/Tehran"
    ): Long {
        val tz = TimeZone.getTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = baseUtcMillis
            add(Calendar.DAY_OF_YEAR, dayOffset)
            set(Calendar.HOUR_OF_DAY, hour24.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun formatTime24h(utcMillis: Long, timeZoneId: String = "Asia/Tehran", usePersianDigits: Boolean = true): String {
        val tz = TimeZone.getTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = utcMillis }
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        val raw = "%02d:%02d".format(h, m)
        return if (usePersianDigits) toPersianDigits(raw) else raw
    }

    fun formatRelativeDateTimeFa(
        utcMillis: Long,
        nowUtcMillis: Long = System.currentTimeMillis(),
        timeZoneId: String = "Asia/Tehran",
        usePersianDigits: Boolean = true
    ): String {
        val targetStart = startOfDayUtcMillis(utcMillis, timeZoneId)
        val todayStart = startOfDayUtcMillis(nowUtcMillis, timeZoneId)
        val diffDays = ((targetStart - todayStart) / 86_400_000L).toInt()
        val timeStr = formatTime24h(utcMillis, timeZoneId, usePersianDigits)
        val dateLabel = when (diffDays) {
            0 -> "امروز"
            1 -> "فردا"
            2 -> "پس‌فردا"
            -1 -> "دیروز"
            else -> fromUtcMillis(utcMillis, timeZoneId).formatShortFa(usePersianDigits)
        }
        return "$dateLabel ساعت $timeStr"
    }

    fun formatMinutesOfDay(minuteOfDay: Int, usePersianDigits: Boolean = true): String {
        val clamped = minuteOfDay.coerceIn(0, 23 * 60 + 59)
        val h = clamped / 60
        val m = clamped % 60
        val raw = "%02d:%02d".format(h, m)
        return if (usePersianDigits) toPersianDigits(raw) else raw
    }

    fun gregorianToJalali(gy: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd + gdm[gm - 1]
        var jy = -1595 + 33 * (days / 12053)
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val (jm, jd) = if (days < 186) {
            (1 + days / 31) to (1 + days % 31)
        } else {
            (7 + (days - 186) / 30) to (1 + (days - 186) % 30)
        }
        return Triple(jy, jm, jd)
    }

    fun jalaliToGregorian(jy: Int, jm: Int, jd: Int): Triple<Int, Int, Int> {
        val jyAdj = jy + 1595
        var days = -355668 + (365 * jyAdj) + ((jyAdj / 33) * 8) + (((jyAdj % 33) + 3) / 4) + jd +
            if (jm < 7) (jm - 1) * 31 else ((jm - 7) * 30) + 186
        var gy = 400 * (days / 146097)
        days %= 146097
        if (days > 36524) {
            gy += 100 * (--days / 36524)
            days %= 36524
            if (days >= 365) days++
        }
        gy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            gy += (days - 1) / 365
            days = (days - 1) % 365
        }
        var gd = days + 1
        val salA = intArrayOf(
            0, 31, if ((gy % 4 == 0 && gy % 100 != 0) || (gy % 400 == 0)) 29 else 28,
            31, 30, 31, 30, 31, 31, 30, 31, 30, 31
        )
        var gm = 0
        while (gm < 13 && gd > salA[gm]) {
            gd -= salA[gm]
            gm++
        }
        return Triple(gy, gm, gd)
    }

    fun jalaliDateToUtcMillis(
        jy: Int,
        jm: Int,
        jd: Int,
        hour24: Int = 9,
        minute: Int = 0,
        timeZoneId: String = "Asia/Tehran"
    ): Long {
        val (gy, gm, gd) = jalaliToGregorian(jy, jm, jd)
        val tz = TimeZone.getTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply {
            set(Calendar.YEAR, gy)
            set(Calendar.MONTH, gm - 1)
            set(Calendar.DAY_OF_MONTH, gd)
            set(Calendar.HOUR_OF_DAY, hour24.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun nextWeekdayOffset(targetCalendarDow: Int, nowUtcMillis: Long, timeZoneId: String = "Asia/Tehran"): Int {
        val tz = TimeZone.getTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = nowUtcMillis }
        val currentDow = cal.get(Calendar.DAY_OF_WEEK)
        var diff = targetCalendarDow - currentDow
        if (diff <= 0) diff += 7
        return abs(diff)
    }
}
