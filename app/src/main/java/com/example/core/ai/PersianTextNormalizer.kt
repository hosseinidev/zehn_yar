package com.example.core.ai

import com.example.core.time.JalaliCalendar

/**
 * Normalizes Arabic/Persian character variants, Eastern Arabic/Persian digits,
 * diacritics, tatweel, and whitespace so Persian NLP and task matching behave consistently.
 */
object PersianTextNormalizer {

    private val DIACRITICS_REGEX = Regex("[\u064B-\u065F\u0670\u06D6-\u06ED\u0640]")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    fun normalizeForParsing(input: String): String {
        val asciiDigits = JalaliCalendar.toEnglishDigits(input)
        val sb = StringBuilder(asciiDigits.length)
        for (ch in asciiDigits) {
            when (ch) {
                '\u064A', '\u0649' -> sb.append('ی') // ي / ى -> ی
                '\u0643' -> sb.append('ک')           // ك -> ک
                '\u0629' -> sb.append('ه')           // ة -> ه
                '\u0623', '\u0625', '\u0671' -> sb.append('ا') // أ إ ٱ -> ا
                '\u0624' -> sb.append('و')           // ؤ -> و
                else -> sb.append(ch)
            }
        }
        return DIACRITICS_REGEX.replace(sb.toString(), "")
            .replace(',', '،')
            .replace(';', '؛')
            .replace('?', '؟')
            .replace('\u200f', ' ')
            .replace('\u200e', ' ')
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    fun normalizeForSearch(input: String): String =
        normalizeForParsing(input)
            .replace('\u200c', ' ')
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .lowercase()

    fun normalizeTokenCompact(input: String): String =
        normalizeForSearch(input)
            .replace(" ", "")
            .replace("،", "")
            .replace(".", "")
            .replace("؛", "")

    fun toAsciiDigits(input: String): String = JalaliCalendar.toEnglishDigits(input)
}
