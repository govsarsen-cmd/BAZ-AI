package com.bazassistant.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class EmotionTagParserTest {
    @Test
    fun parsesTagSplitAcrossFragments() {
        val parser = EmotionTagParser()
        assertEquals(emptyList<EmotionTagParser.Event>(), parser.feed("Hello [la"))
        assertEquals(
            listOf(
                EmotionTagParser.Event.Text("Hello "),
                EmotionTagParser.Event.Effect("laugh")
            ),
            parser.feed("ugh] world")
        )
        assertEquals(listOf(EmotionTagParser.Event.Text(" world")), parser.finish())
    }

    @Test
    fun discardsUnknownWellFormedTagsAndCountsThem() {
        val parser = EmotionTagParser()
        assertEquals(
            listOf(EmotionTagParser.Event.Text("A  B")),
            parser.feed("A [abc] B")
        )
        assertEquals(1, parser.unknownTagCount)
    }

    @Test
    fun preservesNonTagBracketedText() {
        val parser = EmotionTagParser()
        assertEquals(
            listOf(EmotionTagParser.Event.Text("[1] [см. выше] [ABCDEFGHIJK]")),
            parser.feed("[1] [см. выше] [ABCDEFGHIJK]")
        )
        assertEquals(0, parser.unknownTagCount)
    }

    @Test
    fun flushesUnclosedTagAtEndOfStream() {
        val parser = EmotionTagParser()
        assertEquals(emptyList<EmotionTagParser.Event>(), parser.feed("Answer [lau"))
        assertEquals(
            listOf(EmotionTagParser.Event.Text("Answer [lau")),
            parser.finish()
        )
    }

    @Test
    fun flushesOldUnclosedOpeningBracketAsText() {
        val parser = EmotionTagParser()
        assertEquals(
            listOf(EmotionTagParser.Event.Text("[abcdefghijklmn")),
            parser.feed("[abcdefghijklmn")
        )
    }

    @Test
    fun preservesPunctuationInsideNonTagBrackets() {
        val parser = EmotionTagParser()
        assertEquals(
            listOf(EmotionTagParser.Event.Text("[см. выше]")),
            parser.feed("[см. выше]")
        )
    }
}
