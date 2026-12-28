package com.freaky.assistant

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Answers the phone can work out by itself: plain sums, the time and the date. No internet, no waiting. */
object FreakyQuick {

    fun answer(text: String, now: Date = Date()): FreakyCommand? {
        val t = text.lowercase().trim().trimEnd('?', '.', '!', ' ')
        return sum(t) ?: clock(t, now)
    }

    private fun say(reply: String, spoken: String = "") = FreakyCommand(FreakyCommandType.CHAT, reply = reply, spoken = spoken)

    // ---- sums: the reply is the result and nothing else ----

    private const val NUM = """\d{1,3}(?:,\d{2,3})+(?:\.\d+)?|\d+(?:\.\d+)?|\.\d+"""
    private val ASK = Regex("""^(?:what(?:'?s| is)|how much is|calculate|solve|work out)\s+(?:the answer (?:to|of)\s+)?""")
    private val ASK_END = Regex("""(?:\s*=\s*\??|\s+(?:equals|is equal to|is how much|evlo|evalo|evvalavu|evlo da|enna|ena|எவ்வளவு|என்ன))$""")
    private val WORDS = listOf(
        Regex("""\s*(?:multiplied by|times|into|பெருக்கல்|இன்டு)\s*""") to "×",
        Regex("""\s*(?:divided by|வகுத்தல்)\s*""") to "÷",
        Regex("""\s*(?:plus|கூட்டல்|ப்ளஸ்|பிளஸ்)\s*""") to "+",
        Regex("""\s*(?:minus|கழித்தல்|மைனஸ்)\s*""") to "−"
    )
    private val PERCENT = Regex("""($NUM)\s*(?:%|percent|per cent|percentage)\s+of\s+($NUM)""")
    /** "2450 la 18 percent" */
    private val PERCENT_TAMIL = Regex("""($NUM)\s*(?:la|le|ல|ல்|இல்)\s+($NUM)\s*(?:%|percent|சதவீதம்)""")
    private val ROOT = Regex("""(?:the )?(?:square )?root of ($NUM)""")
    private val POWER = Regex("""($NUM)\s*(?:\^|\*\*|to the power(?: of)?|power)\s*(\d{1,2})|($NUM) (squared|cubed)""")
    /** Said as names, dates and scores, not as sums. */
    private val NOT_SUMS = setOf("24/7", "24x7", "24*7", "9/11", "26/11", "50/50", "20/20", "10/10")

    private fun number(s: String) = BigDecimal(s.replace(",", ""))

    private fun sum(t: String): FreakyCommand? {
        if (t.length > 100 || t.none { it.isDigit() }) return null
        val asked = ASK.containsMatchIn(t) || ASK_END.containsMatchIn(t)
        val body = t.replaceFirst(ASK, "").replace(ASK_END, "").trim()
        PERCENT.matchEntire(body)?.let { m -> return result(number(m.groupValues[1]).multiply(number(m.groupValues[2])).divide(BigDecimal(100))) }
        PERCENT_TAMIL.matchEntire(body)?.let { m -> return result(number(m.groupValues[1]).multiply(number(m.groupValues[2])).divide(BigDecimal(100))) }
        ROOT.matchEntire(body)?.let { m -> return result(BigDecimal(Math.sqrt(number(m.groupValues[1]).toDouble())).round(MathContext(12))) }
        POWER.matchEntire(body)?.let { m ->
            val (base, power, base2, word) = m.destructured
            return result(if (word.isEmpty()) number(base).pow(power.toInt()) else number(base2).pow(if (word == "squared") 2 else 3))
        }
        if (body in NOT_SUMS) return null
        // "9845-22", "12/5" and "3-4-2026" on their own can be a number, a date or a score.
        if (Regex("""\d[/–-]\d""").containsMatchIn(body) && (!asked || Regex("""\d+([/-])\d+\1\d+""").containsMatchIn(body))) return null
        var e = body
        WORDS.forEach { (word, sign) -> e = e.replace(word, sign) }
        e = e.replace(Regex("""(?<=[\d)])\s*[x*]\s*(?=[–-]?[\d(.])"""), "×").replace('/', '÷').replace(Regex("[–-]"), "−")
        // Two numbers side by side are not a sum, so spaces may only stand beside a sign.
        e = e.replace(Regex("""\s*([×÷+−()])\s*"""), "$1").replace(",", "")
        if (!Regex("""[\d.×÷+−()]+""").matches(e) || e.none { it in "×÷+−" } && '(' !in e) return null
        e = e.replace(Regex("""(?<=[\d)])\("""), "×(").replace(Regex("""\)(?=\d)"""), ")×")
        if (Regex("""\d[.\d]*""").findAll(e).count() < 2) return null
        return try {
            result(work(e) ?: return null)
        } catch (_: ArithmeticException) {
            say("You can't divide by zero.")
        }
    }

    /** Works out the innermost brackets first. "-" is a minus sign that belongs to a number, "−" is a subtraction. */
    private fun work(expression: String): BigDecimal? {
        var e = expression
        val part = Regex("""\(([^()]*)\)""")
        repeat(20) {
            val m = part.find(e) ?: return flat(e)
            val inner = flat(m.groupValues[1]) ?: return null
            e = e.replaceRange(m.range, inner.toPlainString())
        }
        return null
    }

