package com.troit.assistant

enum class TroitCommandType {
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
    EMAIL,
    CALENDAR_EVENT,
    TAKE_PHOTO,
    MEDIA_COUNT,
    CALL,
    SMS,
    UI_TASK,
    CHAT,
    UNKNOWN
}

data class TroitCommand(
    val type: TroitCommandType,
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
    val location: String = ""
)

object TroitCommandHandler {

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
        "hey troit",
        "hi troit",
        "hello troit",
        "troit"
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

    fun detectCommand(input: String): TroitCommand {
        val cleaned = stripWakeAndPolite(input)
        if (cleaned.isBlank()) {
            return unknown()
        }

        // Things the user teaches Troit, and asking them back, resolve on-device.
        detectMemorySave(cleaned)?.let { return it }
        detectMemoryRecall(cleaned)?.let { return it }

        // Fast direct YouTube app search (handles both "song in youtube" and "open youtube and search ...")
        detectYouTubeSearch(cleaned)?.let { return it }

        // Compound multi-step prompts (e.g. "open whatsapp and turn off read receipts")
        // skip local single-intent shortcuts so Gemini can route them as UI_TASK or rich intents.
        if (looksLikeMultiStepPrompt(cleaned)) {
            return unknown()
        }

        // 1. Direct deterministic system & device controls
        detectFlashlight(cleaned)?.let { return it }
        detectQrScanner(cleaned)?.let { return it }
        detectWifiInfo(cleaned)?.let { return it }
        detectDnd(cleaned)?.let { return it }
        detectDeviceToggle(cleaned)?.let { return it }
        detectVolume(cleaned)?.let { return it }
        detectRingerMode(cleaned)?.let { return it }
        detectBrightness(cleaned)?.let { return it }
        detectMedia(cleaned)?.let { return it }
        detectGlobalAction(cleaned)?.let { return it }
        detectOpenSettings(cleaned)?.let { return it }
        detectTimer(cleaned)?.let { return it }
        detectAlarm(cleaned)?.let { return it }
        detectCall(cleaned)?.let { return it }
        detectSms(cleaned)?.let { return it }
        detectMediaCount(cleaned)?.let { return it }
        detectWebSearch(cleaned)?.let { return it }

        // 2. App opening commands (English + Tanglish)
        val openApp = detectOpenApp(cleaned)
        if (openApp.type != TroitCommandType.UNKNOWN) return openApp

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
            Regex("""\bin\s+(brave|chrome|firefox|opera|edge|safari|youtube|whatsapp|instagram|telegram|spotify)\b""")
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

    private fun detectOpenApp(cleaned: String): TroitCommand {
        val noDots = cleaned.replace(Regex("[.,]+"), " ").replace(Regex("\\s+"), " ").trim()
        if (appRequestPhrases.any { phrase ->
                Regex("""\b${Regex.escape(phrase)}\b""").containsMatchIn(noDots)
            }
        ) {
            return TroitCommand(type = TroitCommandType.OPEN_APP, appName = noDots)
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

        return TroitCommand(type = TroitCommandType.OPEN_APP, appName = command)
    }

    private fun detectFlashlight(cleaned: String): TroitCommand? {
        val hasTorchWord = Regex("""\b(flashlight|torch|flash light)\b""").containsMatchIn(cleaned)
        if (!hasTorchWord) return null

        return when {
            offPattern.containsMatchIn(cleaned) || cleaned.contains("aana") || cleaned.contains("podathe") ->
                TroitCommand(TroitCommandType.FLASHLIGHT, enabled = false)
            onPattern.containsMatchIn(cleaned) ->
                TroitCommand(TroitCommandType.FLASHLIGHT, enabled = true)
            else -> null
        }
    }

    private fun detectDnd(cleaned: String): TroitCommand? {
        val hasDnd = Regex("""\b(do not disturb|dnd)\b""").containsMatchIn(cleaned)
        if (!hasDnd) return null
        val enabled = when {
            offPattern.containsMatchIn(cleaned) -> false
            onPattern.containsMatchIn(cleaned) -> true
            else -> return null
        }
        return TroitCommand(TroitCommandType.DND, enabled = enabled)
    }

    private fun detectDeviceToggle(cleaned: String): TroitCommand? {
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
            Regex("""\b(location|gps)\b""").containsMatchIn(cleaned) -> "location"
            Regex("""\bnfc\b""").containsMatchIn(cleaned) -> "nfc"
            else -> return null
        }

        val enabled = when {
            offPattern.containsMatchIn(cleaned) || cleaned.contains("turn off") || cleaned.contains("switch off") -> false
            onPattern.containsMatchIn(cleaned) || cleaned.contains("turn on") || cleaned.contains("switch on") -> true
            else -> return null
        }

        return TroitCommand(
            type = TroitCommandType.DEVICE_TOGGLE,
            target = target,
            enabled = enabled
        )
    }

    private fun detectVolume(cleaned: String): TroitCommand? {
        if (!cleaned.contains("volume") &&
            !Regex("""^(mute|unmute)\b""").containsMatchIn(cleaned)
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
            return TroitCommand(
                type = TroitCommandType.VOLUME,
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

        return TroitCommand(
            type = TroitCommandType.VOLUME,
            target = stream,
            operation = operation
        )
    }

    private fun detectRingerMode(cleaned: String): TroitCommand? {
        return when {
            Regex("""\b(silent mode|phone silent|put phone on silent|set to silent)\b""").containsMatchIn(cleaned) ->
                TroitCommand(TroitCommandType.RINGER_MODE, target = "silent")
            Regex("""\b(vibrate mode|vibration mode|put phone on vibrate)\b""").containsMatchIn(cleaned) ->
                TroitCommand(TroitCommandType.RINGER_MODE, target = "vibrate")
            Regex("""\b(ring mode|normal sound|sound on)\b""").containsMatchIn(cleaned) ->
                TroitCommand(TroitCommandType.RINGER_MODE, target = "normal")
            else -> null
        }
    }

    private fun detectBrightness(cleaned: String): TroitCommand? {
        if (!cleaned.contains("brightness")) return null

        if (cleaned.contains("auto") || cleaned.contains("adaptive")) {
            return TroitCommand(TroitCommandType.BRIGHTNESS, operation = "auto")
        }

        val percentMatch = Regex("""\b(\d{1,3})\s*%?\b""").find(cleaned)
        val pct = percentMatch?.groupValues?.get(1)?.toIntOrNull()
        if (pct != null) {
            return TroitCommand(
                type = TroitCommandType.BRIGHTNESS,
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
        return TroitCommand(TroitCommandType.BRIGHTNESS, operation = operation)
    }

    private fun detectMedia(cleaned: String): TroitCommand? {
        val action = when {
            Regex("""\b(pause\s+(?:the\s+)?(?:music|song|video|media|playback)|pause music)\b""").containsMatchIn(cleaned) -> "pause"
            Regex("""\b(play\s+(?:the\s+)?(?:music|song|media)|resume\s+(?:music|playback))\b""").containsMatchIn(cleaned) -> "play"
            Regex("""\b(next\s+(?:song|track|music)|skip\s+(?:song|track))\b""").containsMatchIn(cleaned) -> "next"
            Regex("""\b(previous\s+(?:song|track|music)|prev\s+track)\b""").containsMatchIn(cleaned) -> "previous"
            Regex("""\b(stop\s+(?:the\s+)?(?:music|song|playback))\b""").containsMatchIn(cleaned) -> "stop"
            else -> return null
        }
        return TroitCommand(TroitCommandType.MEDIA, operation = action)
    }

    private fun detectGlobalAction(cleaned: String): TroitCommand? {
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
        return TroitCommand(TroitCommandType.GLOBAL_ACTION, target = action)
    }

    private fun detectOpenSettings(cleaned: String): TroitCommand? {
        if (cleaned.contains("notification history")) {
            return TroitCommand(TroitCommandType.OPEN_SETTINGS, target = "notification_history")
        }
        if (cleaned.contains("data usage")) {
            return TroitCommand(TroitCommandType.OPEN_SETTINGS, target = "data_usage")
        }
        if (!cleaned.contains("setting")) return null
        val target = when {
            cleaned.contains("bluetooth") -> "bluetooth"
            cleaned.contains("wifi") || cleaned.contains("wi-fi") -> "wifi"
            cleaned.contains("display") -> "display"
            cleaned.contains("sound") || cleaned.contains("audio") -> "sound"
            cleaned.contains("battery") -> "battery"
            cleaned.contains("location") -> "location"
            cleaned.contains("nfc") -> "nfc"
            cleaned.contains("accessibility") -> "accessibility"
            cleaned.contains("storage") -> "storage"
            cleaned.contains("security") || cleaned.contains("privacy") -> "security"
            cleaned.contains("app") -> "apps"
            else -> "general"
        }
        return TroitCommand(TroitCommandType.OPEN_SETTINGS, target = target)
    }

    private fun detectTimer(cleaned: String): TroitCommand? {
        if (!cleaned.contains("timer") && !cleaned.contains("countdown")) return null

        val match = Regex("""(\d+)\s*(hours?|hrs?|hr|minutes?|mins?|min|seconds?|secs?|sec)\b""")
            .find(cleaned) ?: return null
        val amount = match.groupValues[1].toIntOrNull() ?: return null
        if (amount <= 0) return null

        val unit = match.groupValues[2]
        val seconds = when {
            unit.startsWith("h") -> amount * 3600
            unit.startsWith("m") -> amount * 60
            else -> amount
        }
        return TroitCommand(
            type = TroitCommandType.SET_TIMER,
            durationSeconds = seconds,
            message = "Troit Timer"
        )
    }

    private fun detectAlarm(cleaned: String): TroitCommand? {
        if (!cleaned.contains("alarm") && !cleaned.contains("wake me")) return null

        val match = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""").find(cleaned) ?: return null
        val rawHour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        val meridiem = match.groupValues[3]

        if (minute !in 0..59) return null
        val hour24 = when {
            meridiem == "pm" && rawHour in 1..11 -> rawHour + 12
            meridiem == "am" && rawHour == 12 -> 0
            meridiem.isBlank() && rawHour in 0..23 -> rawHour
            meridiem.isNotBlank() && rawHour in 1..12 -> rawHour
            else -> return null
        }

        return TroitCommand(
            type = TroitCommandType.SET_ALARM,
            hour = hour24,
            minute = minute,
            message = "Troit Alarm"
        )
    }

    private fun detectCall(cleaned: String): TroitCommand? {
        val numberMatch = Regex("""^(?:call|dial|ring)\s+([+\d][\d\s-]{2,})$""").find(cleaned)
        if (numberMatch != null) {
            val digits = numberMatch.groupValues[1].replace(Regex("""[\s-]"""), "")
            if (digits.length >= 3) {
                return TroitCommand(type = TroitCommandType.CALL, phoneNumber = digits)
            }
        }
        val nameMatch = Regex("""^(?:call|dial)\s+([a-z][a-z\s]{1,30})$""").find(cleaned) ?: return null
        val contact = nameMatch.groupValues[1].trim()
        if (contact in setOf("me", "it", "this", "that", "back")) return null
        return TroitCommand(type = TroitCommandType.CALL, contactQuery = contact)
    }

    private fun detectSms(cleaned: String): TroitCommand? {
        val match = Regex("""^(?:send\s+)?(?:sms|text|message)\s+(?:to\s+)?([+\d][\d\s-]{2,})(?:\s+(?:saying|that|:)?\s*(.+))?$""")
            .find(cleaned) ?: return null
        val digits = match.groupValues[1].replace(Regex("""[\s-]"""), "")
        if (digits.length < 3) return null
        val body = match.groupValues[2].trim()
        return TroitCommand(type = TroitCommandType.SMS, phoneNumber = digits, message = body)
    }

    private fun detectYouTubeSearch(cleaned: String): TroitCommand? {
        if (!cleaned.contains("youtube")) return null
        if (cleaned.contains("website") || Regex("""\bin\s+(brave|chrome|firefox|opera|edge|browser)\b""").containsMatchIn(cleaned)) {
            return null
        }

        val inYoutube = Regex("""^(?:open|play|search(?:\s+for)?|find|watch)\s+(.+?)\s+(?:in|on)\s+youtube$""")
            .find(cleaned)
        if (inYoutube != null) {
            val query = inYoutube.groupValues[1].trim()
            if (query.isNotBlank()) {
                return TroitCommand(TroitCommandType.YOUTUBE_SEARCH, message = query)
            }
        }

        val openAndSearch = Regex("""^(?:open|launch)\s+youtube\s+(?:and\s+)?(?:search(?:\s+for)?|play|find)\s+(.+)$""")
            .find(cleaned)
        if (openAndSearch != null) {
            val query = openAndSearch.groupValues[1].trim()
            if (query.isNotBlank()) {
                return TroitCommand(TroitCommandType.YOUTUBE_SEARCH, message = query)
            }
        }
        return null
    }

    private fun detectQrScanner(cleaned: String): TroitCommand? {
        if (Regex("""\b(qr\s*scanner|qr\s*code|scan\s*code|scan\s*qr|barcode\s*scanner|scanner)\b""")
                .containsMatchIn(cleaned)
        ) {
            return TroitCommand(TroitCommandType.QR_SCANNER)
        }
        return null
    }

    private fun detectWifiInfo(cleaned: String): TroitCommand? {
        if (Regex("""\b(which|what)\s+wi-?fi\b|\bconnected\s+wi-?fi\b|\bwi-?fi\s+name\b|\bwi-?fi\s+is\s+connect""")
                .containsMatchIn(cleaned)
        ) {
            return TroitCommand(TroitCommandType.WIFI_INFO)
        }
        return null
    }

    private fun detectMediaCount(cleaned: String): TroitCommand? {
        if (Regex("""\bhow\s+many\s+(?:images|photos|pictures|pics)\b""").containsMatchIn(cleaned)) {
            return TroitCommand(TroitCommandType.MEDIA_COUNT)
        }
        return null
    }

    private fun detectWebSearch(cleaned: String): TroitCommand? {
        val searchMatch = Regex("""^(?:google|search\s+google\s+for|search\s+(?:the\s+)?web\s+for|search\s+for)\s+(.+)$""")
            .find(cleaned)
        if (searchMatch != null) {
            val q = searchMatch.groupValues[1].trim()
            if (q.isNotBlank()) {
                return TroitCommand(type = TroitCommandType.WEB_SEARCH, target = q)
            }
        }
        return null
    }

    /** "my name is robinson", "remember that my office wifi is Heylooow", "i live in coimbatore" */
    private fun detectMemorySave(cleaned: String): TroitCommand? {
        Regex("""^(?:please\s+)?remember\s+(?:that\s+)?my\s+([a-z][a-z\s]{1,28}?)\s+(?:is|are)\s+(.+)$""")
            .find(cleaned)?.let {
                return memorySave(it.groupValues[1], it.groupValues[2])
            }
        Regex("""^my\s+([a-z][a-z\s]{1,28}?)\s+(?:is|are)\s+(.+)$""")
            .find(cleaned)?.let {
                return memorySave(it.groupValues[1], it.groupValues[2])
            }
        Regex("""^i\s+(?:am|m)\s+(?:called\s+)?([a-z][a-z\s]{1,28})$""")
            .find(cleaned)?.let {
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

    /** "what is my name", "who am i", "do you remember my name" */
    private fun detectMemoryRecall(cleaned: String): TroitCommand? {
        if (Regex("""^who\s+am\s+i$""").containsMatchIn(cleaned)) {
            return TroitCommand(TroitCommandType.MEMORY_RECALL, target = "name")
        }
        Regex("""^(?:what(?:'?s| is|s)|tell me)\s+(?:do you remember about\s+)?my\s+([a-z][a-z\s]{1,28}?)\??$""")
            .find(cleaned)?.let {
                return TroitCommand(TroitCommandType.MEMORY_RECALL, target = it.groupValues[1].trim())
            }
        Regex("""^do\s+you\s+(?:remember|know)\s+my\s+([a-z][a-z\s]{1,28}?)\??$""")
            .find(cleaned)?.let {
                return TroitCommand(TroitCommandType.MEMORY_RECALL, target = it.groupValues[1].trim())
            }
        if (Regex("""^what\s+(?:do\s+you\s+)?(?:remember|know)\s+about\s+me$""").containsMatchIn(cleaned)) {
            return TroitCommand(TroitCommandType.MEMORY_RECALL, target = "")
        }
        return null
    }

    private fun memorySave(rawKey: String, rawValue: String): TroitCommand? {
        val key = rawKey.trim().trim('?', '.', ',')
        val value = rawValue.trim().trim('?', '.', ',')
        if (key.isBlank() || value.isBlank() || value.length > 160) return null
        return TroitCommand(TroitCommandType.MEMORY_SAVE, target = key, message = value)
    }

    /**
     * A bare factual question ("who is cm of tamilnadu"). Routed to grounded search
     * rather than the model's own memory, which is always some months stale.
     */
    private fun detectFactLookup(cleaned: String): TroitCommand? {
        // Questions about Troit itself, or about the user, are not web lookups.
        if (Regex("""\b(your|yours|ur|you|yourself|troit|my|me|i)\b""").containsMatchIn(cleaned)) {
            return null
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
        return TroitCommand(TroitCommandType.WEB_ANSWER, target = cleaned)
    }

    private fun unknown(): TroitCommand = TroitCommand(type = TroitCommandType.UNKNOWN)
}
