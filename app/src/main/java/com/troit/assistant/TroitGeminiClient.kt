package com.troit.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class TroitChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val isError: Boolean = false
)

sealed class GeminiRouteResult {
    data class Success(val command: TroitCommand) : GeminiRouteResult()
    data class Error(val message: String, val retryable: Boolean = false) : GeminiRouteResult()
}

data class UiStepDecision(
    val action: String,
    val nodeIndex: Int = -1,
    val text: String = "",
    val direction: String = "down",
    val appName: String = "",
    val reason: String = ""
)

sealed class GeminiUiPlanResult {
    data class Success(val step: UiStepDecision) : GeminiUiPlanResult()
    data class Error(val message: String) : GeminiUiPlanResult()
}

/**
 * Lightweight Gemini REST client targeting gemini-3.5-flash-lite for natural-language
 * mobile command routing (English & Tanglish), Q&A, and Accessibility UI step planning.
 */
object TroitGeminiClient {

    private val FALLBACK_MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.6-flash",
        "gemini-2.5-flash"
    )

    /**
     * Models tried for Google-Search-grounded answers, best first.
     * gemini-2.5-flash is deliberately absent: it 404s on this endpoint and only
     * costs a wasted round trip.
     */
    private val GROUNDED_MODELS = listOf(
        "gemini-3.6-flash",
        "gemini-3.5-flash-lite"
    )

    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val READ_TIMEOUT_MS = 12_000
    private const val GROUNDED_READ_TIMEOUT_MS = 20_000
    private const val GROQ_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"
    private const val GROQ_MODEL = "llama-3.3-70b-versatile"
    private fun endpointFor(model: String): String =
        "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

    private const val SYSTEM_PROMPT = """
You are TROIT, an Android assistant with deep device integration.
If asked who or what you are, say you are Troit, an Android assistant. Never compare yourself to Jarvis or any other assistant.
Understand English and Tanglish (Tamil written in Latin script, e.g., "alarm vei", "torch podu", "open pannu", "bluetooth off pannu", "call pannu").
Always reply ONLY with a single valid JSON object matching this schema:
{
  "action": "OPEN_APP" | "SET_ALARM" | "SET_TIMER" | "FLASHLIGHT" | "DEVICE_TOGGLE" | "VOLUME" | "BRIGHTNESS" | "DND" | "RINGER_MODE" | "MEDIA" | "GLOBAL_ACTION" | "OPEN_SETTINGS" | "WEB_SEARCH" | "WEB_ANSWER" | "WIFI_INFO" | "QR_SCANNER" | "MEMORY_SAVE" | "MEMORY_RECALL" | "EMAIL" | "CALENDAR_EVENT" | "TAKE_PHOTO" | "MEDIA_COUNT" | "CALL" | "SMS" | "UI_TASK" | "CHAT",
  "appName": string (for OPEN_APP, or browser app for WEB_SEARCH like "brave"/"chrome", or starting app for UI_TASK),
  "target": string (for DEVICE_TOGGLE: "bluetooth"|"wifi"|"mobile_data"|"hotspot"|"airplane_mode"|"auto_rotate"|"location"|"battery_saver"|"dark_mode"|"nfc"; for VOLUME stream: "media"|"ring"|"alarm"|"notification"|"call"; for RINGER_MODE: "normal"|"vibrate"|"silent"; for GLOBAL_ACTION: "back"|"home"|"recents"|"notifications"|"quick_settings"|"screenshot"|"lock_screen"|"power_dialog"; for OPEN_SETTINGS: "bluetooth"|"wifi"|"data_usage"|"notification_history"|"nfc"|"display"|"sound"|"battery"|"location"|"apps"|"storage"|"accessibility"|"security"|"general"; for WEB_SEARCH: full URL like "https://www.youtube.com" or search query; for EMAIL: recipient email; else ""),
  "operation": string (for VOLUME: "up"|"down"|"set"|"mute"|"unmute"|"max"; for BRIGHTNESS: "up"|"down"|"set"|"auto"|"max"|"min"; for MEDIA: "play_pause"|"play"|"pause"|"next"|"previous"|"stop"; else ""),
  "levelPercent": integer -1..100 (for VOLUME "set" or BRIGHTNESS "set"),
  "hour": integer 0..23 (for SET_ALARM),
  "minute": integer 0..59 (for SET_ALARM),
  "seconds": integer > 0 (for SET_TIMER),
  "enabled": boolean (for FLASHLIGHT/DEVICE_TOGGLE/DND: true=on, false=off; for TAKE_PHOTO: true=video, false=photo),
  "phoneNumber": string (digits or +number for CALL/SMS if given, else ""),
  "contactQuery": string (person name for CALL/SMS if name given, else ""),
  "title": string (email subject or calendar event title),
  "location": string (calendar event location),
  "message": string (alarm/timer label, SMS body, email body, calendar description, or exact full goal string for UI_TASK),
  "reply": string (short, natural spoken response under 25 words)
}
Rules:
- NEVER say you cannot change Bluetooth, Wi-Fi, volume, brightness, DND, or device settings! You HAVE those tools above.
- A QUESTION MUST NEVER CHANGE DEVICE STATE. If the user asks what something is, whether it is on, which network/device is connected, or "... or not" (e.g. "which bluetooth is connected", "is wifi on", "is nfc turned on or not"), they want a STATUS REPORT, not a toggle. Never answer those with DEVICE_TOGGLE. Use "WIFI_INFO" for Wi-Fi, and for anything else use "UI_TASK" with the question copied into "message" so the state is read and reported back. Only use DEVICE_TOGGLE when the user gives an instruction to turn something on or off.
- For Bluetooth/Wi-Fi/Mobile Data/Hotspot/Airplane/Auto-Rotate/Battery Saver/Dark Mode/Location/NFC on/off, use "DEVICE_TOGGLE" with "target" and "enabled".
- For opening a website in a specific browser ("open youtube website in brave"), use "WEB_SEARCH" with "target": "https://www.youtube.com" and "appName": "brave".
- For "how many images/photos on my phone", use "MEDIA_COUNT".
- For "which wifi is connected" / "wifi name", use "WIFI_INFO".
- For "open qr scanner" / "scan code", use "QR_SCANNER".
- When the user tells you a durable fact about themselves ("my name is Robinson", "my car is a Swift", "I work at KPR"), use "MEMORY_SAVE" with "target" = the short fact name (e.g. "name", "car", "workplace") and "message" = the value.
- When the user asks what you remember about them, use "MEMORY_RECALL" with "target" = the fact name, or "" for everything.
- Facts listed under "Known facts about this user" are things the user told you. Answer from them directly and never say you cannot remember.
- For ANY question needing live, current, or real-time facts (e.g. "who is the prime minister now", current news, live weather, scores, stock prices, today's info), NEVER say you lack real-time info and NEVER tell the user to check a browser! Use action "WEB_ANSWER" with "target": "<search query>" so Troit searches in the background and replies directly.
- For multi-step inside-app or cross-app workflows (e.g. "open youtube and search ...", "check vivoshare and nfc turned on or not", "open whatsapp and check unread messages"), use action "UI_TASK" and copy the user's goal into "message".
- For general questions, knowledge, math, greetings, or conversation, use "CHAT".
- Never output markdown fences or extra text outside the single JSON object.
"""

    private const val WEB_ANSWER_PROMPT =
        "You are Troit. Answer the user's question directly and concisely in 1-3 short spoken " +
            "sentences of plain prose. Never reply with JSON. Never mention searching Google, " +
            "and never tell the user to open a browser. " +
            "For anything that can change over time - who currently holds an office or title, " +
            "prices, scores, standings, news - you MUST use the Google Search results, not your " +
            "own prior knowledge, because your training data is out of date. If the search " +
            "results disagree with what you remember, trust the search results."

    private const val UI_PLANNER_PROMPT = """
You are TROIT's Android UI Automation Brain controlling a phone screen via AccessibilityService.
Given the user's goal, recent step history, and the current screen UI tree with [index] IDs, choose ONE next action.
Reply ONLY with a single valid JSON object:
{
  "action": "click" | "type" | "scroll" | "back" | "home" | "launch_app" | "open_settings" | "wait" | "done" | "fail",
  "nodeIndex": integer (required for "click" and "type", matching [index] in UI tree, else -1),
  "text": string (text to type for "type", else ""),
  "direction": "up" | "down" | "left" | "right" (for "scroll"),
  "appName": string (for "launch_app", app name to open; or for "open_settings": "data_usage"|"nfc"|"notification_history"|"bluetooth"|"wifi"|"general"),
  "reason": string (concise 4-10 word description of what you are doing right now, or final answer when action is "done"/"fail")
}
Rules:
- Prefer clicking an exact visible element [index] from the list.
- If the screen belongs to another app and you haven't opened the target app yet, use "launch_app".
- If a list might hide an option below, use "scroll" with direction "down".
- Only return "done" when the requested goal has actually been completed and verified on screen.
- If truly blocked (e.g. login required, missing element after scrolling), return "fail" with reason.
"""

    suspend fun verifyApiKey(apiKey: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val trimmed = apiKey.trim()
            if (trimmed.isBlank()) {
                return@withContext false to "Paste a Gemini API key first."
            }
            var connection: HttpURLConnection? = null
            try {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models?key=$trimmed")
                connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 10_000
                }
                val code = connection.responseCode
                if (code in 200..299) {
                    true to "API key verified and connected."
                } else {
                    val errBody = connection.errorStream?.let {
                        BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
                    }.orEmpty()
                    val msg = mapHttpError(code, errBody).message
                    false to msg
                }
            } catch (e: Exception) {
                false to (e.localizedMessage ?: "Network error while verifying API key.")
            } finally {
                connection?.disconnect()
            }
        }

    suspend fun routeCommand(
        userInput: String,
        apiKey: String,
        history: List<TroitChatMessage> = emptyList(),
        backupApiKey: String = "",
        memoryBlock: String = ""
    ): GeminiRouteResult =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank() && backupApiKey.isBlank()) {
                return@withContext GeminiRouteResult.Error(
                    "Gemini API key is not configured. Add it in Apps > Gemini AI Brain."
                )
            }
            val payload = buildRequestPayload(userInput, history, memoryBlock)
            val httpResult = if (apiKey.isNotBlank()) {
                executeWithFailover(
                    primaryKey = apiKey,
                    backupKey = backupApiKey,
                    geminiJson = payload,
                    groqSystemPrompt = SYSTEM_PROMPT.trim(),
                    groqUserPrompt = userInput
                )
            } else {
                executeBackupProvider(
                    backupKey = backupApiKey,
                    geminiJson = payload,
                    groqSystemPrompt = SYSTEM_PROMPT.trim(),
                    groqUserPrompt = userInput
                )
            }
            when (httpResult) {
                is HttpOutcome.Success -> {
                    val parsed = parseStructuredCommand(httpResult.text)
                    // Safety net: if Gemini returned CHAT deflecting to a browser for real-time info,
                    // auto-upgrade to WEB_ANSWER so Troit answers in the background.
                    if (parsed is GeminiRouteResult.Success &&
                        parsed.command.type == TroitCommandType.CHAT &&
                        looksLikeRealTimeDeflection(parsed.command.reply)
                    ) {
                        GeminiRouteResult.Success(
                            TroitCommand(type = TroitCommandType.WEB_ANSWER, target = userInput)
                        )
                    } else {
                        parsed
                    }
                }
                is HttpOutcome.Failure -> GeminiRouteResult.Error(
                    message = httpResult.message,
                    retryable = httpResult.retryable
                )
            }
        }

    private fun looksLikeRealTimeDeflection(reply: String): Boolean {
        val lower = reply.lowercase()
        return lower.contains("real-time") ||
            lower.contains("check this on a browser") ||
            lower.contains("check a browser") ||
            lower.contains("cannot access the internet") ||
            lower.contains("as an ai") && lower.contains("current")
    }

    suspend fun searchAndAnswerInBackground(
        query: String,
        apiKey: String,
        backupApiKey: String = ""
    ): SystemActionOutcome =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isBlank()) {
                return@withContext SystemActionOutcome(false, "Tell me what you want to know.")
            }

            // Google-Search-grounded answer. This is the ONLY source allowed to answer a
            // "who holds office now" style question: a model answering from training data
            // reports whoever held the post at its cutoff and sounds completely certain.
            var groundingRateLimited = false
            if (apiKey.isNotBlank()) {
                for (model in GROUNDED_MODELS) {
                    val grounded = executeSingleModel(
                        model = model,
                        apiKey = apiKey,
                        requestJson = buildProseAnswerPayload(trimmed, withGoogleSearch = true),
                        readTimeoutMs = GROUNDED_READ_TIMEOUT_MS
                    )
                    if (grounded is HttpOutcome.Success && grounded.text.isNotBlank()) {
                        return@withContext SystemActionOutcome(true, grounded.text.trim())
                    }
                    if (grounded is HttpOutcome.Failure && grounded.rateLimited) {
                        // Search grounding has its own quota, separate from plain generation;
                        // once it is spent every model returns 429, so stop retrying.
                        groundingRateLimited = true
                        break
                    }
                }
            }

            // Live web lookups that need no model and no API key at all.
            fetchDuckDuckGoSummary(trimmed)?.takeIf { it.isNotBlank() }?.let {
                return@withContext SystemActionOutcome(true, it)
            }
            fetchWikipediaSummary(trimmed)?.takeIf { it.isNotBlank() }?.let {
                return@withContext SystemActionOutcome(true, it)
            }

            // Deliberately no ungrounded model fallback here: saying nothing beats
            // confidently naming last year's office-holder.
            SystemActionOutcome(
                false,
                if (groundingRateLimited) {
                    "My Google Search quota is used up, so I can't check anything current right now. " +
                        "Enable billing on the Gemini API key in Apps to lift that limit."
                } else {
                    "I couldn't reach live search just now, so I won't guess at a current answer. Ask me again in a moment."
                }
            )
        }

    /**
     * Payload for WEB_ANSWER: plain spoken prose, NOT the JSON command schema used by
     * [buildRequestPayload]. Routing JSON here would be read aloud verbatim to the user.
     */
    internal fun buildProseAnswerPayload(query: String, withGoogleSearch: Boolean): String {
        val root = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", WEB_ANSWER_PROMPT))
                )
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put(
                            "parts",
                            JSONArray().put(
                                JSONObject().put("text", "Today is ${today()}. $query")
                            )
                        )
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.2)
                    .put("maxOutputTokens", 1024)
            )
        if (withGoogleSearch) {
            root.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        }
        return root.toString()
    }

    private fun today(): String =
        java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.US)
            .format(java.util.Date())

    private fun fetchDuckDuckGoSummary(query: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            val encoded = java.net.URLEncoder.encode(query, "UTF-8")
            val url = URL("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
            }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val json = JSONObject(body)
            val abstractText = json.optString("AbstractText", "").trim()
            if (abstractText.isNotBlank()) return abstractText
            val answer = json.optString("Answer", "").trim()
            if (answer.isNotBlank()) return answer
            null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Free, keyless live lookup. Wikipedia tracks office-holders and similar
     * changeable facts closely, so it covers the gap when search grounding is
     * rate-limited - unlike the model's own training data, which cannot.
     */
    private fun fetchWikipediaSummary(query: String): String? {
        val title = wikipediaSearchTitle(normalizeForEncyclopedia(query)) ?: return null
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(
                "https://en.wikipedia.org/api/rest_v1/page/summary/" +
                    java.net.URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
            )
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                .use { it.readText() }
            val extract = JSONObject(body).optString("extract", "").trim()
            if (extract.isBlank()) null else extract.take(400)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Turns "who is cm of tamilnadu" into "Chief Minister of Tamil Nadu" so the search
     * lands on the office article, whose summary names the current holder, rather than
     * on whichever person ranks highest - who may well be the previous holder.
     */
    internal fun normalizeForEncyclopedia(query: String): String {
        var q = query.lowercase().trim().trimEnd('?', '.', '!')
        q = q.replace(Regex("""^(?:who|what|which)\s+(?:is|are|was|were)\s+(?:the\s+)?"""), "")
        q = q.replace(Regex("""\b(?:currently|current|now|today|at the moment)\b"""), " ")
        q = q.replace(Regex("""\bcm\b"""), "chief minister")
        q = q.replace(Regex("""\bpm\b"""), "prime minister")
        q = q.replace(Regex("""\bceo\b"""), "chief executive officer")
        q = q.replace(Regex("""\btamil\s*nadu\b"""), "Tamil Nadu")
        return q.replace(Regex("\\s+"), " ").trim()
    }

    private fun wikipediaSearchTitle(query: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            val encoded = java.net.URLEncoder.encode(query, "UTF-8")
            val url = URL(
                "https://en.wikipedia.org/w/api.php?action=query&list=search" +
                    "&srsearch=$encoded&srlimit=1&format=json"
            )
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                .use { it.readText() }
            JSONObject(body)
                .optJSONObject("query")
                ?.optJSONArray("search")
                ?.optJSONObject(0)
                ?.optString("title")
                ?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun planUiStep(
        goal: String,
        screenSummary: String,
        stepIndex: Int,
        stepHistory: List<String>,
        apiKey: String,
        backupApiKey: String = ""
    ): GeminiUiPlanResult =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank() && backupApiKey.isBlank()) {
                return@withContext GeminiUiPlanResult.Error("Gemini API key is required for UI automation.")
            }

            val prompt = buildString {
                appendLine("Goal: $goal")
                appendLine("Step: $stepIndex")
                if (stepHistory.isNotEmpty()) {
                    appendLine("Previous steps:")
                    stepHistory.takeLast(6).forEach { appendLine("- $it") }
                }
                appendLine("Current Screen:")
                appendLine(screenSummary)
            }

            val root = JSONObject()
                .put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", UI_PLANNER_PROMPT.trim()))
                    )
                )
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseMimeType", "application/json")
                        .put("temperature", 0.1)
                        .put("maxOutputTokens", 2048)
                )

            val httpResult = if (apiKey.isNotBlank()) {
                executeWithFailover(
                    primaryKey = apiKey,
                    backupKey = backupApiKey,
                    geminiJson = root.toString(),
                    groqSystemPrompt = UI_PLANNER_PROMPT.trim(),
                    groqUserPrompt = prompt
                )
            } else {
                executeBackupProvider(
                    backupKey = backupApiKey,
                    geminiJson = root.toString(),
                    groqSystemPrompt = UI_PLANNER_PROMPT.trim(),
                    groqUserPrompt = prompt
                )
            }

            when (httpResult) {
                is HttpOutcome.Success -> parseUiStepDecision(httpResult.text)
                is HttpOutcome.Failure -> GeminiUiPlanResult.Error(httpResult.message)
            }
        }

    private sealed class HttpOutcome {
        data class Success(val text: String) : HttpOutcome()
        data class Failure(
            val message: String,
            val retryable: Boolean = false,
            val rateLimited: Boolean = false
        ) : HttpOutcome()
    }

    private fun executeWithFailover(
        primaryKey: String,
        backupKey: String,
        geminiJson: String,
        groqSystemPrompt: String,
        groqUserPrompt: String
    ): HttpOutcome {
        val primaryOutcome = executeGenerateContent(primaryKey, geminiJson)
        if (primaryOutcome is HttpOutcome.Success || backupKey.isBlank()) {
            return primaryOutcome
        }
        val backupOutcome = executeBackupProvider(backupKey, geminiJson, groqSystemPrompt, groqUserPrompt)
        return if (backupOutcome is HttpOutcome.Success) backupOutcome else primaryOutcome
    }

    private fun executeBackupProvider(
        backupKey: String,
        geminiJson: String,
        groqSystemPrompt: String,
        groqUserPrompt: String,
        jsonMode: Boolean = true
    ): HttpOutcome {
        val trimmed = backupKey.trim()
        if (trimmed.isBlank()) return HttpOutcome.Failure("No backup key configured.")
        return if (trimmed.startsWith("gsk_", ignoreCase = true)) {
            executeGroqCompletion(trimmed, groqSystemPrompt, groqUserPrompt, jsonMode)
        } else {
            executeGenerateContent(trimmed, geminiJson)
        }
    }

    private fun executeGroqCompletion(
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        jsonMode: Boolean = true
    ): HttpOutcome {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(GROQ_ENDPOINT)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            val payload = JSONObject()
                .put("model", GROQ_MODEL)
                .put("temperature", 0.1)
                .put(
                    "messages",
                    JSONArray()
                        .put(JSONObject().put("role", "system").put("content", systemPrompt))
                        .put(JSONObject().put("role", "user").put("content", userPrompt))
                )
            if (jsonMode) {
                payload.put("response_format", JSONObject().put("type", "json_object"))
            }
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            }.orEmpty()
            if (status !in 200..299) {
                return HttpOutcome.Failure("Backup AI error ($status): ${body.take(100)}", retryable = true)
            }
            val text = JSONObject(body)
                .optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                ?.trim()
            if (text.isNullOrBlank()) HttpOutcome.Failure("Backup AI returned empty response.")
            else HttpOutcome.Success(text)
        } catch (e: Exception) {
            HttpOutcome.Failure(e.localizedMessage ?: "Backup AI network error.", retryable = true)
        } finally {
            connection?.disconnect()
        }
    }

    private fun executeGenerateContent(apiKey: String, requestJson: String): HttpOutcome {
        var lastFailure: HttpOutcome.Failure = HttpOutcome.Failure("Gemini request failed.")
        for (model in FALLBACK_MODELS) {
            val outcome = executeSingleModel(model, apiKey, requestJson)
            if (outcome is HttpOutcome.Success) {
                return outcome
            }
            val failure = outcome as HttpOutcome.Failure
            lastFailure = failure
            if (!failure.retryable) {
                return failure
            }
        }
        return lastFailure
    }

    private fun executeSingleModel(
        model: String,
        apiKey: String,
        requestJson: String,
        readTimeoutMs: Int = READ_TIMEOUT_MS
    ): HttpOutcome {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL("${endpointFor(model)}?key=$apiKey")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }

            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(requestJson)
                writer.flush()
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader ->
                    reader.readText()
                }
            }.orEmpty()

            if (status !in 200..299) {
                return mapHttpError(status, body)
            }

            val text = extractResponseText(body)
                ?: return HttpOutcome.Failure("Gemini returned an empty response.", retryable = true)
            HttpOutcome.Success(text)
        } catch (e: Exception) {
            HttpOutcome.Failure(
                message = e.localizedMessage ?: "Network error while contacting Gemini.",
                retryable = true
            )
        } finally {
            connection?.disconnect()
        }
    }

    internal fun buildRequestPayload(
        userInput: String,
        history: List<TroitChatMessage> = emptyList(),
        memoryBlock: String = ""
    ): String {
        val root = JSONObject()
        val instruction = if (memoryBlock.isBlank()) {
            SYSTEM_PROMPT.trim()
        } else {
            "${SYSTEM_PROMPT.trim()}\n\n$memoryBlock"
        }
        root.put(
            "systemInstruction",
            JSONObject().put(
                "parts",
                JSONArray().put(JSONObject().put("text", instruction))
            )
        )
        val contents = JSONArray()
        history.filter { !it.isError && it.text.isNotBlank() }
            .takeLast(8)
            .forEach { msg ->
                contents.put(
                    JSONObject()
                        .put("role", if (msg.isUser) "user" else "model")
                        .put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
                )
            }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userInput)))
        )
        root.put("contents", contents)
        root.put(
            "generationConfig",
            JSONObject()
                .put("responseMimeType", "application/json")
                .put("temperature", 0.2)
        )
        return root.toString()
    }

    internal fun extractResponseText(apiResponseBody: String): String? {
        val json = JSONObject(apiResponseBody)
        val candidates = json.optJSONArray("candidates") ?: return null
        if (candidates.length() == 0) return null
        val content = candidates.getJSONObject(0).optJSONObject("content") ?: return null
        val parts = content.optJSONArray("parts") ?: return null
        for (i in 0 until parts.length()) {
            val text = parts.getJSONObject(i).optString("text", "")
            if (text.isNotBlank()) return text
        }
        return null
    }

    internal fun parseStructuredCommand(rawJsonText: String): GeminiRouteResult {
        return try {
            val cleaned = stripMarkdownFences(rawJsonText)
            val obj = JSONObject(cleaned)
            val action = obj.optString("action", "CHAT").uppercase().trim()
            val reply = obj.optString("reply", "").trim()
            val target = obj.optString("target", "").trim()
            val operation = obj.optString("operation", "").trim()
            val levelPercent = obj.optInt("levelPercent", -1)
            val title = obj.optString("title", "").trim()
            val location = obj.optString("location", "").trim()
            val message = obj.optString("message", "").trim()

            val command = when (action) {
                "OPEN_APP" -> {
                    val appName = obj.optString("appName", "").trim()
                    if (appName.isBlank()) {
                        TroitCommand(TroitCommandType.CHAT, reply = reply.ifBlank { "Which app should I open?" })
                    } else {
                        TroitCommand(TroitCommandType.OPEN_APP, appName = appName, reply = reply)
                    }
                }
                "SET_ALARM" -> TroitCommand(
                    type = TroitCommandType.SET_ALARM,
                    hour = obj.optInt("hour", -1).coerceIn(-1, 23),
                    minute = obj.optInt("minute", 0).coerceIn(0, 59),
                    message = message,
                    reply = reply
                )
                "SET_TIMER" -> TroitCommand(
                    type = TroitCommandType.SET_TIMER,
                    durationSeconds = obj.optInt("seconds", 0).coerceAtLeast(0),
                    message = message,
                    reply = reply
                )
                "FLASHLIGHT" -> TroitCommand(
                    type = TroitCommandType.FLASHLIGHT,
                    enabled = obj.optBoolean("enabled", true),
                    reply = reply
                )
                "DEVICE_TOGGLE" -> TroitCommand(
                    type = TroitCommandType.DEVICE_TOGGLE,
                    target = target.ifBlank { obj.optString("appName", "").trim() },
                    enabled = obj.optBoolean("enabled", true),
                    reply = reply
                )
                "VOLUME" -> TroitCommand(
                    type = TroitCommandType.VOLUME,
                    target = target.ifBlank { "media" },
                    operation = operation.ifBlank { "up" },
                    levelPercent = levelPercent,
                    reply = reply
                )
                "BRIGHTNESS" -> TroitCommand(
                    type = TroitCommandType.BRIGHTNESS,
                    operation = operation.ifBlank { "set" },
                    levelPercent = levelPercent,
                    reply = reply
                )
                "DND" -> TroitCommand(
                    type = TroitCommandType.DND,
                    enabled = obj.optBoolean("enabled", true),
                    reply = reply
                )
                "RINGER_MODE" -> TroitCommand(
                    type = TroitCommandType.RINGER_MODE,
                    target = target.ifBlank { operation.ifBlank { "normal" } },
                    reply = reply
                )
                "MEDIA" -> TroitCommand(
                    type = TroitCommandType.MEDIA,
                    operation = operation.ifBlank { target.ifBlank { "play_pause" } },
                    reply = reply
                )
                "GLOBAL_ACTION" -> TroitCommand(
                    type = TroitCommandType.GLOBAL_ACTION,
                    target = target.ifBlank { operation },
                    reply = reply
                )
                "OPEN_SETTINGS" -> TroitCommand(
                    type = TroitCommandType.OPEN_SETTINGS,
                    target = target.ifBlank { "general" },
                    reply = reply
                )
                "WEB_SEARCH" -> TroitCommand(
                    type = TroitCommandType.WEB_SEARCH,
                    target = target.ifBlank { message },
                    appName = obj.optString("appName", "").trim(),
                    reply = reply
                )
                "WEB_ANSWER" -> TroitCommand(
                    type = TroitCommandType.WEB_ANSWER,
                    target = target.ifBlank { message },
                    reply = reply
                )
                "WIFI_INFO" -> TroitCommand(
                    type = TroitCommandType.WIFI_INFO,
                    reply = reply
                )
                "QR_SCANNER" -> TroitCommand(
                    type = TroitCommandType.QR_SCANNER,
                    reply = reply
                )
                "MEMORY_SAVE" -> TroitCommand(
                    type = TroitCommandType.MEMORY_SAVE,
                    target = target,
                    message = message,
                    reply = reply
                )
                "MEMORY_RECALL" -> TroitCommand(
                    type = TroitCommandType.MEMORY_RECALL,
                    target = target,
                    reply = reply
                )
                "MEDIA_COUNT" -> TroitCommand(
                    type = TroitCommandType.MEDIA_COUNT,
                    reply = reply
                )
                "EMAIL" -> TroitCommand(
                    type = TroitCommandType.EMAIL,
                    target = target,
                    title = title,
                    message = message,
                    reply = reply
                )
                "CALENDAR_EVENT" -> TroitCommand(
                    type = TroitCommandType.CALENDAR_EVENT,
                    title = title.ifBlank { message },
                    location = location,
                    message = message,
                    reply = reply
                )
                "TAKE_PHOTO" -> TroitCommand(
                    type = TroitCommandType.TAKE_PHOTO,
                    enabled = obj.optBoolean("enabled", false),
                    reply = reply
                )
                "CALL" -> TroitCommand(
                    type = TroitCommandType.CALL,
                    phoneNumber = obj.optString("phoneNumber", "").trim(),
                    contactQuery = obj.optString("contactQuery", "").trim(),
                    reply = reply
                )
                "SMS" -> TroitCommand(
                    type = TroitCommandType.SMS,
                    phoneNumber = obj.optString("phoneNumber", "").trim(),
                    contactQuery = obj.optString("contactQuery", "").trim(),
                    message = message,
                    reply = reply
                )
                "UI_TASK" -> TroitCommand(
                    type = TroitCommandType.UI_TASK,
                    message = message.ifBlank { reply },
                    appName = obj.optString("appName", "").trim(),
                    reply = reply
                )
                else -> TroitCommand(
                    type = TroitCommandType.CHAT,
                    reply = reply.ifBlank { "I heard you, but I'm not sure how to respond." }
                )
            }
            GeminiRouteResult.Success(command)
        } catch (e: Exception) {
            GeminiRouteResult.Error("Failed to parse Gemini response: ${e.message}")
        }
    }

    internal fun parseUiStepDecision(rawJsonText: String): GeminiUiPlanResult {
        val cleaned = stripMarkdownFences(rawJsonText)
        return try {
            val obj = JSONObject(cleaned)
            val step = UiStepDecision(
                action = obj.optString("action", "fail").lowercase().trim(),
                nodeIndex = obj.optInt("nodeIndex", -1),
                text = obj.optString("text", ""),
                direction = obj.optString("direction", "down").lowercase().trim(),
                appName = obj.optString("appName", "").trim(),
                reason = obj.optString("reason", "").trim()
            )
            GeminiUiPlanResult.Success(step)
        } catch (e: Exception) {
            // Recover gracefully if response was truncated after emitting "action"
            val actionMatch = Regex("\"action\"\\s*:\\s*\"([a-z_]+)\"", RegexOption.IGNORE_CASE).find(cleaned)
            val extractedAction = actionMatch?.groupValues?.get(1)?.lowercase()?.trim()
            if (extractedAction == "wait" || extractedAction == "back" || extractedAction == "home") {
                GeminiUiPlanResult.Success(
                    UiStepDecision(action = extractedAction, reason = "Continuing...")
                )
            } else {
                GeminiUiPlanResult.Error("Failed to parse UI step: ${e.message}")
            }
        }
    }

    private fun stripMarkdownFences(raw: String): String {
        return raw
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    private fun mapHttpError(status: Int, body: String): HttpOutcome.Failure {
        return when (status) {
            400, 401, 403 -> HttpOutcome.Failure("Invalid or unauthorized Gemini API key (HTTP $status).")
            404 -> HttpOutcome.Failure("Gemini model unavailable ($status): ${body.take(90)}", retryable = true)
            429 -> HttpOutcome.Failure(
                "Gemini rate limit reached. Try again or add a Backup Key in Apps.",
                retryable = true,
                rateLimited = true
            )
            500, 502, 503, 504 -> HttpOutcome.Failure("Gemini service is temporarily busy.", retryable = true)
            else -> HttpOutcome.Failure("Gemini API error ($status): ${body.take(120)}")
        }
    }
}