    private fun flat(text: String): BigDecimal? {
        val e = text.replace(Regex("""(^|[×÷+−])−(?=[\d.])"""), "$1-")
        if (!Regex("""-?(?:\d+(?:\.\d+)?|\.\d+)(?:[×÷+−]-?(?:\d+(?:\.\d+)?|\.\d+))*""").matches(e)) return null
        if (Regex("""÷-?0*\.?0+(?![\d.])""").containsMatchIn(e)) throw ArithmeticException()
        return FreakyKeys.evaluate(e)
    }

    private fun result(value: BigDecimal): FreakyCommand {
        val whole = value.stripTrailingZeros()
        // Whole numbers stay exact; a long fraction is cut to a length people can use.
        val short = when {
            whole.scale() <= 6 -> whole
            whole.abs() >= BigDecimal.ONE -> whole.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros()
            else -> whole.round(MathContext(6)).stripTrailingZeros()
        }
        return say(short.toPlainString())
    }

    // ---- time and date ----

    private val TIME = setOf("time", "மணி", "நேரம்", "டைம்")
    private val DATE = setOf("date", "day", "thethi", "thedhi", "kizhamai", "kilamai", "தேதி", "கிழமை")
    private val ENGLISH = setOf("what", "whats", "what's", "is", "the", "it", "it's", "tell", "me", "now", "right", "current", "today", "todays", "today's", "please", "exact")
    private val TAMIL = setOf(
        "ippo", "ipo", "ippa", "ippothu", "enna", "ena", "ennachu", "evlo", "evalo", "aachu", "achu", "sollu", "sollunga", "da", "innaiku", "innaikku", "inniku", "innikku",
        "இப்போ", "இப்போது", "இப்ப", "இப்பொழுது", "என்ன", "எத்தனை", "எவ்வளவு", "ஆச்சு", "சொல்லு", "சொல்லுங்க", "இன்னைக்கு", "இன்று", "இன்றைய"
    )
    /** Words that make it a question about now; "time" alone or "day" alone is not one. */
    private val NOW = setOf("what", "whats", "what's", "now", "current", "today", "todays", "today's", "tell") + TAMIL - setOf("da")

    private fun clock(t: String, now: Date): FreakyCommand? {
        val words = t.split(Regex("[\\s,]+")).filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 8 || words.none { it in NOW }) return null
        // "mani" is also a name, so it needs a Tamil word for "now" or "how much" beside it.
        val mani = "mani" in words && words.any { it in setOf("ippo", "ipo", "ippa", "ippothu", "evlo", "evalo", "enna", "ena") }
        val time = words.any { it in TIME } || mani
        val date = words.any { it in DATE }
        if (time == date) return null
        if (!words.all { it in TIME || it in DATE || it in ENGLISH || it in TAMIL || (mani && it == "mani") }) return null

        val language = when {
            FreakyLanguage.current != FreakyLanguage.Mode.AUTO -> FreakyLanguage.current
            FreakyLanguage.hasTamilScript(t) -> FreakyLanguage.Mode.TAMIL
            words.any { it in TAMIL || it == "mani" || it in setOf("thethi", "thedhi", "kizhamai", "kilamai") } -> FreakyLanguage.Mode.THANGLISH
            else -> FreakyLanguage.Mode.ENGLISH
        }
        fun f(p: String) = SimpleDateFormat(p, Locale.ENGLISH).format(now)
        val c = Calendar.getInstance().apply { this.time = now }
        if (time) {
            val at = f("h:mm a")
            val hour = c.get(Calendar.HOUR_OF_DAY)
            val part = when (hour) { in 4..11 -> "காலை"; in 12..15 -> "மதியம்"; in 16..18 -> "மாலை"; else -> "இரவு" }
            val tamil = "இப்போ $part மணி ${f("h:mm")}."
            return when (language) {
                FreakyLanguage.Mode.TAMIL -> say(tamil, tamil)
                FreakyLanguage.Mode.THANGLISH -> say("Ippo time $at.", tamil)
                else -> say("It's $at.")
            }
        }
        val day = listOf("ஞாயிறு", "திங்கள்", "செவ்வாய்", "புதன்", "வியாழன்", "வெள்ளி", "சனி")[c.get(Calendar.DAY_OF_WEEK) - 1]
        val month = listOf("ஜனவரி", "பிப்ரவரி", "மார்ச்", "ஏப்ரல்", "மே", "ஜூன்", "ஜூலை", "ஆகஸ்ட்", "செப்டம்பர்", "அக்டோபர்", "நவம்பர்", "டிசம்பர்")[c.get(Calendar.MONTH)]
        val tamil = "இன்னைக்கு ${day}க்கிழமை, $month ${c.get(Calendar.DAY_OF_MONTH)}."
        return when (language) {
            FreakyLanguage.Mode.TAMIL -> say(tamil, tamil)
            FreakyLanguage.Mode.THANGLISH -> say("Innaiku ${f("EEEE, d MMMM yyyy")}.", tamil)
            else -> say("Today is ${f("EEEE, d MMMM yyyy")}.")
        }
    }
}
