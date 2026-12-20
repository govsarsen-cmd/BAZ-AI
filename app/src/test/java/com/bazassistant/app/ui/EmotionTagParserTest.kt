package com.bazassistant.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class EmotionTagParserTest {
    @Test
    fun parsesTagSplitAcrossFragments() {
        val parser = EmotionTagParser()
        assertEquals(listOf(EmotionTagParser.Event.Text("Hello ")), parser.feed("Hello [la"))
        assertEquals(
            listOf(
                EmotionTagParser.Event.Effect("laugh"),
                EmotionTagParser.Event.Text(" world")
            ),
            parser.feed("ugh] world")
        )
        assertEquals(emptyList<EmotionTagParser.Event>(), parser.finish())
    }

    @Test
    fun discardsUnknownWellFormedTagsAndCountsThem() {
        val parser = EmotionTagParser()
        assertEquals(listOf(EmotionTagParser.Event.Text("A  B")), parser.feed("A [abc] B"))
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
        assertEquals(listOf(EmotionTagParser.Event.Text("Answer ")), parser.feed("Answer [lau"))
        assertEquals(listOf(EmotionTagParser.Event.Text("[lau")), parser.finish())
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
        assertEquals(listOf(EmotionTagParser.Event.Text("[см. выше]")), parser.feed("[см. выше]"))
    }
}
