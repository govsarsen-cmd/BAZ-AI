package com.bazassistant.app.commands

/**
 * Parses media and speech-rate commands independently of Android APIs.
 * Duration grammar accepts digits and Russian number words.
 */
sealed interface ParameterCommand {
    data class SeekRelative(val seconds: Long) : ParameterCommand
    data class SeekAbsolute(val milliseconds: Long) : ParameterCommand
    data class MediaSpeedSet(val factor: Float) : ParameterCommand
    data class TtsRateSet(val factor: Float) : ParameterCommand
}

class ParameterCommandParser(
    private val numbers: RussianNumbers = RussianNumbers()
) {
    fun parse(raw: String): ParameterCommand? {
        val text = raw.lowercase(java.util.Locale.ROOT).replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}:.,\\s-]"), " ")
            .replace(Regex("\\s+"), " ").trim()

        if (text.contains("говори") || text.contains("скорость речи")) {
            parseSpeed(text, "tts")?.let { return ParameterCommand.TtsRateSet(it) }
        }
        parseSpeed(text, "в")?.let { return ParameterCommand.MediaSpeedSet(it) }

        val direction = when {
            listOf("вперед", "дальше", "перемотай вперед", "промотай вперед").any(text::contains) -> 1L
            listOf("назад", "обратно", "перемотай назад", "промотай назад").any(text::contains) -> -1L
            else -> 0L
        }
        if (direction != 0L) {
            val duration = parseDurationTail(text) ?: return null
            return ParameterCommand.SeekRelative(duration * direction)
        }

        if (text.startsWith("перемотай на ") || text.startsWith("перейди на ") || text.startsWith("на ")) {
            val value = text.substringAfter(" на ").trim()
            parseClock(value)?.let { return ParameterCommand.SeekAbsolute(it) }
            parseDurationTail(text)?.let { return ParameterCommand.SeekAbsolute(it * 1_000L) }
        }
        return null
    }

    private fun parseSpeed(text: String, prefix: String): Float? {
        // Parse the speed phrase identically for media and TTS. Avoid \b here:
        // Java's word-boundary behavior around Cyrillic text can be surprising.
        if (prefix == "tts" && !text.contains("говори") && !text.contains("скорость речи")) return null
        if (prefix != "tts" && prefix != "в") return null

        val marker = Regex(
            "(?:^|\\s)в\\s+(.+?)\\s+раз(?:а)?\\s+(быстрее|медленнее)(?:$|\\s)"
        ).find(text) ?: return null
        val amount = numbers.parseNumber(marker.groupValues[1]) ?: return null
        if (amount <= 0.0) return null
        val factor = if (marker.groupValues[2] == "медленнее") 1.0 / amount else amount
        return factor.toFloat().takeIf { it.isFinite() && it in 0.5f..2.5f }
    }

    private fun parseDurationTail(text: String): Long? {
        val tail = text.substringAfterLast("на", "").trim()
        if (tail.isBlank()) return null
        val minute = Regex("(.+?)\\s+минут\\w*\\s*(.*)").find(tail)
        if (minute != null) {
            val mins = numbers.parseNumber(minute.groupValues[1]) ?: return null
            val rest = minute.groupValues[2].trim()
            val secs = if (rest.isBlank()) 0.0 else {
                val cleaned = rest.removePrefix("и ").removeSuffix(" секунд").removeSuffix(" секунды").trim()
                numbers.parseNumber(cleaned) ?: return null
            }
            return (mins * 60 + secs).toLong().takeIf { it > 0 && it <= 86_400 }
        }
        return numbers.parseDurationSeconds(tail)
            ?: numbers.parseNumber(tail)?.toLong()?.takeIf { it > 0 && it <= 86_400 }
    }

    private fun parseClock(value: String): Long? {
        val match = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(value) ?: return null
        val minutes = match.groupValues[1].toLongOrNull() ?: return null
        val seconds = match.groupValues[2].toLongOrNull() ?: return null
        if (seconds > 59) return null
        return (minutes * 60_000L + seconds * 1_000L).takeIf { it <= 86_400_000L }
    }
}
