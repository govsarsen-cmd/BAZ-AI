package com.bazassistant.app.commands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParameterCommandParserTest {
    private val parser = ParameterCommandParser()

    @Test fun parsesForwardSeekInRussianWords() {
        assertEquals(
            ParameterCommand.SeekRelative(45),
            parser.parse("вперёд на сорок пять секунд")
        )
    }

    @Test fun parsesCompoundMinutesAndSeconds() {
        assertEquals(
            ParameterCommand.SeekRelative(150),
            parser.parse("перемотай вперёд на две минуты тридцать")
        )
    }

    @Test fun parsesAbsolutePositionWithoutVerb() {
        assertEquals(
            ParameterCommand.SeekAbsolute(150_000L),
            parser.parse("на две минуты тридцать")
        )
    }

    @Test fun parsesOneAndHalfTimesFaster() {
        val result = parser.parse("в полтора раза быстрее")
        assertTrue(result is ParameterCommand.MediaSpeedSet)
        assertEquals(1.5f, (result as ParameterCommand.MediaSpeedSet).factor, 0.001f)
    }

    @Test fun parsesTtsRateSeparately() {
        val result = parser.parse("говори в полтора раза быстрее")
        assertTrue(result is ParameterCommand.TtsRateSet)
        assertEquals(1.5f, (result as ParameterCommand.TtsRateSet).factor, 0.001f)
    }

    @Test fun rejectsUnsupportedSpeechRate() {
        assertTrue(parser.parse("говори в четыре раза быстрее") == null)
    }
}
