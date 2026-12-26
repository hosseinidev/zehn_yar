package com.example.core.time

import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import kotlin.math.abs

data class JalaliDate(
    val year: Int,
    val month: Int,
    val day: Int,
    val dayOfWeek: Int // Calendar.SATURDAY .. Calendar.FRIDAY
) {
    fun toKey(): String = "%04d-%02d-%02d".format(year, month, day)

    fun toEpochDay(): Long {
        val (gy, gm, gd) = JalaliCalendar.jalaliToGregorian(year, month, day)
        val y = gy - (if (gm <= 2) 1 else 0)
        val era = if (y >= 0) y / 400 else (y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (gm + (if (gm > 2) -3 else 9)) + 2) / 5 + gd - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097L + doe - 719468L
    }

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

    fun deviceZoneId(): String = TimeZone.getDefault().id

    fun resolveTimeZone(timeZoneId: String?): TimeZone =
        if (timeZoneId.isNullOrBlank()) TimeZone.getDefault() else TimeZone.getTimeZone(timeZoneId)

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
            when (ch) {
                in '۰'..'۹' -> sb.append(('0' + (ch - '۰')))
                in '٠'..'٩' -> sb.append(('0' + (ch - '٠')))
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun fromUtcMillis(utcMillis: Long, timeZoneId: String = deviceZoneId()): JalaliDate {
        val tz = resolveTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = utcMillis }
        val gy = cal.get(Calendar.YEAR)
        val gm = cal.get(Calendar.MONTH) + 1
        val gd = cal.get(Calendar.DAY_OF_MONTH)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val (jy, jm, jd) = gregorianToJalali(gy, gm, gd)
        return JalaliDate(jy, jm, jd, dow)
    }

    fun getLocalTimeParts(utcMillis: Long, timeZoneId: String = deviceZoneId()): Pair<Int, Int> {
        val tz = resolveTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = utcMillis }
        return cal.get(Calendar.HOUR_OF_DAY) to cal.get(Calendar.MINUTE)
    }

    fun getJalaliMonthDays(jy: Int, jm: Int): Int {
        if (jm <= 6) return 31
        if (jm <= 11) return 30
        val nextYearDayOne = jalaliToGregorian(jy + 1, 1, 1)
        val esfand30 = jalaliToGregorian(jy, 12, 30)
        return if (esfand30 == nextYearDayOne) 29 else 30
    }

    /**
     * 0 = Saturday, 1 = Sunday, ..., 6 = Friday (for standard Iranian Jalali calendar grid).
     */
    fun jalaliDayOfWeekIndex(calendarDow: Int): Int = when (calendarDow) {
        Calendar.SATURDAY -> 0
        Calendar.SUNDAY -> 1
        Calendar.MONDAY -> 2
        Calendar.TUESDAY -> 3
        Calendar.WEDNESDAY -> 4
        Calendar.THURSDAY -> 5
        Calendar.FRIDAY -> 6
        else -> 0
    }

    fun getJalaliMonthFirstDayIndex(
        jy: Int,
        jm: Int,
        timeZoneId: String = deviceZoneId()
    ): Int {
        val utc = jalaliDateToUtcMillis(jy, jm, 1, 12, 0, timeZoneId)
        val cal = Calendar.getInstance(resolveTimeZone(timeZoneId)).apply { timeInMillis = utc }
        return jalaliDayOfWeekIndex(cal.get(Calendar.DAY_OF_WEEK))
    }

    fun startOfDayUtcMillis(utcMillis: Long, timeZoneId: String = deviceZoneId()): Long {
        val tz = resolveTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = utcMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun endOfDayUtcMillis(utcMillis: Long, timeZoneId: String = deviceZoneId()): Long {
        val tz = resolveTimeZone(timeZoneId)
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
        timeZoneId: String = deviceZoneId()
    ): Long {
        val tz = resolveTimeZone(timeZoneId)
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

    /**
     * DST-safe and Jalali-month-aware recurrence advancement preserving local wall-clock time.
     */
    fun addRecurrenceUtc(
        baseUtcMillis: Long,
        ruleName: String,
        interval: Int = 1,
        timeZoneId: String = deviceZoneId()
    ): Long {
        val safeInterval = interval.coerceAtLeast(1)
        val tz = resolveTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = baseUtcMillis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)

        return when (ruleName) {
            "DAILY", "CUSTOM_DAYS" -> {
                cal.add(Calendar.DAY_OF_YEAR, safeInterval)
                cal.set(Calendar.HOUR_OF_DAY, hour)
                cal.set(Calendar.MINUTE, minute)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            "WEEKLY", "CUSTOM_WEEKS" -> {
                cal.add(Calendar.WEEK_OF_YEAR, safeInterval)
                cal.set(Calendar.HOUR_OF_DAY, hour)
                cal.set(Calendar.MINUTE, minute)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            "MONTHLY" -> {
                val jDate = fromUtcMillis(baseUtcMillis, timeZoneId)
                val totalMonths = (jDate.year * 12) + (jDate.month - 1) + safeInterval
                val nextYear = totalMonths / 12
                val nextMonth = (totalMonths % 12) + 1
                val maxDay = getJalaliMonthDays(nextYear, nextMonth)
                val nextDay = jDate.day.coerceAtMost(maxDay)
                jalaliDateToUtcMillis(nextYear, nextMonth, nextDay, hour, minute, timeZoneId)
            }
            "CUSTOM_HOURS" -> {
                cal.add(Calendar.HOUR_OF_DAY, safeInterval)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            else -> baseUtcMillis
        }
    }

    /**
     * Advances a recurring schedule directly past [afterUtcMillis] in O(1) time without bounded
     * iteration limits, preserving local wall-clock time and Jalali day-of-month semantics.
     */
    fun advanceRecurrenceToFutureUtc(
        baseUtcMillis: Long,
        ruleName: String,
        interval: Int = 1,
        afterUtcMillis: Long,
        timeZoneId: String = deviceZoneId()
    ): Long {
        if (ruleName == "NONE" || interval <= 0) return baseUtcMillis
        if (baseUtcMillis > afterUtcMillis) return baseUtcMillis

        val safeInterval = interval.coerceAtLeast(1)
        val tz = resolveTimeZone(timeZoneId)

        return when (ruleName) {
            "DAILY", "CUSTOM_DAYS" -> {
                val baseCal = Calendar.getInstance(tz).apply { timeInMillis = baseUtcMillis }
                val hour = baseCal.get(Calendar.HOUR_OF_DAY)
                val minute = baseCal.get(Calendar.MINUTE)
                val stepMs = safeInterval.toLong() * 86_400_000L
                val approxSteps = ((afterUtcMillis - baseUtcMillis) / stepMs).coerceAtLeast(0L)
                val safeJumpSteps = (approxSteps - 1L).coerceAtLeast(0L)
                var remainingDays = safeJumpSteps * safeInterval.toLong()
                while (remainingDays > 0L) {
                    val chunk = minOf(remainingDays, 100_000L).toInt()
                    baseCal.add(Calendar.DAY_OF_YEAR, chunk)
                    remainingDays -= chunk
                }
                baseCal.set(Calendar.HOUR_OF_DAY, hour)
                baseCal.set(Calendar.MINUTE, minute)
                baseCal.set(Calendar.SECOND, 0)
                baseCal.set(Calendar.MILLISECOND, 0)

                var candidate = baseCal.timeInMillis
                var fineGuard = 0
                while (candidate <= afterUtcMillis && fineGuard < 8) {
                    candidate = addRecurrenceUtc(candidate, ruleName, safeInterval, timeZoneId)
                    fineGuard++
                }
                candidate
            }

            "WEEKLY", "CUSTOM_WEEKS" -> {
                val baseCal = Calendar.getInstance(tz).apply { timeInMillis = baseUtcMillis }
                val hour = baseCal.get(Calendar.HOUR_OF_DAY)
                val minute = baseCal.get(Calendar.MINUTE)
                val stepMs = 7L * 86_400_000L * safeInterval.toLong()
                val approxSteps = ((afterUtcMillis - baseUtcMillis) / stepMs).coerceAtLeast(0L)
                val safeJumpSteps = (approxSteps - 1L).coerceAtLeast(0L)
                var remainingDays = safeJumpSteps * 7L * safeInterval.toLong()
                while (remainingDays > 0L) {
                    val chunk = minOf(remainingDays, 100_000L).toInt()
                    baseCal.add(Calendar.DAY_OF_YEAR, chunk)
                    remainingDays -= chunk
                }
                baseCal.set(Calendar.HOUR_OF_DAY, hour)
                baseCal.set(Calendar.MINUTE, minute)
                baseCal.set(Calendar.SECOND, 0)
                baseCal.set(Calendar.MILLISECOND, 0)

                var candidate = baseCal.timeInMillis
                var fineGuard = 0
                while (candidate <= afterUtcMillis && fineGuard < 8) {
                    candidate = addRecurrenceUtc(candidate, ruleName, safeInterval, timeZoneId)
                    fineGuard++
                }
                candidate
            }

            "MONTHLY" -> {
                val baseCal = Calendar.getInstance(tz).apply { timeInMillis = baseUtcMillis }
                val hour = baseCal.get(Calendar.HOUR_OF_DAY)
                val minute = baseCal.get(Calendar.MINUTE)
                val baseJ = fromUtcMillis(baseUtcMillis, timeZoneId)
                val afterJ = fromUtcMillis(afterUtcMillis, timeZoneId)
                val monthDiff = ((afterJ.year - baseJ.year) * 12) + (afterJ.month - baseJ.month)
                var stepIndex = ((monthDiff / safeInterval) - 1).coerceAtLeast(1)
                val baseTotalMonths = (baseJ.year * 12) + (baseJ.month - 1)

                var candidate = baseUtcMillis
                var fineGuard = 0
                while (fineGuard < 6) {
                    val targetTotalMonths = baseTotalMonths + (stepIndex * safeInterval)
                    val targetYear = targetTotalMonths / 12
                    val targetMonth = (targetTotalMonths % 12) + 1
                    val maxDay = getJalaliMonthDays(targetYear, targetMonth)
                    val targetDay = baseJ.day.coerceAtMost(maxDay)
                    candidate = jalaliDateToUtcMillis(targetYear, targetMonth, targetDay, hour, minute, timeZoneId)
                    if (candidate > afterUtcMillis) break
                    stepIndex++
                    fineGuard++
                }
                candidate
            }

            "CUSTOM_HOURS" -> {
                val baseCal = Calendar.getInstance(tz).apply { timeInMillis = baseUtcMillis }
                val stepMs = safeInterval.toLong() * 3_600_000L
                val approxSteps = ((afterUtcMillis - baseUtcMillis) / stepMs).coerceAtLeast(0L)
                val safeJumpSteps = (approxSteps - 1L).coerceAtLeast(0L)
                var remainingHours = safeJumpSteps * safeInterval.toLong()
                while (remainingHours > 0L) {
                    val chunk = minOf(remainingHours, 100_000L).toInt()
                    baseCal.add(Calendar.HOUR_OF_DAY, chunk)
                    remainingHours -= chunk
                }
                baseCal.set(Calendar.SECOND, 0)
                baseCal.set(Calendar.MILLISECOND, 0)

                var candidate = baseCal.timeInMillis
                var fineGuard = 0
                while (candidate <= afterUtcMillis && fineGuard < 8) {
                    candidate = addRecurrenceUtc(candidate, ruleName, safeInterval, timeZoneId)
                    fineGuard++
                }
                candidate
            }

            else -> baseUtcMillis
        }
    }

    /**
     * Re-anchors an existing local wall-clock schedule when the device timezone changes so
     * a 10:00 AM schedule in the old timezone becomes 10:00 AM local time in the new timezone.
     */
    fun remapWallClockTime(
        utcMillis: Long,
        fromZoneId: String,
        toZoneId: String
    ): Long {
        if (fromZoneId.isBlank() || toZoneId.isBlank() || fromZoneId == toZoneId) return utcMillis
        val fromCal = Calendar.getInstance(resolveTimeZone(fromZoneId)).apply {
            timeInMillis = utcMillis
        }
        val toCal = Calendar.getInstance(resolveTimeZone(toZoneId)).apply {
            set(Calendar.YEAR, fromCal.get(Calendar.YEAR))
            set(Calendar.MONTH, fromCal.get(Calendar.MONTH))
            set(Calendar.DAY_OF_MONTH, fromCal.get(Calendar.DAY_OF_MONTH))
            set(Calendar.HOUR_OF_DAY, fromCal.get(Calendar.HOUR_OF_DAY))
            set(Calendar.MINUTE, fromCal.get(Calendar.MINUTE))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return toCal.timeInMillis
    }

    fun formatZoneSummaryFa(
        zoneId: String = deviceZoneId(),
        utcMillis: Long = System.currentTimeMillis(),
        usePersianDigits: Boolean = true
    ): String {
        val tz = resolveTimeZone(zoneId)
        val offsetMillis = tz.getOffset(utcMillis)
        val sign = if (offsetMillis >= 0) "+" else "-"
        val totalMinutes = abs(offsetMillis) / 60_000
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        val offsetLabel = "UTC$sign%02d:%02d".format(hours, mins)
        val dstTag = if (tz.inDaylightTime(Date(utcMillis))) " • ساعت تابستانی (DST)" else ""
        val raw = "${tz.id} ($offsetLabel)$dstTag"
        return if (usePersianDigits) toPersianDigits(raw) else raw
    }

    fun formatTime24h(
        utcMillis: Long,
        timeZoneId: String = deviceZoneId(),
        usePersianDigits: Boolean = true
    ): String {
        val tz = resolveTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = utcMillis }
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        val raw = "%02d:%02d".format(h, m)
        return if (usePersianDigits) toPersianDigits(raw) else raw
    }

    fun startOfLocalDayUtc(
        utcMillis: Long,
        timeZoneId: String = deviceZoneId()
    ): Long {
        val tz = resolveTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = utcMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun jalaliKeyToUtcMillis(
        jalaliDateKey: String,
        hour24: Int,
        minute: Int,
        timeZoneId: String = deviceZoneId()
    ): Long? {
        val parts = jalaliDateKey.trim().split("-")
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        return jalaliDateToUtcMillis(y, m, d, hour24, minute, timeZoneId)
    }

    fun formatRelativeDateTimeFa(
        utcMillis: Long,
        nowUtcMillis: Long = System.currentTimeMillis(),
        timeZoneId: String = deviceZoneId(),
        usePersianDigits: Boolean = true
    ): String {
        val diffDays = (fromUtcMillis(utcMillis, timeZoneId).toEpochDay() -
            fromUtcMillis(nowUtcMillis, timeZoneId).toEpochDay()).toInt()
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

    fun formatDateTimeFa(
        utcMillis: Long,
        timeZoneId: String = deviceZoneId(),
        usePersianDigits: Boolean = true
    ): String {
        val dateStr = fromUtcMillis(utcMillis, timeZoneId).formatFa(usePersianDigits, includeDayOfWeek = false)
        val timeStr = formatTime24h(utcMillis, timeZoneId, usePersianDigits)
        return "$dateStr • ساعت $timeStr"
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
        timeZoneId: String = deviceZoneId()
    ): Long {
        val (gy, gm, gd) = jalaliToGregorian(jy, jm, jd)
        val tz = resolveTimeZone(timeZoneId)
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

    fun nextWeekdayOffset(
        targetCalendarDow: Int,
        nowUtcMillis: Long,
        timeZoneId: String = deviceZoneId()
    ): Int = nextWeekdayOffset(
        targetCalendarDow = targetCalendarDow,
        nowUtcMillis = nowUtcMillis,
        timeZoneId = timeZoneId,
        forceNextWeek = false
    )

    fun nextWeekdayOffset(
        targetCalendarDow: Int,
        nowUtcMillis: Long,
        timeZoneId: String = deviceZoneId(),
        forceNextWeek: Boolean,
        allowToday: Boolean = false
    ): Int {
        val tz = resolveTimeZone(timeZoneId)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = nowUtcMillis }
        val currentDow = cal.get(Calendar.DAY_OF_WEEK)
        var diff = targetCalendarDow - currentDow
        if (diff == 0 && allowToday && !forceNextWeek) {
            return 0
        }
        if (diff <= 0) diff += 7
        if (forceNextWeek && jalaliDayOfWeekIndex(targetCalendarDow) > jalaliDayOfWeekIndex(currentDow)) {
            diff += 7
        }
        return abs(diff)
    }
}
