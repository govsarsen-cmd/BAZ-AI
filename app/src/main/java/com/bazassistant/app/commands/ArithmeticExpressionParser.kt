package com.bazassistant.app.commands

/**
 * Small arithmetic parser for offline voice commands.
 * Supports decimal numbers, parentheses and +, -, *, /, %.
 * It never evaluates source code or uses a scripting engine.
 */
class ArithmeticExpressionParser {
    fun evaluate(raw: String): Double? {
        val normalized = raw.lowercase()
            .replace(Regex("\\s+плюс\\s+"), "+")
            .replace(Regex("\\s+минус\\s+"), "-")
            .replace(Regex("\\s+(?:умножить|умножь)\\s+на\\s+"), "*")
            .replace(Regex("\\s+(?:разделить|поделить)\\s+на\\s+"), "/")
            .replace(Regex("\\s+"), "")
            .replace(',', '.')
        if (normalized.isBlank()) return null

        val tokens = mutableListOf<String>()
        var index = 0
        val tokenPattern = Regex("""(?:\d+(?:\.\d*)?|[()+\-*/%])""")
        while (index < normalized.length) {
            val match = tokenPattern.find(normalized, index) ?: return null
            if (match.range.first != index) return null
            tokens += match.value
            index = match.range.last + 1
        }
        if (tokens.isEmpty()) return null

        return runCatching {
            val parser = Parser(tokens)
            val result = parser.expression()
            if (!parser.isAtEnd()) null else result.takeIf { it.isFinite() }
        }.getOrNull()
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
