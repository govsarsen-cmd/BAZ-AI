package com.bazassistant.app.commands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RussianNumbersTest {
    private val numbers = RussianNumbers()

    @Test fun parsesCompoundMinutesAndSeconds() {
        assertEquals(150L, numbers.parseDurationSeconds("таймер на две минуты тридцать секунд"))
        assertEquals(150L, numbers.parseDurationSeconds("таймер на 2 минуты 30 секунд"))
    }

    @Test fun parsesCompoundHoursAndMinutes() {
        assertEquals(9_000L, numbers.parseDurationSeconds("напомни через два часа тридцать минут"))
    }

    @Test fun parsesSingleUnitsWithoutExplicitNumber() {
        assertEquals(3_600L, numbers.parseDurationSeconds("поставь таймер на час"))
        assertEquals(60L, numbers.parseDurationSeconds("напомни через минуту"))
    }

    @Test fun parsesHalfHour() {
        assertEquals(1_800L, numbers.parseDurationSeconds("таймер на полчаса"))
    }

    @Test fun rejectsUnsupportedOrOutOfRangeDurations() {
        assertNull(numbers.parseDurationSeconds("таймер на завтра"))
        assertNull(numbers.parseDurationSeconds("таймер на 30 часов"))
    }
}
