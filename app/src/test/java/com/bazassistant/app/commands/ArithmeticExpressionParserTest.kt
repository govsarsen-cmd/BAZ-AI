package com.bazassistant.app.commands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArithmeticExpressionParserTest {
    private val parser = ArithmeticExpressionParser()

    @Test
    fun evaluatesOperatorPrecedenceAndParentheses() {
        assertEquals(14.0, parser.evaluate("2 + 3 * 4")!!, 0.0001)
        assertEquals(20.0, parser.evaluate("(2 + 3) * 4")!!, 0.0001)
        assertEquals(-5.0, parser.evaluate("-(2 + 3)")!!, 0.0001)
    }

    @Test
    fun rejectsDivisionByZeroAndMalformedExpressions() {
        assertNull(parser.evaluate("2 / 0"))
        assertNull(parser.evaluate("2 +"))
        assertNull(parser.evaluate("(2 + 3"))
        assertNull(parser.evaluate("2 + 3)"))
    }

    @Test
    fun rejectsExcessiveExpressionSizeAndNesting() {
        assertNull(parser.evaluate("1 + ".repeat(100) + "1"))
        assertNull(parser.evaluate("(".repeat(33) + "1" + ")".repeat(33)))
    }
}
