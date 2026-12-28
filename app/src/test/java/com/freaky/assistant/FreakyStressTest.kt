package com.freaky.assistant

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Nonsense, huge and hostile text must never crash Freaky or keep it busy. */
class FreakyStressTest {
    private val words = listOf(
        "open", "call", "send", "set", "alarm", "timer", "for", "at", "to", "saying", "whatsapp", "mum", "and", "then", "turn", "on", "off", "wifi", "volume",
        "delete", "pay", "calculate", "25", "×", "4", "=", "7:30", "pm", "99999999999999999999", "-1", "%", "remind", "me", "play", "pannu", "da", "என்ன", "அழை", "நாளை",
        "👨‍👩‍👧‍👦", "🙂", "\u0000", "\u202E", "\uD800", "\"", "'", "{", "}", "[", "]", "\\", "$1", "(?:", ".*", "\n", "\t", "http://a.b/%zz", "+91 98400 12345", "message", "weather", "price", "of", "usd", "inr", "bitcoin", "note", "that", "my"
    )

    private fun samples(): List<String> {
        val r = Random(7)
        val mixed = List(3000) { List(r.nextInt(1, 14)) { words[r.nextInt(words.size)] }.joinToString(if (r.nextInt(5) == 0) "" else " ") }
        val huge = listOf("a", " ", "open ", "set timer for ", "1", "1 ", "(", "ab ", "\n", "send sms to ", "அ", "🙂", "\"", "call mum and ", "25 × 4 ", "delete ", ". ", "'", "<a ", "&#", "{\"a\":", "[")
            .flatMap { listOf(it.repeat(4000 / it.length), "open " + it.repeat(4000 / it.length) + "!") }
        return mixed + huge + ""
    }

    private fun stress(name: String, limitMs: Long = 400, block: (String) -> Unit): String? {
        var slowest = 0L; var slowOn = ""
        for (s in samples()) {
            val t = System.nanoTime()
            try { block(s) } catch (e: Throwable) { return "$name CRASH ${e.javaClass.simpleName} ${e.message?.take(80)} on '${s.take(60)}' (${s.length})\n    at ${e.stackTrace.firstOrNull { "freaky" in it.className }}" }
            val ms = (System.nanoTime() - t) / 1_000_000
            if (ms > slowest) { slowest = ms; slowOn = s }
        }
        println("$name slowest ${slowest}ms on '${slowOn.take(30)}' (${slowOn.length})")
        return if (slowest > limitMs) "$name SLOW ${slowest}ms on '${slowOn.take(60)}' (${slowOn.length})" else null
    }

    @Test
    fun hostileText_neverCrashesOrHangs() {
        val g = FreakyGeminiClient
        val problems = listOfNotNull(
            stress("detectCommand") { FreakyCommandHandler.detectCommand(it) },
            stress("normalizeAppQuery") { FreakyCommandHandler.normalizeAppQuery(it) },
            stress("isPlainStateQuestion") { FreakyCommandHandler.isPlainStateQuestion(it) },
            stress("parseStructuredCommand") { g.parseStructuredCommand(it) },
            stress("parseStructuredCommand field") { g.parseStructuredCommand(org.json.JSONObject().put("action", it).put("message", it).put("hour", it).toString()) },
            stress("parseUiStepDecision") { g.parseUiStepDecision(it) },
            stress("parseUiStepDecision field") { g.parseUiStepDecision(org.json.JSONObject().put("action", "click").put("nodeIndex", it).put("x", it).put("keys", it).put("reason", it).toString()) },
            stress("bestSentences") { g.bestSentences("<p>$it</p><a x=\"$it\">$it", it) },
            stress("bestSentences plain") { g.bestSentences(it, "who is the president") },
            stress("plainAnswer") { g.plainAnswer(listOf("Page a.b: $it")) },
            stress("weatherCity") { g.weatherCity(it) },
            stress("currencyPair") { g.currencyPair(it) },
            stress("coinPair") { g.coinPair(it) },
            stress("normalizeForEncyclopedia") { g.normalizeForEncyclopedia(it) },
            stress("dangerIn") { FreakyAutomationAgent.dangerIn(it, it) },
            stress("needsSend") { FreakyAutomationAgent.needsSend(it) },
            stress("wantsOwnChat") { FreakyAutomationAgent.wantsOwnChat(it) },
            stress("accountSwitchTarget") { FreakyAutomationAgent.accountSwitchTarget(it) },
            stress("guard") { FreakyGuard.refusedByGoal(it); FreakyGuard.refusedByCommand(it) },
            stress("keys") { FreakyKeys.canonical(it); FreakyKeys.isCalculation(it); FreakyKeys.isOnlySum(it, "25×4") },
            stress("language") { FreakyLanguage.detect(it); FreakyLanguage.split(it) },
            stress("routes") { FreakyRouteStore.tokens(it) },
            stress("summary") { FreakyNotificationListenerService.summarizeMessageText(it) },
            stress("phone number") { FreakySystemActions.extractPhoneNumber(it) },
            stress("wake") { FreakyWakeWordService.extractWakeCommand(it) },
            stress("update") { FreakyUpdater.parse(it) },
            stress("payment") { FreakyPayments.looksLikePayment(it, it) }
        )
        assertTrue(problems.joinToString("\n", "\n"), problems.isEmpty())
    }

    @Test
    fun hugeWebPage_isReadQuickly() {
        val page = "<div class=\"a>b\" data-q='x'>Gold price in Chennai today is 9,500 rupees. </div><script>if (a<b) { x=\"</div>\" }</script>".repeat(5000)
        val t = System.nanoTime()
        val text = FreakyGeminiClient.bestSentences(page.take(600_000), "gold price in chennai today")
        for (piece in listOf("<a ", "<a href=\"x> ", "<script ", "<a b='", "<", "<style></script>", "&#", "</p", "<![CDATA[", "{x} ", "gold ", "gold. ")) {
            FreakyGeminiClient.bestSentences(piece.repeat(600_000 / piece.length), "gold price")
            val spent = (System.nanoTime() - t) / 1_000_000
            println("page of '$piece' done at ${spent}ms")
            assertTrue("'$piece' ${spent}ms", spent < 20_000)
        }
        assertTrue(text, text.contains("9,500") && !text.contains("a>b"))
    }
}
