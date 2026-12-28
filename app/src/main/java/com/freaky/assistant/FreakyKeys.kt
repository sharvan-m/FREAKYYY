package com.freaky.assistant

import java.math.BigDecimal
import java.math.MathContext

/** Finds on-screen keys by name, and tells whether a calculator's display shows the sum that was asked for. */
object FreakyKeys {

    private val names = mapOf(
        "×" to setOf("×", "x", "*", "multiply", "times", "multiplication", "multiplied by"),
        "÷" to setOf("÷", "/", "divide", "division", "divided by"),
        "−" to setOf("−", "-", "–", "minus", "subtract", "subtraction"),
        "+" to setOf("+", "plus", "add", "addition"),
        "=" to setOf("=", "equals", "equal", "equal to"),
        "." to setOf(".", "point", "decimal", "decimal point", "dot"),
        "%" to setOf("%", "percent", "percentage"),
        "AC" to setOf("ac", "c", "clear", "all clear", "clr", "clear all", "ac clear")
    ) + (0..9).associate { "$it" to setOf("$it", listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")[it]) }

    /** One name per key, whatever the app calls it: "× (Multiply)", "times" and "*" are all "×". */
    fun canonical(label: String): String {
        val t = label.trim().lowercase()
        val forms = listOf(t, t.substringBefore('(').trim(), t.substringAfter('(', "").substringBefore(')').trim())
        return names.entries.firstOrNull { (_, words) -> forms.any { it in words } }?.key ?: t
    }

    /** "25" has no key of its own, so it becomes 2, 5. */
    fun split(keys: List<String>, available: Set<String>): List<String> = keys.flatMap { k ->
        val c = canonical(k)
        if (c !in available && Regex("""\d+(?:\.\d+)?""").matches(c)) c.map { it.toString() } else listOf(c)
    }

    /** The sum these presses enter, from the last clear up to "="; null when it isn't one. */
    fun expression(keys: List<String>): String? {
        val after = keys.drop(keys.lastIndexOf("AC") + 1)
        val text = after.takeWhile { it != "=" }.joinToString("")
        return text.takeIf { "=" in after && Regex("""\d*\.?\d+(?:[×÷+−]\d*\.?\d+)+""").matches(it) }
    }

    fun evaluate(expression: String): BigDecimal? = try {
        val numbers = expression.split(Regex("[×÷+−]")).map(::BigDecimal).toMutableList()
        val ops = expression.filter { it in "×÷+−" }.toMutableList()
        var i = 0
        while (i < ops.size) {
            if (ops[i] == '×' || ops[i] == '÷') {
                numbers[i] = if (ops[i] == '×') numbers[i].multiply(numbers[i + 1]) else numbers[i].divide(numbers[i + 1], MathContext.DECIMAL64)
                numbers.removeAt(i + 1)
                ops.removeAt(i)
            } else i++
        }
        ops.indices.fold(numbers[0]) { sum, k -> if (ops[k] == '+') sum + numbers[k + 1] else sum - numbers[k + 1] }
    } catch (_: Exception) {
        null
    }

    /**
     * The result as the display itself shows it, or null when it doesn't show this sum. The value
     * worked out here only checks the display; it is never given as the answer.
     */
    fun shownResult(display: String, expression: String): String? {
        val right = evaluate(expression) ?: return null
        val rest = tidy(display).replaceFirst(tidy(expression), " ")
        return NUMBER.findAll(rest).map { it.value }.lastOrNull { n ->
            val v = n.toBigDecimalOrNull() ?: return@lastOrNull false
            // A long fraction is cut off at the edge of the display.
            (v - right).abs() <= right.abs().max(BigDecimal.ONE).multiply(BigDecimal("0.000001"))
        }
    }

    private val NUMBER = Regex("""-?\d+(?:\.\d+)?""")

    private fun tidy(t: String) = t.replace(Regex("""(?<=\d),(?=\d)"""), "").replace(Regex("[*xX]"), "×").replace('/', '÷').replace(Regex("(?<=\\d)\\s*[-–−]\\s*(?=\\d)"), "−")
        .replace(Regex("""\s*([×÷+−])\s*"""), "$1")

    fun pretty(expression: String) = expression.replace(Regex("[×÷+−]"), " $0 ")

    /** A goal that is only this sum: once the display shows the result, there is nothing left to do. */
    fun isOnlySum(goal: String, expression: String): Boolean {
        val inGoal = Regex("""\d+(?:\.\d+)?""").findAll(goal).map { BigDecimal(it.value) }.toList()
        val inSum = expression.split(Regex("[×÷+−]")).map(::BigDecimal)
        return inGoal.size == inSum.size && inGoal.zip(inSum).all { (a, b) -> a.compareTo(b) == 0 } &&
            !Regex("""\b(send|share|copy|message|note|save|then open|whatsapp)\b""", RegexOption.IGNORE_CASE).containsMatchIn(goal)
    }

    fun isCalculation(goal: String) = Regex("""\bcalculat""", RegexOption.IGNORE_CASE).containsMatchIn(goal) &&
        Regex("""\d+(?:\.\d+)?""").findAll(goal).count() >= 2
}
