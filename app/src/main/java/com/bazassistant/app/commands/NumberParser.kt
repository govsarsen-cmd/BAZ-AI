package com.bazassistant.app.commands

/** Backwards-compatible facade; existing timer and command code keeps its API. */
class NumberParser {
    private val numbers = RussianNumbers()
    fun parseNumber(raw: String): Double? = numbers.parseNumber(raw)
    fun parseDurationSeconds(raw: String): Long? = numbers.parseDurationSeconds(raw)
    fun parseFactor(raw: String): Double? = numbers.parseFactor(raw)
}
