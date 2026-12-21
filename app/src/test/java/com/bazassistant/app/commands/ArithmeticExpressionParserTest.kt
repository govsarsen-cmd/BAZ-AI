package com.bazassistant.app.commands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArithmeticExpressionParserTest {
    private val parser = ArithmeticExpressionParser()

    @Test
    fun respectsOperatorPrecedenceAndParentheses() {
        assertEquals(4.0, parser.evaluate("10 - 2 * 3")!!, 0.0001)
        assertEquals(12.0, parser.evaluate("(10 - 2) * 1.5")!!, 0.0001)
    }

    @Test
    fun supportsUnarySignsAndRussianNumberWords() {
        assertEquals(-10.0, parser.evaluate("-(2 + 3) * 2")!!, 0.0001)
        assertEquals(5.0, parser.evaluate("два плюс три")!!, 0.0001)
    }

    @Test
    fun rejectsDivisionByZeroAndMalformedExpressions() {
        assertNull(parser.evaluate("10 / 0"))
        assertNull(parser.evaluate("1 + )"))
        assertNull(parser.evaluate(""))
    }

    @Test
    fun rejectsOverlongInputAndTooManyTokens() {
        assertNull(parser.evaluate("1+".repeat(130) + "1"))
        assertNull(parser.evaluate("1".repeat(257)))
    }

    @Test
    fun rejectsExcessiveParenthesisAndUnaryDepth() {
        val nested = "(".repeat(17) + "1" + ")".repeat(17)
        val unary = "-".repeat(17) + "1"
        assertNull(parser.evaluate(nested))
        assertNull(parser.evaluate(unary))
    }
}
