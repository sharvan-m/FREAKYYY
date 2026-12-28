package com.freaky.assistant

enum class FreakyCommandType {
    OPEN_APP,
    SET_ALARM,
    SET_TIMER,
    FLASHLIGHT,
    DEVICE_TOGGLE,
    VOLUME,
    BRIGHTNESS,
    DND,
    RINGER_MODE,
    MEDIA,
    GLOBAL_ACTION,
    OPEN_SETTINGS,
    WEB_SEARCH,
    WEB_ANSWER,
    YOUTUBE_SEARCH,
    WIFI_INFO,
    QR_SCANNER,
    MEMORY_SAVE,
    MEMORY_RECALL,
    MEMORY_FORGET,
    DEVICE_INFO,
    LEARN_PROCEDURE,
    EMAIL,
    CALENDAR_EVENT,
    TAKE_PHOTO,
    MEDIA_COUNT,
    CALL,
    SMS,
    WHATSAPP_SELF,
    SCREEN_RECORD,
    READ_APP_UNREAD,
    SYSTEM_UPDATE_CHECK,
    SAVE_CONTACT,
    SCREEN_TIMEOUT,
    READ_NOTIFICATIONS,
    REPLY_NOTIFICATION,
    WAKE_WORD,
    UI_TASK,
    OFFSCREEN_TASK,
    CHAT,
    UNKNOWN
}

data class FreakyCommand(
    val type: FreakyCommandType,
    val appName: String = "",
    val hour: Int = -1,
    val minute: Int = 0,
    val durationSeconds: Int = 0,
    val enabled: Boolean = true,
    val phoneNumber: String = "",
    val contactQuery: String = "",
    val message: String = "",
    val reply: String = "",
    val target: String = "",
    val operation: String = "",
    val levelPercent: Int = -1,
    val title: String = "",
    val location: String = "",
    /** True once the user has approved this action, so the safety gate does not ask twice. */
    val confirmed: Boolean = false,
    /** Tamil-script version of [reply] for the Tamil voice (Tamil / Thanglish modes). */
    val spoken: String = ""
)

object FreakyCommandHandler {

    private val commandPrefixes = listOf(
        "open up",
        "show me",
        "could you",
        "can you",
        "launch",
        "start",
        "open",
        "go to",
        "run"
    )

    private val actionSuffixes = listOf(
        "open pannunga please",
        "open pannunga",
        "launch pannunga",
        "start pannunga",
        "open pannuda",
        "launch pannu",
        "start pannu",
        "open pannu",
        "pannunga",
        "pannuda",
        "pannu",
        "thiranthu vidu",
        "thiranthu",
        "launch",
        "start",
        "open",
        "thira",
        "kaatu",
        "kattu"
    ).sortedByDescending { it.length }

    private val removableParticles = listOf(
        " ah",
        " a",
        " va",
        " da"
    )

    private val introductions = listOf(
        "hey freaky",
        "hi freaky",
        "hello freaky",
        "freaky"
    )

    private val politePrefixes = listOf(
        "please",
        "can you",
        "could you",
        "would you"
    )

    private val appQueryFillerWords = listOf(
        "my",
        "the",
        "default",
        "preferred",
        "app",
        "application",
        "please",
        "ah",
        "a",
        "va"
    )

    private val appRequestPhrases = listOf(
        "default browser",
        "my browser",
        "preferred browser",
        "browser app",
        "internet browser",
        "default gallery",
        "my default gallery",
        "my gallery",
        "default photos",
        "my photos",
        "photos app",
        "gallery app",
        "albums app",
        "default music",
        "my default music",
        "my music",
        "music app",
        "music player",
        "audio player",
        "default messaging",
        "my messages",
        "my messaging app",
        "messaging app",
        "messages app",
        "chat app",
        "default video",
        "my video app",
        "video app",
        "video player",
        "default camera",
        "my camera",
        "camera app",
        "default maps",
        "my maps",
        "maps app",
        "navigation app"
    )

    private val onPattern = Regex("""\b(on|enable|activate|start|podu|on pannu)\b""")
    private val offPattern = Regex("""\b(off|disable|deactivate|stop|close|turn\s+off|off pannu)\b""")

    fun detectCommand(input: String): FreakyCommand {
        val cleaned = stripWakeAndPolite(input)
        if (cleaned.isBlank()) {
            return unknown()
        }
        FreakyGuard.refusedByCommand(cleaned)?.let { return FreakyCommand(FreakyCommandType.CHAT, reply = FreakyGuard.message(it)) }

        // "save the number I copied as Thambi", "screen timeout 2 minutes": before memory, which
        // would otherwise swallow "save ... as ..." and reply "Got it".
        detectSaveContact(cleaned)?.let { return it }
        detectScreenTimeout(cleaned)?.let { return it }

        // Things the user teaches Freaky, and asking them back, resolve on-device.
        detectLearnedProcedure(cleaned)?.let { return it }
        detectMemorySave(cleaned)?.let { return it }
        detectMemoryForget(cleaned)?.let { return it }
        detectDeviceInfo(cleaned)?.let { return it }
        FreakyQuick.answer(cleaned)?.let { return it }
        if (FreakyWeather.isHere(cleaned)) return FreakyCommand(FreakyCommandType.WEB_ANSWER, target = cleaned)
        detectMemoryRecall(cleaned)?.let { return it }

        // "open my account in whatsapp" -> the user's own "(You)" chat, not the app's home screen.
        detectWhatsAppSelf(cleaned)?.let { return it }
        detectUnreadInApp(cleaned)?.let { return it }

        // Fast direct YouTube app search (handles both "song in youtube" and "open youtube and search ...")
        detectYouTubeSearch(cleaned)?.let { return it }

        // Direct Android Settings search -> UI_TASK so Freaky actually opens Settings and searches inside it.
        detectSettingsSearch(cleaned)?.let { return it }

        // Compound multi-step prompts (e.g. "open whatsapp and turn off read receipts")
        // skip local single-intent shortcuts so Gemini can route them as UI_TASK or rich intents.
        if (looksLikeMultiStepPrompt(cleaned)) {
            return unknown()
        }

        // 1. Direct deterministic system & device controls
        if (!isAboutSomethingElse(cleaned)) {
            detectFlashlight(cleaned)?.let { return it }
            detectQrScanner(cleaned)?.let { return it }
            detectWifiInfo(cleaned)?.let { return it }
            detectDnd(cleaned)?.let { return it }
            detectDeviceToggle(cleaned)?.let { return it }
            detectVolume(cleaned)?.let { return it }
            detectRingerMode(cleaned)?.let { return it }
            detectBrightness(cleaned)?.let { return it }
            detectMedia(cleaned)?.let { return it }
            detectScreenRecord(cleaned)?.let { return it }
            detectGlobalAction(cleaned)?.let { return it }
            detectOpenSettings(cleaned)?.let { return it }
        }
        detectTimer(cleaned)?.let { return it }
        detectAlarm(cleaned)?.let { return it }
        detectCall(cleaned)?.let { return it }
        detectSms(cleaned)?.let { return it }
        detectNotificationCommands(cleaned)?.let { return it }
        detectWakeWordCommands(cleaned)?.let { return it }
        detectMediaCount(cleaned)?.let { return it }
        detectWebSearch(cleaned)?.let { return it }

        // 2. App opening commands (English + Tanglish)
        val openApp = detectOpenApp(cleaned)
        if (openApp.type != FreakyCommandType.UNKNOWN) return openApp

        // 3. Plain factual lookups go straight to grounded search, skipping a whole
        //    routing round trip to the model.
        detectFactLookup(cleaned)?.let { return it }

        return unknown()
    }

