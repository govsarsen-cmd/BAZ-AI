package com.bazassistant.app.commands

import java.text.Normalizer
import java.util.Locale

/**
 * Russian number and duration parser shared by all local intents.
 * Supports digits, common Russian cardinal numbers and fractional forms.
 */
class RussianNumbers {
    fun parseNumber(raw: String): Double? {
        val text = normalize(raw)
        Regex("-?\\d+(?:[.,]\\d+)?").find(text)?.let {
            return it.value.replace(',', '.').toDoubleOrNull()
        }
        if (text.contains("полторы")) return 1.5
        if (text.contains("полтора")) return 1.5
        if (text.contains("половин")) return 0.5
        if (text.contains("пол")) return 0.5

        val words = text.split(' ').filter { it.isNotBlank() }
        var total = 0L
        var group = 0L
        var found = false
        for (word in words) {
            val value = units[word] ?: tens[word] ?: hundreds[word]
            if (value != null) {
                found = true
                group += value
            } else if (word == "тысяча" || word == "тысячи" || word == "тысяч") {
                total += (if (group == 0L) 1L else group) * 1_000L
                group = 0L
            }
        }
        return if (found) (total + group).toDouble() else null
    }

    fun parseDurationSeconds(raw: String): Long? {
        val text = normalize(raw)
        val matches = durationPattern.findAll(text).toList()

        if (matches.isEmpty()) {
            // Natural one-unit forms without a numeral: "на час", "через минуту".
            // Match complete final tokens instead of relying on a broad regex.
            val words = text.split(' ').filter { it.isNotBlank() }
            if (words.size < 2 || words[words.lastIndex - 1] !in setOf("на", "через")) return null
            val unit = words.last()
            val implicitUnits = setOf(
                "секунда", "секунду", "секунды", "секунд", "сек",
                "минута", "минуту", "минуты", "минут", "мин",
                "час", "часа", "часов", "ч"
            )
            if (unit !in implicitUnits) return null
            return unitMultiplier(unit).toLong()
        }

        var totalSeconds = 0.0
        for (match in matches) {
            val amount = parseNumber(match.groupValues[1]) ?: return null
            totalSeconds += amount * unitMultiplier(match.groupValues[2])
            if (!totalSeconds.isFinite() || totalSeconds > 86_400.0) return null
        }
        if (totalSeconds < 1.0) return null
        return totalSeconds.toLong().coerceAtLeast(1L)
    }

    fun parseFactor(raw: String): Double? {
        val text = normalize(raw)
        val percent = Regex("(\\d+(?:[.,]\\d+)?)\\s*процент").find(text)
        if (percent != null) return percent.groupValues[1].replace(',', '.').toDoubleOrNull()?.div(100.0)
        val factor = parseNumber(text) ?: return null
        return factor.takeIf { it > 0.0 && it <= 10.0 }
    }

    private fun unitMultiplier(unit: String): Double = when {
        unit.startsWith("час") || unit == "ч" -> 3_600.0
        unit.startsWith("мин") -> 60.0
        else -> 1.0
    }

    private fun normalize(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N},.\\s-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    companion object {
        private val units = mapOf(
            "ноль" to 0L, "один" to 1L, "одна" to 1L, "одно" to 1L, "одну" to 1L,
            "одного" to 1L, "одной" to 1L, "два" to 2L, "две" to 2L, "двух" to 2L,
            "три" to 3L, "четыре" to 4L, "пять" to 5L, "шесть" to 6L, "семь" to 7L,
            "восемь" to 8L, "девять" to 9L, "десять" to 10L, "одиннадцать" to 11L,
            "двенадцать" to 12L, "тринадцать" to 13L, "четырнадцать" to 14L,
            "пятнадцать" to 15L, "шестнадцать" to 16L, "семнадцать" to 17L,
            "восемнадцать" to 18L, "девятнадцать" to 19L
        )
        private val tens = mapOf(
            "двадцать" to 20L, "тридцать" to 30L, "сорок" to 40L,
            "пятьдесят" to 50L, "шестьдесят" to 60L, "семьдесят" to 70L,
            "восемьдесят" to 80L, "девяносто" to 90L
        )
        private val hundreds = mapOf(
            "сто" to 100L, "двести" to 200L, "триста" to 300L, "четыреста" to 400L,
            "пятьсот" to 500L, "шестьсот" to 600L, "семьсот" to 700L,
            "восемьсот" to 800L, "девятьсот" to 900L
        )
        private val durationPattern: Regex by lazy {
            val numberWords = (units.keys + tens.keys + hundreds.keys +
                setOf("полтора", "полторы", "пол")).sortedByDescending { it.length }
                .joinToString("|") { Regex.escape(it) }
            val amount = """(?:\d+(?:[.,]\d+)?|(?:$numberWords)(?:\s+(?:$numberWords))*)"""
            Regex("""($amount)\s*(секунд\w*|сек\b|минут\w*|мин\b|час\w*|ч\b)""")
        }
        private val implicitDurationPattern =
            Regex("""(?:^|\s)(?:на|через)\s+(секунд\w*|сек\b|минут\w*|мин\b|час\w*|ч\b)(?:$|\s)""")
    }
}
