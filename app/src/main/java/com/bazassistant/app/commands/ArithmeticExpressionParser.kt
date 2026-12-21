package com.bazassistant.app.commands

import java.math.BigDecimal
import java.util.Locale

/**
 * Safe offline arithmetic parser for voice commands.
 * Supports Russian number words, decimals, parentheses and +, -, *, /, %.
 * It does not evaluate source code or use a scripting engine.
 */
class ArithmeticExpressionParser {
    fun evaluate(raw: String): Double? {
        if (raw.length > MAX_EXPRESSION_LENGTH) return null
        val expression = raw.lowercase(Locale.ROOT)
            .replace(Regex("\\s+плюс\\s+"), "+")
            .replace(Regex("\\s+минус\\s+"), "-")
            .replace(Regex("\\s+(?:умножить|умножь)\\s+на\\s+"), "*")
            .replace(Regex("\\s+(?:разделить|поделить)\\s+на\\s+"), "/")
            .replace(',', '.')
            .trim()
        if (expression.isBlank()) return null

        val tokens = mutableListOf<String>()
        val parts = Regex("""[()+*/%-]|[^()+*/%-]+""").findAll(expression)
        for (part in parts) {
            val value = part.value.trim()
            if (value.isBlank()) continue
            if (value in setOf("(", ")", "+", "-", "*", "/", "%")) {
                tokens += value
            } else {
                val number = NumberParser().parseNumber(value) ?: return null
                if (!number.isFinite()) return null
                tokens += BigDecimal.valueOf(number).stripTrailingZeros().toPlainString()
            }
        }
        if (tokens.isEmpty() || tokens.size > MAX_TOKENS) return null

        var nestingDepth = 0
        for (token in tokens) {
            when (token) {
                "(" -> {
                    nestingDepth++
                    if (nestingDepth > MAX_NESTING_DEPTH) return null
                }
                ")" -> {
                    nestingDepth--
                    if (nestingDepth < 0) return null
                }
            }
        }
        if (nestingDepth != 0) return null

        return runCatching {
            val parser = Parser(tokens)
            val result = parser.expression()
            if (!parser.isAtEnd()) null else result.takeIf { it.isFinite() }
        }.getOrNull()
    }

    private companion object {
        const val MAX_EXPRESSION_LENGTH = 256
        const val MAX_TOKENS = 128
        const val MAX_NESTING_DEPTH = 32
    }

    private class Parser(private val tokens: List<String>) {
        private var position = 0

        fun isAtEnd(): Boolean = position >= tokens.size

        fun expression(): Double {
            var value = term()
            while (peek() == "+" || peek() == "-") {
                val operator = advance()
                val right = term()
                value = if (operator == "+") value + right else value - right
            }
            return value
        }

        private fun term(): Double {
            var value = factor()
            while (peek() == "*" || peek() == "/" || peek() == "%") {
                val operator = advance()
                val right = factor()
                value = when (operator) {
                    "*" -> value * right
                    "/" -> {
                        require(right != 0.0) { "Division by zero" }
                        value / right
                    }
                    else -> {
                        require(right != 0.0) { "Modulo by zero" }
                        value % right
                    }
                }
            }
            return value
        }

        private fun factor(): Double {
            when (peek()) {
                "+" -> {
                    advance()
                    return factor()
                }
                "-" -> {
                    advance()
                    return -factor()
                }
                "(" -> {
                    advance()
                    val value = expression()
                    require(advance() == ")") { "Missing closing parenthesis" }
                    return value
                }
            }
            val number = advance()
            return number.toDoubleOrNull() ?: error("Expected number")
        }

        private fun peek(): String? = tokens.getOrNull(position)

        private fun advance(): String {
            check(!isAtEnd()) { "Unexpected end of expression" }
            return tokens[position++]
        }
    }
}