    /**
     * Strips wake words, polite intros, opening/closing action verbs, and filler
     * words so app matching and command parsing share one normalization path.
     */
    fun normalizeAppQuery(input: String): String {
        var query = stripWakeAndPolite(input)

        val prefix = commandPrefixes.firstOrNull { query.startsWith("$it ") }
        if (prefix != null) {
            query = query.removePrefix(prefix).trim()
        }

        query = stripActionSuffixesAndParticles(query)

        appQueryFillerWords.forEach { word ->
            query = query.replace(Regex("""\b${Regex.escape(word)}\b"""), " ")
        }

        return query.replace(Regex("\\s+"), " ").trim()
    }

    private fun looksLikeMultiStepPrompt(cleaned: String): Boolean {
        return cleaned.contains(" and then ") ||
            cleaned.contains(" then ") ||
            cleaned.contains(" website") ||
            cleaned.contains("offscreen") ||
            cleaned.contains("off-screen") ||
            cleaned.contains("virtual display") ||
            cleaned.contains("in background") ||
            cleaned.contains("in the background") ||
            Regex("""\bin\s+(brave|chrome|firefox|opera|edge|safari|youtube|whatsapp|instagram|telegram|spotify|settings|play\s*store)\b""")
                .containsMatchIn(cleaned) ||
            Regex("""\band\s+(open|turn|go|look|find|check|set|change|enable|disable|send|scroll|tap|click|search|play)\b""")
                .containsMatchIn(cleaned)
    }

    private fun stripWakeAndPolite(input: String): String {
        var text = input
            .lowercase()
            .trim()
            .replace(Regex("[!?]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        introductions.forEach { phrase ->
            if (text == phrase) return ""
            if (text.startsWith("$phrase ") || text.startsWith("$phrase,")) {
                text = text.removePrefix(phrase).trimStart(',', ' ').trim()
            }
        }

        var strippedPolite = true
        while (strippedPolite) {
            strippedPolite = false
            politePrefixes.forEach { phrase ->
                if (text.startsWith("$phrase ")) {
                    text = text.removePrefix(phrase).trim()
                    strippedPolite = true
                }
            }
        }

        return text
    }

    private fun stripActionSuffixesAndParticles(input: String): String {
        var command = input.replace(".", " ").replace(",", " ").replace(Regex("\\s+"), " ").trim()
        var changed = true
        while (changed) {
            changed = false

            removableParticles.forEach { particle ->
                if (command.endsWith(particle)) {
                    command = command.removeSuffix(particle).trim()
                    changed = true
                }
            }

            val suffix = actionSuffixes.firstOrNull { action ->
                command == action || command.endsWith(" $action")
            }
            if (suffix != null) {
                command = command.removeSuffix(suffix).trim()
                changed = true
            }
        }

        return command.replace(Regex("\\s+"), " ").trim()
    }

    /** "save (this|that|the copied) number (in my contacts) as NAME", "save 98400 12345 as Ravi". */
    internal fun detectSaveContact(cleaned: String): FreakyCommand? {
        val t = cleaned.lowercase()
        if (!Regex("""\b(save|add|store)\b""").containsMatchIn(t)) return null
        val mentionsNumber = Regex("""\b(number|no|contact|mobile|phone)\b""").containsMatchIn(t) ||
            FreakySystemActions.extractPhoneNumber(cleaned).isNotBlank()
        if (!mentionsNumber) return null
        val m = Regex("""\b(?:as|name it|named|called|under)\s+(.+)$""", RegexOption.IGNORE_CASE).find(cleaned) ?: return null
        val name = m.groupValues[1]
            .replace(Regex("""\b(in|to|into)\s+(my\s+)?(contacts?|phone|contact list)\b.*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b(please|bro|brother|da|machi)\b""", RegexOption.IGNORE_CASE), "")
            .trim().trim('.', ',', '"')
        if (name.isBlank() || name.split(' ').size > 4) return null
        return FreakyCommand(
            type = FreakyCommandType.SAVE_CONTACT,
            contactQuery = name,
            phoneNumber = FreakySystemActions.extractPhoneNumber(cleaned.substring(0, m.range.first))
        )
    }

    /** "set screen timeout to 2 minutes", "change sleep timer to 30 seconds", "auto lock 1 min". */
    internal fun detectScreenTimeout(cleaned: String): FreakyCommand? {
        val t = cleaned.lowercase()
        if (!Regex("""\b(screen\s*time\s*out|screen\s*timeout|sleep\s*timer|sleep\s*time|auto\s*-?\s*lock|screen\s*off\s*time|display\s*timeout)\b""").containsMatchIn(t)) return null
        val m = Regex("""(\d+)\s*(seconds?|secs?|s|minutes?|mins?|m)\b""").find(t) ?: return null
        val n = m.groupValues[1].toIntOrNull() ?: return null
        val secs = if (m.groupValues[2].startsWith("m")) n * 60 else n
        return FreakyCommand(type = FreakyCommandType.SCREEN_TIMEOUT, durationSeconds = secs)
    }

    private fun detectOpenApp(cleaned: String): FreakyCommand {
        val noDots = cleaned.replace(Regex("[.,]+"), " ").replace(Regex("\\s+"), " ").trim()
        if (appRequestPhrases.any { phrase ->
                Regex("""\b${Regex.escape(phrase)}\b""").containsMatchIn(noDots)
            }
        ) {
            // "open messages app I mean the Google messages and read the unread messages" is a
            // compound request, not an app name - let the AI route it.
            val words = noDots.split(' ').count { it.isNotBlank() }
            val compound = Regex("""\b(and|then|i mean|read|reply|send|search|tell|check|show|play)\b""").containsMatchIn(noDots)
            if (words > 6 || compound) return unknown()
            return FreakyCommand(type = FreakyCommandType.OPEN_APP, appName = noDots)
        }

        var command = noDots
        val prefix = commandPrefixes.firstOrNull { command.startsWith("$it ") }
        val hadPrefix = prefix != null
        if (prefix != null) {
            command = command.removePrefix(prefix).trim()
        }

        val repeatedCommand = Regex("""^(.+?)\s+(?:open|launch|start)\s+\1$""")
        val repeatedMatch = repeatedCommand.matchEntire(command)
        val hadRepeatedAction = repeatedMatch != null
        if (repeatedMatch != null) {
            command = repeatedMatch.groupValues[1].trim()
        }

        val beforeSuffix = command
        command = stripActionSuffixesAndParticles(command)
        val hadSuffix = command != beforeSuffix

        if (command.isBlank() || (!hadPrefix && !hadSuffix && !hadRepeatedAction)) {
            return unknown()
        }

        // Long or descriptive open phrases (e.g. "open YouTube website in brave", "open my last photo")
        // should be routed to Gemini instead of failing app-name lookup.
        val wordCount = command.split(Regex("\\s+")).filter { it.isNotBlank() }.size
        if (wordCount > 3 ||
            Regex("""\b(website|search|history|page|video|song|photo|image|unread|usage|setting|settings|in|on|for|with|and)\b""")
                .containsMatchIn(command)
        ) {
            return unknown()
        }

        return FreakyCommand(type = FreakyCommandType.OPEN_APP, appName = command)
    }

    private fun detectFlashlight(cleaned: String): FreakyCommand? {
        if (isStateQuestion(cleaned)) return null
        val hasTorchWord = Regex("""\b(flashlight|torch|flash light)\b""").containsMatchIn(cleaned)
        if (!hasTorchWord) return null

        return when {
            offPattern.containsMatchIn(cleaned) || cleaned.contains("aana") || cleaned.contains("podathe") ->
                FreakyCommand(FreakyCommandType.FLASHLIGHT, enabled = false)
            onPattern.containsMatchIn(cleaned) ->
                FreakyCommand(FreakyCommandType.FLASHLIGHT, enabled = true)
            else -> null
        }
    }

    private fun detectDnd(cleaned: String): FreakyCommand? {
        if (isStateQuestion(cleaned)) return null
        val hasDnd = Regex("""\b(do not disturb|dnd)\b""").containsMatchIn(cleaned)
        if (!hasDnd) return null
        val enabled = when {
            offPattern.containsMatchIn(cleaned) -> false
            onPattern.containsMatchIn(cleaned) -> true
            else -> return null
        }
        return FreakyCommand(FreakyCommandType.DND, enabled = enabled)
    }

    private fun detectDeviceToggle(cleaned: String): FreakyCommand? {
        if (cleaned.contains("settings") || cleaned.contains("setting")) return null

        val target = when {
            Regex("""\b(bluetooth|blue\s+tooth)\b""").containsMatchIn(cleaned) -> "bluetooth"
            Regex("""\b(wi-fi|wifi|wi\s+fi|wlan)\b""").containsMatchIn(cleaned) -> "wifi"
            Regex("""\b(mobile data|cellular data|cellular)\b""").containsMatchIn(cleaned) -> "mobile_data"
            Regex("""\b(airplane mode|flight mode|airplane)\b""").containsMatchIn(cleaned) -> "airplane_mode"
            Regex("""\b(hotspot|hot\s+spot|personal hotspot)\b""").containsMatchIn(cleaned) -> "hotspot"
            Regex("""\b(auto rotate|auto-rotate|screen rotation|rotation)\b""").containsMatchIn(cleaned) -> "auto_rotate"
            Regex("""\b(battery saver|power saving|power saver)\b""").containsMatchIn(cleaned) -> "battery_saver"
            Regex("""\b(dark mode|dark theme)\b""").containsMatchIn(cleaned) -> "dark_mode"
            Regex("""\b(extra\s*dim|reduce\s+bright\s+colors|dim\s+screen\s+more)\b""").containsMatchIn(cleaned) -> "extra_dim"
            Regex("""\b(location|gps)\b""").containsMatchIn(cleaned) -> "location"
            Regex("""\bnfc\b""").containsMatchIn(cleaned) -> "nfc"
            else -> return null
        }

        // "is bluetooth on or off" asks; it must never switch anything.
        if (Regex("""^(?:where|why|how|who|when)\b""").containsMatchIn(cleaned)) return null
        if (isStateQuestion(cleaned)) return FreakyCommand(FreakyCommandType.DEVICE_INFO, target = "state:$target")

        val enabled = when {
            offPattern.containsMatchIn(cleaned) || cleaned.contains("turn off") || cleaned.contains("switch off") -> false
            onPattern.containsMatchIn(cleaned) || cleaned.contains("turn on") || cleaned.contains("switch on") -> true
            else -> return null
        }

        return FreakyCommand(
            type = FreakyCommandType.DEVICE_TOGGLE,
            target = target,
            enabled = enabled
        )
    }

    /** A yes/no question about on or off, rather than "why is wifi slow" or "which wifi". */
    fun isPlainStateQuestion(text: String): Boolean =
        Regex("""\b(on|off|enabled|disabled|irukka|iruka|irukkaa)\b""").containsMatchIn(text.lowercase()) &&
            !Regex("""^\s*(?:why|how|which|what|when|where|who)\b""").containsMatchIn(text.lowercase())

    /**
     * "tell amma to turn off wifi", "remind me to turn on dnd", "search how to turn off the torch":
     * the words are for someone else, for later or for a search, so this phone must not change now.
     */
    internal fun isAboutSomethingElse(cleaned: String): Boolean =
        Regex("""^(?:send|text|message|msg|sms|whatsapp|email|mail|reply|tell|ask|inform|remind|search|google|write|type|note|draft|translate|say|don'?t|do not (?!disturb)|never)\b""")
            .containsMatchIn(cleaned) ||
            // Tamil "don't": "wifi off panna vendam", "call pannatha"
            Regex("""\b(?:vendam|vendaam|venda|pannatha|pannathe|pannadha|pannadhe|pannaathe|panna koodathu)\b""").containsMatchIn(cleaned) ||
            Regex("""\b(?:nu|endru|enru|appadinu)\s+(?:\w+\s+)?(?:sollu|solu|anuppu|anupu|message|msg|text)\b""").containsMatchIn(cleaned)

    internal fun isStateQuestion(cleaned: String): Boolean =
        Regex("""^(?:is|are|was|were|do(?! not disturb)|does|did|has|have|am|what|whats|what's|which|why|how|when|where|who|tell me (?:if|whether|why|how)|check (?:if|whether))\b""")
            .containsMatchIn(cleaned) ||
            Regex("""\b(?:on or off|off or on|or not)\b|\b(?:irukka|iruka|irukkaa)\b""").containsMatchIn(cleaned)

    private fun detectVolume(cleaned: String): FreakyCommand? {
        if (isStateQuestion(cleaned)) return null
        if (!cleaned.contains("volume") &&
            (!Regex("""^(mute|unmute)\b""").containsMatchIn(cleaned) ||
                Regex("""'s\b|\b(group|chat|notifications?|whatsapp|instagram|telegram|contact|conversation)\b""").containsMatchIn(cleaned))
        ) {
            return null
        }

        val stream = when {
            cleaned.contains("ring") || cleaned.contains("ringer") -> "ring"
            cleaned.contains("alarm") -> "alarm"
            cleaned.contains("notification") -> "notification"
            cleaned.contains("call") -> "call"
            else -> "media"
        }

        val percentMatch = Regex("""\b(\d{1,3})\s*%?\b""").find(cleaned)
        val pct = percentMatch?.groupValues?.get(1)?.toIntOrNull()
        if (pct != null && cleaned.contains("volume")) {
            return FreakyCommand(
                type = FreakyCommandType.VOLUME,
                target = stream,
                operation = "set",
                levelPercent = pct.coerceIn(0, 100)
            )
        }

        val operation = when {
            Regex("""\bunmute\b""").containsMatchIn(cleaned) -> "unmute"
            Regex("""\bmute\b""").containsMatchIn(cleaned) -> "mute"
            Regex("""\b(max|full|100)\b""").containsMatchIn(cleaned) -> "max"
            Regex("""\b(down|lower|decrease|reduce|kammi|kurai)\b""").containsMatchIn(cleaned) -> "down"
            Regex("""\b(up|raise|increase|louder|higher|ethi|kootu)\b""").containsMatchIn(cleaned) -> "up"
            else -> return null
        }

        return FreakyCommand(
            type = FreakyCommandType.VOLUME,
            target = stream,
            operation = operation
        )
    }

    private fun detectRingerMode(cleaned: String): FreakyCommand? {
        if (isStateQuestion(cleaned)) return null
        val quiet = when {
            // "phone silent", "silent mode", "put my phone on silent", "make it silent"
            Regex("""\bsilent mode\b|\bphone(?:a| ah)? silent\b|\b(?:on|to|in|into|from|off) silent\b|^(?:make|keep|put|set)\b.*\bsilent$""").containsMatchIn(cleaned) -> "silent"
            Regex("""\bvibrat(?:e|ion) mode\b|\b(?:on|to|in|into|from|off) vibrat(?:e|ion)\b|^(?:make|keep|put|set)\b.*\bvibrate$""").containsMatchIn(cleaned) -> "vibrate"
            Regex("""\b(ring mode|normal sound|sound on|normal mode)\b""").containsMatchIn(cleaned) -> "normal"
            else -> return null
        }
        // "silence the whatsapp group": one app or chat, not the whole phone.
        if (Regex("""\b(group|chat|notifications?|whatsapp|instagram|telegram|alarm|call from)\b""").containsMatchIn(cleaned)) return null
        val ends = quiet != "normal" &&
            Regex("""\b(turn off|switch off|off|disable|stop|exit|remove|end|out of|from)\b""").containsMatchIn(cleaned)
        return FreakyCommand(FreakyCommandType.RINGER_MODE, target = if (ends) "normal" else quiet)
    }

    private fun detectBrightness(cleaned: String): FreakyCommand? {
        if (isStateQuestion(cleaned)) return null
        if (!cleaned.contains("brightness")) return null

        if (cleaned.contains("auto") || cleaned.contains("adaptive")) {
            return FreakyCommand(FreakyCommandType.BRIGHTNESS, operation = "auto")
        }

        val percentMatch = Regex("""\b(\d{1,3})\s*%?\b""").find(cleaned)
        val pct = percentMatch?.groupValues?.get(1)?.toIntOrNull()
        if (pct != null) {
            return FreakyCommand(
                type = FreakyCommandType.BRIGHTNESS,
                operation = "set",
                levelPercent = pct.coerceIn(5, 100)
            )
        }

        val operation = when {
            Regex("""\b(max|full)\b""").containsMatchIn(cleaned) -> "max"
            Regex("""\b(min|minimum|lowest)\b""").containsMatchIn(cleaned) -> "min"
            Regex("""\b(down|lower|decrease|dim|reduce)\b""").containsMatchIn(cleaned) -> "down"
            Regex("""\b(up|raise|increase|brighter)\b""").containsMatchIn(cleaned) -> "up"
            else -> return null
        }
        return FreakyCommand(FreakyCommandType.BRIGHTNESS, operation = operation)
    }

    private fun detectMedia(cleaned: String): FreakyCommand? {
        val action = when {
            Regex("""\b(pause\s+(?:the\s+)?(?:music|song|video|media|playback)|pause music)\b""").containsMatchIn(cleaned) -> "pause"
            Regex("""\b(play\s+(?:the\s+)?(?:music|song|media)|resume\s+(?:music|playback))\b""").containsMatchIn(cleaned) -> "play"
            Regex("""\b(next\s+(?:song|track|music)|skip\s+(?:song|track))\b""").containsMatchIn(cleaned) -> "next"
            Regex("""\b(previous\s+(?:song|track|music)|prev\s+track)\b""").containsMatchIn(cleaned) -> "previous"
            Regex("""\b(stop\s+(?:the\s+)?(?:music|song|playback))\b""").containsMatchIn(cleaned) -> "stop"
            else -> return null
        }
        return FreakyCommand(FreakyCommandType.MEDIA, operation = action)
    }

    private fun detectGlobalAction(cleaned: String): FreakyCommand? {
        val action = when {
            Regex("""\b(take\s+(?:a\s+)?screenshot|screenshot)\b""").containsMatchIn(cleaned) -> "screenshot"
            Regex("""\b(go\s+home|home\s+screen)\b""").containsMatchIn(cleaned) -> "home"
            Regex("""\b(go\s+back|press\s+back)\b""").containsMatchIn(cleaned) -> "back"
            Regex("""\b(recent\s+apps|recents)\b""").containsMatchIn(cleaned) -> "recents"
            Regex("""\b(open\s+quick\s+settings|show\s+quick\s+settings|quick\s+settings)\b""").containsMatchIn(cleaned) -> "quick_settings"
            Regex("""\b(open\s+notifications|show\s+notifications|notification\s+panel|notification\s+shade)\b""").containsMatchIn(cleaned) -> "notifications"
            Regex("""\b(lock\s+(?:the\s+|my\s+)?(?:phone|screen))\b""").containsMatchIn(cleaned) -> "lock_screen"
            else -> return null
        }
        return FreakyCommand(FreakyCommandType.GLOBAL_ACTION, target = action)
    }

    private fun detectOpenSettings(cleaned: String): FreakyCommand? {
        if (cleaned.contains("notification history")) {
            return FreakyCommand(FreakyCommandType.OPEN_SETTINGS, target = "notification_history")
        }
        if (cleaned.contains("data usage")) {
            return FreakyCommand(FreakyCommandType.OPEN_SETTINGS, target = "data_usage")
        }
        if (!cleaned.contains("setting")) return null
        if (cleaned.contains(" and ") ||
            Regex("""\b(search|find|look\s+up|look\s+for|change|check|private\s+dns|refresh\s+rate)\b""")
                .containsMatchIn(cleaned)
        ) {
            return null
        }
        val target = when {
            cleaned.contains("bluetooth") -> "bluetooth"
            cleaned.contains("wifi") || cleaned.contains("wi-fi") -> "wifi"
            cleaned.contains("display") -> "display"
            cleaned.contains("extra dim") || cleaned.contains("reduce bright") -> "extra_dim"
            cleaned.contains("sound") || cleaned.contains("audio") -> "sound"
            cleaned.contains("battery") -> "battery"
            cleaned.contains("location") -> "location"
            cleaned.contains("nfc") -> "nfc"
            cleaned.contains("storage") -> "storage"
            cleaned.contains("security") || cleaned.contains("privacy") -> "security"
            cleaned.contains("app") -> "apps"
            else -> "general"
        }
        return FreakyCommand(FreakyCommandType.OPEN_SETTINGS, target = target)
    }

    /** "stop the 10 minute timer", "delete my 6 am alarm", "my alarm didn't ring": never sets a new one. */
    private fun isNotAskingToSet(cleaned: String): Boolean =
        isStateQuestion(cleaned) || (isAboutSomethingElse(cleaned) && !cleaned.startsWith("remind me")) ||
            Regex("""\b(cancel|delete|remove|clear|stop|off|disable|dismiss|snooze|pause|change|move|edit|reset|didn'?t|not|without|venam?a|vendam|vendaam)\b""")
                .containsMatchIn(cleaned)

    /** "1 hour 30 minutes", "1.5 hours", "half an hour" in seconds; null when no length is named. */
    internal fun secondsIn(text: String): Int? {
        val t = text.replace(Regex("""\bhalf an? hour\b"""), "30 minutes").replace(Regex("""\ban? (hour|minute)\b"""), "1 $1")
        if (Regex("""\b(half|quarter)\b""").containsMatchIn(t)) return null // "an hour and a half": the AI reads that
        var total = 0.0
        Regex("""(\d+(?:\.\d+)?)\s*-?\s*(h|m|s)(?:ours?|rs?|in(?:ute)?s?|ec(?:ond)?s?)\b""").findAll(t).forEach {
            total += it.groupValues[1].toDouble() * when (it.groupValues[2]) { "h" -> 3600; "m" -> 60; else -> 1 }
        }
        return total.toInt().takeIf { it > 0 && total < Int.MAX_VALUE }
    }

    private fun detectTimer(cleaned: String): FreakyCommand? {
        if (!cleaned.contains("timer") && !cleaned.contains("countdown")) return null
        if (isNotAskingToSet(cleaned)) return null
        val seconds = secondsIn(cleaned) ?: return null
        return FreakyCommand(type = FreakyCommandType.SET_TIMER, durationSeconds = seconds, message = "Freaky Timer")
    }

    private fun detectAlarm(cleaned: String): FreakyCommand? {
        if (!cleaned.contains("alarm") && !cleaned.contains("wake me")) return null
        if (isNotAskingToSet(cleaned)) return null
        val t = cleaned.replace(Regex("""\b([ap])\.?\s?m\b\.?"""), "$1m")
        // Dates, repeats and "10 minutes before 6" are for the AI; a guess would ring at the wrong time.
        if (Regex("""\b(half|quarter|past|before|earlier|early|every|daily|weekdays?|weekends?|(?:mon|tues|wednes|thurs|fri|satur|sun)days?|\d+(?:st|nd|rd|th)|(?:day after|next))\b""")
                .containsMatchIn(t)) return null
        // "wake me up in 20 minutes" is a length of time, not 8 pm.
        secondsIn(t)?.let { return FreakyCommand(type = FreakyCommandType.SET_TIMER, durationSeconds = it, message = "Freaky Alarm") }
        if (Regex("""\d\s*(?:nimish|nimidam|mani ?neram|days?|weeks?)""").containsMatchIn(t)) return null

        val match = Regex("""\b(\d{1,2})(?:(?:\s?[:.]\s?|\s)(\d{2}))?\s*(am|pm)?\b""").findAll(t).toList().singleOrNull() ?: return null
        val hour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        if (minute !in 0..59) return null
        fun says(words: String) = Regex("""\b(?:$words)\b""").containsMatchIn(t)
        val meridiem = match.groupValues[3].ifBlank {
            when {
                hour !in 1..12 -> ""
                says("morning|kaalai|kalai|kaalaila|kalaila|midnight") -> "am"
                says("evening|afternoon|noon|maalai|malai|saayangalam|sayangalam|madhiyam") -> "pm"
                says("night|tonight|iravu|rathiri|raathiri|nightu") -> if (hour in 6..11) "pm" else "am"
                else -> ""
            }
        }
        val hour24 = when {
            meridiem.isBlank() && hour in 0..23 -> hour
            meridiem == "pm" && hour in 13..23 -> hour
            meridiem.isBlank() || hour !in 1..12 -> return null
            else -> hour % 12 + if (meridiem == "pm") 12 else 0
        }
        return FreakyCommand(type = FreakyCommandType.SET_ALARM, hour = hour24, minute = minute, message = "Freaky Alarm")
    }

    /** "open messages and tell me a summary of unread messages", "summarise my unread whatsapp chats" */
    private fun detectUnreadInApp(cleaned: String): FreakyCommand? {
        val app = Regex("""\b(whats\s*app|google\s+messages|messages|message\s+app|sms|telegram|instagram|signal)\b""")
            .find(cleaned)?.groupValues?.get(1) ?: return null
        val unread = Regex("""\b(unread|new|latest|recent)\b""").containsMatchIn(cleaned)
        val ask = Regex("""\b(summary|summari[sz]e|summarise|read|tell|check|what|who|any)\b""").containsMatchIn(cleaned)
        if (!unread || !ask) return null
        // Plain "read my unread messages" stays the quick background notification read;
        // only an explicit app ("open messages", "messages app", "Google Messages") opens it.
        if (app == "messages" && !Regex("""\b(open|app|google)\b""").containsMatchIn(cleaned)) return null
        val normalized = when {
            app.startsWith("whats") -> "whatsapp"
            app == "sms" || app.contains("message") -> "messages"
            else -> app
        }
        return FreakyCommand(type = FreakyCommandType.READ_APP_UNREAD, appName = normalized, reply = "Checking your unread chats.")
    }

    private fun detectScreenRecord(cleaned: String): FreakyCommand? {
        val mentions = Regex("""\b(screen\s*record(?:ing|er)?|record\s+(?:my\s+|the\s+)?screen)\b""").containsMatchIn(cleaned)
        if (!mentions) return null
        val stop = Regex("""\b(stop|end|finish|turn\s+off|off)\b""").containsMatchIn(cleaned)
        return FreakyCommand(
            type = FreakyCommandType.SCREEN_RECORD,
            enabled = !stop,
            reply = if (stop) "Stopping screen recording." else "Starting screen recording."
        )
    }

    private fun detectWhatsAppSelf(cleaned: String): FreakyCommand? {
        val selfWords = """(?:my\s+(?:own\s+)?(?:account|acc|chat|number|profile|self\s*chat)|myself|my\s+self|me\s+chat|own\s+chat|self\s*chat|saved\s+messages)"""
        val patterns = listOf(
            Regex("""^(?:open\s+|go\s+to\s+|show\s+(?:me\s+)?)?$selfWords\s+(?:in|on)\s+whats\s*app$"""),
            Regex("""^(?:open\s+)?whats\s*app\s+$selfWords$"""),
            Regex("""^(?:open\s+)?my\s+whats\s*app\s+(?:account|acc|chat|self\s*chat)$""")
        )
        return if (patterns.any { it.matches(cleaned) }) {
            FreakyCommand(
                type = FreakyCommandType.WHATSAPP_SELF,
                appName = "whatsapp",
                reply = "Opening your own chat in WhatsApp."
            )
        } else {
            null
        }
    }

    private fun detectCall(cleaned: String): FreakyCommand? {
        val numberMatch = Regex("""^(?:call|dial|ring)\s+(?:to\s+)?([+\d][\d\s-]{2,})$""").find(cleaned)
        if (numberMatch != null) {
            val digits = numberMatch.groupValues[1].replace(Regex("""[\s-]"""), "")
            if (digits.length >= 3) {
                return FreakyCommand(type = FreakyCommandType.CALL, phoneNumber = digits)
            }
        }
        val nameMatch = Regex(
            """^(?:(?:make|give|place)\s+a\s+(?:phone\s+)?call\s+to|call|dial|phone)\s+(?:to\s+)?([a-z][a-z\s.]{1,30}?)(?:\s+(?:now|right\s+now|please))?$"""
        ).find(cleaned)
            ?: Regex("""^([a-z][a-z\s.]{1,30}?)\s*(?:ku|kku|ukku)\s+call(?:\s+pannu|\s+podu)?$""").find(cleaned)
            ?: return null
        val contact = nameMatch.groupValues[1].trim().trimEnd('.')
        if (contact in setOf("me", "it", "this", "that", "back", "him", "her", "them")) return null
        return FreakyCommand(type = FreakyCommandType.CALL, contactQuery = contact)
    }

    private fun detectSms(cleaned: String): FreakyCommand? {
        val match = Regex("""^(?:send\s+)?(?:sms|text|message)\s+(?:to\s+)?([+\d][\d\s-]{2,})(?:\s+(?:saying|that|:)?\s*(.+))?$""")
            .find(cleaned) ?: return null
        val digits = match.groupValues[1].replace(Regex("""[\s-]"""), "")
        if (digits.length < 3) return null
        val body = match.groupValues[2].trim()
        return FreakyCommand(type = FreakyCommandType.SMS, phoneNumber = digits, message = body)
    }

    /** "private dns" is something to search for; "how much ram my phone has" is a question to answer. */
    private fun settingsGoal(query: String): String =
        if (Regex("""^(?:how|what|whats|which|when|where|who|whether|if|out)\b|\bmy (?:phone|mobile|device)\b""").containsMatchIn(query)) {
            "In Android Settings, find the answer to this and tell it to the user: ${query.removePrefix("out ")}"
        } else {
            "Open Android Settings, tap 'Search settings', type '$query', and open the best matching result."
        }

    private fun detectSettingsSearch(cleaned: String): FreakyCommand? {
        // "check for system update(s)" must actually check, not just open Settings.
        if (Regex("""\b(check|look|see|any|is\s+there)\b.*\b(system|software|os|android)\s+updates?\b""").containsMatchIn(cleaned)) {
            return FreakyCommand(
                type = FreakyCommandType.SYSTEM_UPDATE_CHECK,
                message = "Check for system updates: open Settings, open System update, and tell the user whether an update is available."
            )
        }
        if (!cleaned.contains("setting")) return null
        val inSettings = Regex(
            """^(?:search(?:\s+for)?|find|look\s+(?:up|for))\s+(.+?)\s+(?:in|inside|on)\s+settings?$"""
        ).find(cleaned)
        if (inSettings != null) {
            val query = inSettings.groupValues[1].trim()
            if (query.isNotBlank()) {
                return FreakyCommand(
                    type = FreakyCommandType.UI_TASK,
                    appName = "settings",
                    message = settingsGoal(query)
                )
            }
        }
        val openAndSearch = Regex(
            """^(?:open|go\s+to)\s+settings?\s+(?:and\s+)?(?:search(?:\s+for)?|find)\s+(.+)$"""
        ).find(cleaned)
        if (openAndSearch != null) {
            val query = openAndSearch.groupValues[1].trim()
            if (query.isNotBlank()) {
                return FreakyCommand(
                    type = FreakyCommandType.UI_TASK,
                    appName = "settings",
                    message = settingsGoal(query)
                )
            }
        }
        return null
    }

    private fun detectYouTubeSearch(cleaned: String): FreakyCommand? {
        if (!cleaned.contains("youtube")) return null
        // "... then open the first video" is more than a search; let the AI do every part.
        if (Regex("""\bthen\b|\band\s+(?:open|play|tap|click|watch|like|subscribe|share|tell|read|show|start)\b""")
                .containsMatchIn(cleaned.replace(Regex("""^(?:open|launch)\s+youtube\s+and\s+(?:play|open|watch)\b"""), ""))
        ) {
            return null
        }
        if (cleaned.contains("website") || Regex("""\bin\s+(brave|chrome|firefox|opera|edge|browser)\b""").containsMatchIn(cleaned)) {
            return null
        }

        val inYoutube = Regex("""^(?:open|play|search(?:\s+for)?|find|watch)\s+(.+?)\s+(?:in|on)\s+youtube$""")
            .find(cleaned)
        if (inYoutube != null) {
            val query = inYoutube.groupValues[1].trim()
            if (query.isNotBlank()) {
                return FreakyCommand(FreakyCommandType.YOUTUBE_SEARCH, message = query)
            }
        }

        val openAndSearch = Regex("""^(?:open|launch)\s+youtube\s+(?:and\s+)?(?:search(?:\s+for)?|play|find)\s+(.+)$""")
            .find(cleaned)
        if (openAndSearch != null) {
            val query = openAndSearch.groupValues[1].trim()
            if (query.isNotBlank()) {
                return FreakyCommand(FreakyCommandType.YOUTUBE_SEARCH, message = query)
            }
        }
        return null
    }

    private fun detectQrScanner(cleaned: String): FreakyCommand? {
        if (Regex("""\b(qr\s*scanner|qr\s*code|scan\s*code|scan\s*qr|barcode\s*scanner|scanner)\b""")
                .containsMatchIn(cleaned)
        ) {
            return FreakyCommand(FreakyCommandType.QR_SCANNER)
        }
        return null
    }

    private fun detectWifiInfo(cleaned: String): FreakyCommand? {
        if (Regex("""\b(which|what)\s+wi-?fi\b|\bconnected\s+wi-?fi\b|\bwi-?fi\s+name\b|\bwi-?fi\s+is\s+connect""")
                .containsMatchIn(cleaned)
        ) {
            return FreakyCommand(FreakyCommandType.WIFI_INFO)
        }
        return null
    }

    private fun detectNotificationCommands(cleaned: String): FreakyCommand? {
        val replyMatch = Regex(
            """^(?:reply|respond)\s+(?:to\s+)?(?:the\s+)?(?:(?:last|latest|recent)\s+)?(?:message\s+(?:from|on)\s+|on\s+)?([a-z0-9._\s]{1,30}?)\s+(?:saying|with|that|:)\s*(.+)$"""
        ).find(cleaned)
        if (replyMatch != null) {
            val target = replyMatch.groupValues[1].trim()
            val body = replyMatch.groupValues[2].trim()
            if (body.isNotBlank()) {
                return FreakyCommand(
                    type = FreakyCommandType.REPLY_NOTIFICATION,
                    target = target,
                    message = body
                )
            }
        }
        val bareReply = Regex("""^(?:reply|respond)\s+(?:saying|with|that|:)\s*(.+)$""").find(cleaned)
        if (bareReply != null) {
            val body = bareReply.groupValues[1].trim()
            if (body.isNotBlank()) {
                return FreakyCommand(
                    type = FreakyCommandType.REPLY_NOTIFICATION,
                    target = "",
                    message = body
                )
            }
        }
        val readMatch = Regex(
            """^(?:read|check|show|any|what(?:'s| are))\s+(?:(?:my|all|the)\s+)?(?:(?:unread|new|recent|latest)\s+)?(?:([a-z0-9]+)\s+)?(?:messages?|notifications?)(?:\s+(?:from|on|in)\s+([a-z0-9\s]{1,25}))?$"""
        ).find(cleaned)
        if (readMatch != null) {
            val rawPreFilter = readMatch.groupValues[1].trim()
            val preFilter = if (rawPreFilter in setOf("my", "all", "the", "unread", "new", "recent", "latest")) "" else rawPreFilter
            val filter = readMatch.groupValues[2].trim().ifBlank { preFilter }
            return FreakyCommand(
                type = FreakyCommandType.READ_NOTIFICATIONS,
                target = filter
            )
        }
        return null
    }

    private fun detectWakeWordCommands(cleaned: String): FreakyCommand? {
        if (Regex("""^(?:wake\s+up|are\s+you\s+awake)$""").containsMatchIn(cleaned)) {
            return FreakyCommand(
                type = FreakyCommandType.CHAT,
                reply = "I'm awake and ready. What can I help you with?"
            )
        }
        if (Regex("""\b(?:wake\s*word|hey\s+freaky\s+listener|hotword|always\s+listen(?:ing)?)\b""")
                .containsMatchIn(cleaned)
        ) {
            return when {
                offPattern.containsMatchIn(cleaned) ->
                    FreakyCommand(FreakyCommandType.WAKE_WORD, enabled = false)
                onPattern.containsMatchIn(cleaned) ->
                    FreakyCommand(FreakyCommandType.WAKE_WORD, enabled = true)
                else -> null
            }
        }
        return null
    }

    private fun detectMediaCount(cleaned: String): FreakyCommand? {
        if (Regex("""\bhow\s+many\s+(?:images|photos|pictures|pics)\b""").containsMatchIn(cleaned)) {
            return FreakyCommand(FreakyCommandType.MEDIA_COUNT)
        }
        return null
    }

    private fun detectWebSearch(cleaned: String): FreakyCommand? {
        val searchMatch = Regex("""^(?:google|search\s+google\s+for|search\s+(?:the\s+)?web\s+for|search\s+for)\s+(.+)$""")
            .find(cleaned)
        if (searchMatch != null) {
            val q = searchMatch.groupValues[1].trim()
            if (q.isNotBlank()) {
                return FreakyCommand(type = FreakyCommandType.WEB_SEARCH, target = q)
            }
        }
        return null
    }

    /**
     * Captures workflow lessons the user teaches Freaky, e.g.:
     * "in playstore, the search will open when you click search twice"
     * "remember how to search in play store: tap search twice"
     */
    private fun detectLearnedProcedure(cleaned: String): FreakyCommand? {
        val explicit = Regex(
            """^(?:remember\s+how\s+to|learn(?:\s+that)?|teach(?:\s+you)?|next\s+time(?:\s+you)?)\s+(.+)$"""
        ).find(cleaned)
        if (explicit != null) {
            val rest = explicit.groupValues[1].trim().trimStart(':', ',', ' ')
            if (rest.length in 6..240) {
                val topic = inferProcedureTopic(rest)
                return FreakyCommand(
                    type = FreakyCommandType.LEARN_PROCEDURE,
                    target = topic,
                    message = rest
                )
            }
        }

        val hasTeachingCue = Regex(
            """\b(?:will\s+open\s+when\s+(?:you|u)|when\s+(?:you|u)\s+(?:click|tap|press)|you\s+have\s+to\s+(?:click|tap|press)|click\s+.+\s+twice|tap\s+.+\s+twice)\b"""
        ).containsMatchIn(cleaned)
        if (hasTeachingCue && cleaned.length <= 260) {
            val topic = inferProcedureTopic(cleaned)
            return FreakyCommand(
                type = FreakyCommandType.LEARN_PROCEDURE,
                target = topic,
                message = cleaned
            )
        }
        return null
    }

    private fun inferProcedureTopic(text: String): String {
        val inMatch = Regex("""\b(?:in|on|for)\s+([a-z0-9][a-z0-9\s]{1,22}?)(?:,|:|\bto\b|\bthe\b|\byou\b|\bwhen\b|\bwill\b|$)""")
            .find(text)
        val candidate = inMatch?.groupValues?.get(1)?.trim().orEmpty()
        return if (candidate.isNotBlank() && candidate !in setOf("the", "future", "mind")) {
            candidate
        } else {
            "app workflow"
        }
    }

    /** "my name is robinson", "change my name to Alex", "remember that my office wifi is HomeNet", "i live in coimbatore" */
    private fun detectMemorySave(cleaned: String): FreakyCommand? {
        Regex("""^(?:please\s+)?(?:change|update|set)\s+my\s+([a-z][a-z\s]{1,28}?)\s+(?:to|as|is)\s+(.+)$""")
            .find(cleaned)?.let {
                return memorySave(it.groupValues[1], it.groupValues[2])
            }
        Regex("""^(?:you\s+can\s+)?call\s+me\s+([a-z][a-z\s]{1,28})$""")
            .find(cleaned)?.takeUnless {
                // "call me maybe song", "call me back later": not a name.
                Regex("""\b(song|maybe|back|later|at|when|if|on|in|tomorrow|tonight|now|again|soon|after|before|from|once|using|via|please)\b""").containsMatchIn(it.groupValues[1])
            }?.let {
                return memorySave("name", it.groupValues[1])
            }
        Regex("""^(?:please\s+)?remember\s+(?:that\s+)?my\s+([a-z][a-z\s]{1,28}?)\s+(?:is|are)\s+(.+)$""")
            .find(cleaned)?.let {
                return memorySave(it.groupValues[1], it.groupValues[2])
            }
        Regex("""^my\s+([a-z][a-z\s]{1,28}?)\s+(?:is|are)\s+(.+)$""")
            .find(cleaned)?.let {
                return memorySave(it.groupValues[1], it.groupValues[2])
            }
        Regex("""^i\s+(?:am|m)\s+(?:called\s+)?([a-z][a-z\s]{1,28})$""")
            .find(cleaned)?.takeIf { m ->
                // "i am tired", "i am going home" describe a moment, not a name.
                val words = m.groupValues[1].trim().split(' ')
                words.size <= 3 && words.none { it in notNames || (it.length > 5 && it.endsWith("ing")) }
            }?.let {
                return memorySave("name", it.groupValues[1])
            }
        Regex("""^i\s+live\s+in\s+(.+)$""")
            .find(cleaned)?.let {
                return memorySave("city", it.groupValues[1])
            }
        Regex("""^(?:please\s+)?remember\s+(?:that\s+)?(.+?)\s+(?:is|are)\s+(.+)$""")
            .find(cleaned)?.let {
                return memorySave(it.groupValues[1], it.groupValues[2])
            }
        return null
    }

    private val notNames = setOf(
        "a", "an", "the", "at", "in", "on", "not", "so", "very", "too", "here", "there", "back", "home", "late", "ready",
        "tired", "bored", "hungry", "thirsty", "sad", "happy", "sick", "ill", "fine", "good", "ok", "okay", "great",
        "busy", "free", "angry", "lonely", "sleepy", "cold", "hot", "lost", "sorry", "sure", "done", "going", "from",
        "your", "you", "scared", "stressed", "confused", "new", "alone", "awake", "asleep", "afraid", "worried"
    )

    /** "forget my favourite colour", "forget that my car is a swift", "forget my name" */
    internal fun detectMemoryForget(cleaned: String): FreakyCommand? {
        val m = Regex("""^(?:forget|don't remember|stop remembering)\s+(?:that\s+)?(?:about\s+)?my\s+([a-z][a-z\s]{1,40}?)(?:\s+(?:is|are)\s+.+)?$""")
            .find(cleaned.trimEnd('.')) ?: return null
        return FreakyCommand(FreakyCommandType.MEMORY_FORGET, target = m.groupValues[1].trim())
    }

    /** Battery, free storage, Android version and phone model are read from the phone itself. */
    internal fun detectDeviceInfo(cleaned: String): FreakyCommand? {
        val t = cleaned.trimEnd('.')
        fun info(what: String) = FreakyCommand(FreakyCommandType.DEVICE_INFO, target = what)
        // Asked on its own or as "open settings and find how much RAM I have": no need to open anything.
        if (Regex("""\b(?:how much|what(?:'?s| is)?|evlo|evvalavu|evalo)\b.*\bram\b|\bram\s+(?:size|evlo|evvalavu|evalo)\b""").containsMatchIn(t) &&
            Regex("""\b(?:my|this|the)\s+(?:phone|mobile|device)|\b(?:do )?i have\b|\bphone\s*(?:la|le|oda)?\b""").containsMatchIn(t) &&
            !Regex("""\b(free|used|using|usage|clear|clean|boost|need|buy|better|best|good|enough)\b""").containsMatchIn(t)) return info("ram")
        if (Regex("""\b(open|go to|turn|switch|set|enable|disable|saver|change|usage|health)\b""").containsMatchIn(t)) return null
        val asks = Regex("""^(?:what|whats|what's|how|tell me|check|show|is|which|do i|battery|my battery|storage)\b|\b(?:evlo|evvalavu|evalo|iruku|irukku|enna)\b""")
            .containsMatchIn(t)
        if (!asks) return null
        return when {
            Regex("""\bbattery\b""").containsMatchIn(t) &&
                (t in setOf("battery", "my battery") ||
                    Regex("""\b(level|percent|percentage|left|remaining|much|status|charge|charging|evlo|evvalavu|evalo)\b|^(?:what|whats|what's)\s+(?:is\s+)?(?:my|the)\s+battery$""").containsMatchIn(t)) -> info("battery")
            Regex("""\b(?:my|the) next alarm\b""").containsMatchIn(t) -> info("alarm")
            Regex("""\b(is (?:my|the) phone charging)\b""").containsMatchIn(t) -> info("battery")
            Regex("""\bstorage\b|\bfree space\b""").containsMatchIn(t) &&
                Regex("""\b(left|free|much|remaining|available|evlo|evvalavu|evalo)\b""").containsMatchIn(t) -> info("storage")
            Regex("""\b(?:my|this|the)\s+(?:phone'?s?\s+)?android version\b|\bandroid version\b.*\b(?:my|this)\b|\bwhich android version\b""").containsMatchIn(t) -> info("android")
            Regex("""^(?:what(?:'?s| is)?|which)\s+(?:is\s+)?(?:my|this)\s+phone(?:\s+(?:model|name)|\s+is\s+this)?$|^(?:what|which)\s+phone\s+is\s+this$""").containsMatchIn(t) -> info("model")
            else -> null
        }
    }

    /** "what is my name", "who am i", "do you remember my name" */
    private fun detectMemoryRecall(cleaned: String): FreakyCommand? {
        if (Regex("""^who\s+am\s+i$""").containsMatchIn(cleaned)) {
            return FreakyCommand(FreakyCommandType.MEMORY_RECALL, target = "name")
        }
        Regex("""^(?:what(?:'?s| is|s)|tell me)\s+(?:do you remember about\s+)?my\s+([a-z][a-z\s]{1,28}?)\??$""")
            .find(cleaned)?.let {
                return FreakyCommand(FreakyCommandType.MEMORY_RECALL, target = it.groupValues[1].trim())
            }
        Regex("""^do\s+you\s+(?:remember|know)\s+my\s+([a-z][a-z\s]{1,28}?)\??$""")
            .find(cleaned)?.let {
                return FreakyCommand(FreakyCommandType.MEMORY_RECALL, target = it.groupValues[1].trim())
            }
        if (Regex("""^what\s+(?:do\s+you\s+)?(?:remember|know)\s+about\s+me$""").containsMatchIn(cleaned)) {
            return FreakyCommand(FreakyCommandType.MEMORY_RECALL, target = "")
        }
        return null
    }

    private fun memorySave(rawKey: String, rawValue: String): FreakyCommand? {
        val key = rawKey.trim().trim('?', '.', ',')
        val value = rawValue.trim().trim('?', '.', ',')
        if (key.isBlank() || value.isBlank() || value.length > 160) return null
        return FreakyCommand(FreakyCommandType.MEMORY_SAVE, target = key, message = value)
    }

    /**
     * A bare factual question ("who is cm of tamilnadu"). Routed to grounded search
     * rather than the model's own memory, which is always some months stale.
     */
    private fun detectFactLookup(cleaned: String): FreakyCommand? {
        // Harder maths needs thinking, not a web search.
        if (Regex("""\d\s*(?:%|percent|squared|cubed|[x*×÷/+^-]\s*\d)|\b(?:square root|cube root|factorial|divided by|multiplied by)\b""").containsMatchIn(cleaned) &&
            !Regex("""\d{1,2}[/-]\d{1,2}[/-]\d{2,4}|\b24/7\b|\b9/11\b""").containsMatchIn(cleaned)
        ) return null
        // Questions about Freaky itself, or about the user, are not web lookups.
        if (Regex("""\b(your|yours|ur|you|yourself|freaky|my|me|i)\b""").containsMatchIn(cleaned)) {
            return null
        }
        if (Regex("""^(?:current|latest|today'?s)\s+(?:news|score|scores|weather|price|rate|president|prime minister|chief minister|cm|pm|ceo)\b""")
                .containsMatchIn(cleaned)
        ) {
            return FreakyCommand(FreakyCommandType.WEB_ANSWER, target = cleaned)
        }
        if (!Regex("""^(?:who|what|whats|what's|when|where|which)\b""").containsMatchIn(cleaned)) {
            return null
        }
        if (!Regex("""^(?:who|what|whats|what's|when|where|which)\s+(?:is|are|was|were|has|does|did)\b|^what'?s\b""")
                .containsMatchIn(cleaned)
        ) {
            return null
        }
        val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size < 3) return null
        return FreakyCommand(FreakyCommandType.WEB_ANSWER, target = cleaned)
    }

    private fun unknown(): FreakyCommand = FreakyCommand(type = FreakyCommandType.UNKNOWN)
}
