package com.freaky.assistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreakyLogicTest {

    @Test
    fun detectCommand_parsesEnglishAndTanglishAppOpen() {
        val en = FreakyCommandHandler.detectCommand("Hey Freaky, open WhatsApp!")
        assertEquals(FreakyCommandType.OPEN_APP, en.type)
        assertEquals("whatsapp", en.appName)

        val tanglish = FreakyCommandHandler.detectCommand("freaky instagram open pannu da")
        assertEquals(FreakyCommandType.OPEN_APP, tanglish.type)
        assertEquals("instagram", tanglish.appName)
    }

    @Test
    fun detectCommand_rejectsBareWordWithoutActionVerb() {
        val bare = FreakyCommandHandler.detectCommand("Hey Freaky, whatsapp?")
        assertEquals(FreakyCommandType.UNKNOWN, bare.type)
    }

    @Test
    fun detectCommand_parsesAlarmTimerFlashlightCallSms() {
        val alarm = FreakyCommandHandler.detectCommand("set an alarm for 8:30 pm")
        assertEquals(FreakyCommandType.SET_ALARM, alarm.type)
        assertEquals(20, alarm.hour)
        assertEquals(30, alarm.minute)

        val timer = FreakyCommandHandler.detectCommand("set a timer for 25 minutes")
        assertEquals(FreakyCommandType.SET_TIMER, timer.type)
        assertEquals(1500, timer.durationSeconds)

        val torchOn = FreakyCommandHandler.detectCommand("turn on flashlight")
        assertEquals(FreakyCommandType.FLASHLIGHT, torchOn.type)
        assertTrue(torchOn.enabled)

        val torchOff = FreakyCommandHandler.detectCommand("torch off pannu")
        assertEquals(FreakyCommandType.FLASHLIGHT, torchOff.type)
        assertFalse(torchOff.enabled)

        val call = FreakyCommandHandler.detectCommand("call +91 98765 43210")
        assertEquals(FreakyCommandType.CALL, call.type)
        assertEquals("+919876543210", call.phoneNumber)

        val sms = FreakyCommandHandler.detectCommand("send sms to 9876543210 saying running late")
        assertEquals(FreakyCommandType.SMS, sms.type)
        assertEquals("9876543210", sms.phoneNumber)
        assertEquals("running late", sms.message)
    }

    @Test
    fun geminiParser_parsesStructuredJsonWithOrWithoutFences() {
        val alarmJson = """
            ```json
            {"action":"SET_ALARM","hour":8,"minute":0,"message":"Wake up","reply":"Setting your 8 AM alarm."}
            ```
        """.trimIndent()
        val alarmResult = FreakyGeminiClient.parseStructuredCommand(alarmJson)
        assertTrue(alarmResult is GeminiRouteResult.Success)
        val alarmCmd = (alarmResult as GeminiRouteResult.Success).command
        assertEquals(FreakyCommandType.SET_ALARM, alarmCmd.type)
        assertEquals(8, alarmCmd.hour)
        assertEquals(0, alarmCmd.minute)
        assertEquals("Setting your 8 AM alarm.", alarmCmd.reply)

        val chatJson = """{"action":"CHAT","reply":"Tokyo is the capital of Japan."}"""
        val chatResult = FreakyGeminiClient.parseStructuredCommand(chatJson) as GeminiRouteResult.Success
        assertEquals(FreakyCommandType.CHAT, chatResult.command.type)
        assertEquals("Tokyo is the capital of Japan.", chatResult.command.reply)

        val payload = FreakyGeminiClient.buildRequestPayload(
            userInput = "And its population?",
            history = listOf(
                FreakyChatMessage(1L, true, "Capital of Japan?"),
                FreakyChatMessage(2L, false, "Tokyo is the capital of Japan."),
                FreakyChatMessage(3L, false, "Error ignored", isError = true)
            )
        )
        assertTrue(payload.contains("\"role\":\"model\""))
        assertTrue(payload.contains("Capital of Japan?"))
        assertFalse(payload.contains("Error ignored"))
    }

    @Test
    fun detectCommand_parsesDeviceTogglesAndSystemControls() {
        val btOff = FreakyCommandHandler.detectCommand("turn off bluetooth")
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, btOff.type)
        assertEquals("bluetooth", btOff.target)
        assertFalse(btOff.enabled)

        val btSpacedOn = FreakyCommandHandler.detectCommand("turn on blue tooth")
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, btSpacedOn.type)
        assertEquals("bluetooth", btSpacedOn.target)
        assertTrue(btSpacedOn.enabled)

        val wifiOn = FreakyCommandHandler.detectCommand("switch on wifi")
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, wifiOn.type)
        assertEquals("wifi", wifiOn.target)
        assertTrue(wifiOn.enabled)

        val dataOff = FreakyCommandHandler.detectCommand("disable mobile data")
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, dataOff.type)
        assertEquals("mobile_data", dataOff.target)
        assertFalse(dataOff.enabled)

        val volSet = FreakyCommandHandler.detectCommand("set media volume to 65%")
        assertEquals(FreakyCommandType.VOLUME, volSet.type)
        assertEquals("media", volSet.target)
        assertEquals("set", volSet.operation)
        assertEquals(65, volSet.levelPercent)

        val brightAuto = FreakyCommandHandler.detectCommand("turn on auto brightness")
        assertEquals(FreakyCommandType.BRIGHTNESS, brightAuto.type)
        assertEquals("auto", brightAuto.operation)

        val dndOn = FreakyCommandHandler.detectCommand("turn on do not disturb")
        assertEquals(FreakyCommandType.DND, dndOn.type)
        assertTrue(dndOn.enabled)

        val silent = FreakyCommandHandler.detectCommand("put phone on silent mode")
        assertEquals(FreakyCommandType.RINGER_MODE, silent.type)
        assertEquals("silent", silent.target)

        val pause = FreakyCommandHandler.detectCommand("pause music")
        assertEquals(FreakyCommandType.MEDIA, pause.type)
        assertEquals("pause", pause.operation)

        val screenshot = FreakyCommandHandler.detectCommand("take a screenshot")
        assertEquals(FreakyCommandType.GLOBAL_ACTION, screenshot.type)
        assertEquals("screenshot", screenshot.target)

        val settingsBt = FreakyCommandHandler.detectCommand("open bluetooth settings")
        assertEquals(FreakyCommandType.OPEN_SETTINGS, settingsBt.type)
        assertEquals("bluetooth", settingsBt.target)

        val callName = FreakyCommandHandler.detectCommand("call mom")
        assertEquals(FreakyCommandType.CALL, callName.type)
        assertEquals("mom", callName.contactQuery)

        val web = FreakyCommandHandler.detectCommand("google weather in chennai")
        assertEquals(FreakyCommandType.WEB_SEARCH, web.type)
        assertEquals("weather in chennai", web.target)
    }

    @Test
    fun detectCommand_defersMultiStepAndDescriptiveOpenCommandsToGemini() {
        val multi = FreakyCommandHandler.detectCommand("open whatsapp and turn off read receipts")
        assertEquals(FreakyCommandType.UNKNOWN, multi.type)

        val ytInBrave = FreakyCommandHandler.detectCommand("open YouTube website in brave")
        assertEquals(FreakyCommandType.UNKNOWN, ytInBrave.type)

        val ytSearch = FreakyCommandHandler.detectCommand("open YouTube and search oru pere varalaru")
        assertEquals(FreakyCommandType.YOUTUBE_SEARCH, ytSearch.type)
        assertEquals("oru pere varalaru", ytSearch.message)

        val ytSong = FreakyCommandHandler.detectCommand("open thalapathy katcheri song in youtube")
        assertEquals(FreakyCommandType.YOUTUBE_SEARCH, ytSong.type)
        assertEquals("thalapathy katcheri song", ytSong.message)

        val qr = FreakyCommandHandler.detectCommand("open qr scanner")
        assertEquals(FreakyCommandType.QR_SCANNER, qr.type)

        val scanCode = FreakyCommandHandler.detectCommand("open scan code")
        assertEquals(FreakyCommandType.QR_SCANNER, scanCode.type)

        val wifiInfo = FreakyCommandHandler.detectCommand("which wifi is connected now")
        assertEquals(FreakyCommandType.WIFI_INFO, wifiInfo.type)

        assertEquals(
            "Heylooow",
            FreakySystemActions.parseWifiNameFromTileLabel("Wi-Fi-ConnectedHeylooow-Signal strength: 4 bars of 4 bars")
        )

        val lockPhone = FreakyCommandHandler.detectCommand("lock my phone")
        assertEquals(FreakyCommandType.GLOBAL_ACTION, lockPhone.type)
        assertEquals("lock_screen", lockPhone.target)

        val notifHistory = FreakyCommandHandler.detectCommand("open notification history")
        assertEquals(FreakyCommandType.OPEN_SETTINGS, notifHistory.type)
        assertEquals("notification_history", notifHistory.target)

        val dataUsage = FreakyCommandHandler.detectCommand("check data usage today")
        assertEquals(FreakyCommandType.OPEN_SETTINGS, dataUsage.type)
        assertEquals("data_usage", dataUsage.target)

        val imgCount = FreakyCommandHandler.detectCommand("how many images in my mobile")
        assertEquals(FreakyCommandType.MEDIA_COUNT, imgCount.type)
    }

    @Test
    fun geminiParser_parsesDeviceToggleAndUiStepDecision() {
        val toggleJson = """{"action":"DEVICE_TOGGLE","target":"bluetooth","enabled":false,"reply":"Turning off Bluetooth."}"""
        val toggleResult = FreakyGeminiClient.parseStructuredCommand(toggleJson) as GeminiRouteResult.Success
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, toggleResult.command.type)
        assertEquals("bluetooth", toggleResult.command.target)
        assertFalse(toggleResult.command.enabled)

        val uiJson = """{"action":"UI_TASK","appName":"whatsapp","message":"open whatsapp and mute archived","reply":"Working on it."}"""
        val uiResult = FreakyGeminiClient.parseStructuredCommand(uiJson) as GeminiRouteResult.Success
        assertEquals(FreakyCommandType.UI_TASK, uiResult.command.type)
        assertEquals("whatsapp", uiResult.command.appName)

        val stepJson = """{"action":"click","nodeIndex":4,"text":"","direction":"down","appName":"","reason":"Tap Settings"}"""
        val stepResult = FreakyGeminiClient.parseUiStepDecision(stepJson) as GeminiUiPlanResult.Success
        assertEquals("click", stepResult.step.action)
        assertEquals(4, stepResult.step.nodeIndex)
        assertEquals("Tap Settings", stepResult.step.reason)

        val truncatedWait = """{
  "action": "wait","""
        val waitRecovered = FreakyGeminiClient.parseUiStepDecision(truncatedWait) as GeminiUiPlanResult.Success
        assertEquals("wait", waitRecovered.step.action)
    }

    @Test
    fun memoryCommands_captureAndRecallTaughtFacts() {
        val save = FreakyCommandHandler.detectCommand("my name is Robinson")
        assertEquals(FreakyCommandType.MEMORY_SAVE, save.type)
        assertEquals("name", save.target)
        assertEquals("robinson", save.message)

        val iAm = FreakyCommandHandler.detectCommand("i am Robinson")
        assertEquals(FreakyCommandType.MEMORY_SAVE, iAm.type)
        assertEquals("name", iAm.target)

        val explicit = FreakyCommandHandler.detectCommand("remember that my car is a swift")
        assertEquals(FreakyCommandType.MEMORY_SAVE, explicit.type)
        assertEquals("car", explicit.target)
        assertEquals("a swift", explicit.message)

        val recall = FreakyCommandHandler.detectCommand("what is my name")
        assertEquals(FreakyCommandType.MEMORY_RECALL, recall.type)
        assertEquals("name", recall.target)

        val whoAmI = FreakyCommandHandler.detectCommand("who am i")
        assertEquals(FreakyCommandType.MEMORY_RECALL, whoAmI.type)
    }

    @Test
    fun phoneFacts_areReadFromThePhone() {
        fun target(text: String) = FreakyCommandHandler.detectCommand(text)
            .takeIf { it.type == FreakyCommandType.DEVICE_INFO }?.target
        assertEquals("battery", target("what is my battery level"))
        assertEquals("battery", target("how much battery is left?"))
        assertEquals("battery", target("battery evlo iruku"))
        assertEquals("storage", target("how much storage is left on my phone"))
        assertEquals("android", target("what is my android version"))
        assertEquals("model", target("what phone is this"))
        assertEquals("alarm", target("what is my next alarm"))
        // Not questions about the phone's current state.
        assertEquals(null, target("turn on battery saver"))
        assertEquals(null, target("how does a battery work"))
        assertEquals(null, target("what is the latest android version"))
    }

    @Test
    fun questions_neverSwitchAnything() {
        val state = FreakyCommandHandler.detectCommand("is bluetooth on or off")
        assertEquals(FreakyCommandType.DEVICE_INFO, state.type)
        assertEquals("state:bluetooth", state.target)
        val switching = setOf(
            FreakyCommandType.DEVICE_TOGGLE, FreakyCommandType.FLASHLIGHT, FreakyCommandType.DND,
            FreakyCommandType.VOLUME, FreakyCommandType.BRIGHTNESS, FreakyCommandType.RINGER_MODE
        )
        listOf(
            "is wifi on", "why is my wifi off", "is the flashlight on", "is do not disturb on or not",
            "what is the volume at 50 percent", "how do i turn on nfc", "location on or off", "is brightness set to max"
        ).forEach { assertEquals(it, false, FreakyCommandHandler.detectCommand(it).type in switching) }
        // Orders still work, politely or not.
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, FreakyCommandHandler.detectCommand("can you turn off bluetooth").type)
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, FreakyCommandHandler.detectCommand("bluetooth on pannu").type)
        assertEquals(FreakyCommandType.FLASHLIGHT, FreakyCommandHandler.detectCommand("torch on pannu").type)
    }

    @Test
    fun savedRoutes_areNotReplayedForTheOppositeRequest() {
        val on = SavedRoute("open smart remote select bedroom blue star ac and turn it on", listOf(RouteStep("click", "Power")), 1)
        assertEquals(false, FreakyRouteStore.canReplay("open smart remote select bedroom blue star ac and turn it off", on))
        assertEquals(true, FreakyRouteStore.canReplay("please open smart remote, select bedroom blue star ac, turn it on", on))
        val vlc = SavedRoute("open play store and search for vlc media player", listOf(RouteStep("type", "vlc media player")), 1)
        assertEquals(false, FreakyRouteStore.canReplay("open play store and search for mx media player", vlc))
        assertEquals(true, FreakyRouteStore.canReplay("search for vlc media player in play store", vlc))
    }

    @Test
    fun youtubeSearch_doesNotSwallowASecondStep() {
        assertEquals(FreakyCommandType.UNKNOWN, FreakyCommandHandler.detectCommand("open youtube and search for ar rahman songs then open the first video").type)
        assertEquals(FreakyCommandType.UNKNOWN, FreakyCommandHandler.detectCommand("open youtube and search lofi and play the first one").type)
        val simple = FreakyCommandHandler.detectCommand("open youtube and play lofi beats")
        assertEquals(FreakyCommandType.YOUTUBE_SEARCH, simple.type)
        assertEquals("lofi beats", simple.message)
    }

    private fun chat(vararg texts: String) =
        texts.mapIndexed { i, t -> FreakyChatMessage(id = i + 1L, isUser = i % 2 == 0, text = t) }

    private fun withStore(block: (java.io.File, FreakyConversationStore) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory("freaky").toFile()
        try { block(dir, FreakyConversationStore(dir)) } finally { dir.deleteRecursively() }
    }

    @Test
    fun chats_surviveADamagedFile() = withStore { dir, store ->
        store.save(1L, chat("one", "ok"))
        store.save(2L, chat("two", "ok"))
        store.save(3L, chat("three", "ok"))
        java.io.File(dir, "conversations.json").writeText("[{\"id\":1,\"mess") // cut off halfway
        store.save(4L, chat("four", "ok"))
        assertEquals(setOf(1L, 2L, 4L), store.listConversations().map { it.id }.toSet())
        // The damaged file is kept, never overwritten.
        assertTrue(dir.listFiles()!!.any { it.name.startsWith("conversations.broken-") })
    }

    @Test
    fun chats_deletedOnesAreReallyGone() = withStore { dir, store ->
        store.save(1L, chat("secret", "ok"))
        store.save(2L, chat("two", "ok"))
        store.delete(1L)
        assertEquals(listOf(2L), store.listConversations().map { it.id })
        assertFalse(dir.listFiles()!!.any { it.isFile && it.readText().contains("secret") })
    }

    @Test
    fun chats_savedFromTwoPlacesAtOnce() = withStore { dir, store ->
        val other = FreakyConversationStore(dir)
        val threads = (1..20).map { n ->
            Thread { (if (n % 2 == 0) store else other).save(n.toLong(), chat("chat $n", "ok")) }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(20, store.listConversations().size)
    }

    @Test
    fun webPages_giveTheSentenceWithTheAnswer() {
        val html = "<head><title>x</title></head><script>var gold=1</script><p>Welcome to our site today.</p>" +
            "<p>Gold price in Chennai is Rs 7,150 per gram.</p><div>Contact us for adverts</div>"
        assertEquals("Gold price in Chennai is Rs 7,150 per gram.", FreakyGeminiClient.bestSentences(html, "gold price in chennai today"))
        assertEquals(
            "https://example.com/a?b=1",
            FreakyGeminiClient.resultUrl(""" rel="nofollow" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1&amp;rut=9" """)
        )
        assertEquals(null, FreakyGeminiClient.resultUrl(""" href="http://plain.example" """))
    }

    @Test
    fun settings_questionsAreAnsweredNotSearched() {
        fun goal(t: String) = FreakyCommandHandler.detectCommand(t).message
        assertTrue(goal("open settings and find how many cores my processor has").contains("tell it to the user"))
        assertTrue(goal("open settings and find the bluetooth name of my phone").contains("tell it to the user"))
        assertTrue(goal("open settings and search private dns").contains("type 'private dns'"))
    }

    @Test
    fun sendButtons_areAlwaysRecognised() {
        fun send(label: String, id: String = "") = FreakyAutomationAgent.isSendButton(label, id)
        assertTrue(send("Send"))
        assertTrue(send("Send SMS"))
        assertTrue(send("", "com.whatsapp:id/send"))
        assertTrue(send("", "com.app:id/btn_send"))
        assertTrue(send("", "com.app:id/composer_send_button"))
        assertFalse(send("Voice message", "com.whatsapp:id/voice_note_btn"))
        assertFalse(send("Sender info"))
        assertFalse(send("Resend code later", "com.app:id/sender_name"))
    }

    @Test
    fun updates_onlyFromFreakysOwnReleases() {
        val sha = "a".repeat(64)
        fun json(apk: String, sum: String = sha) =
            """{"versionCode":17,"versionName":"2.15","apk":"$apk","sha256":"$sum","size":42,"notes":["One"]}"""
        val good = "https://github.com/sharvan-m/FREAKYYY/releases/download/v2.15/Freaky.apk"
        assertEquals(17, FreakyUpdater.parse(json(good))!!.code)
        assertEquals(listOf("One"), FreakyUpdater.parse(json(good))!!.notes)
        assertEquals(null, FreakyUpdater.parse(json("https://evil.example/Freaky.apk")))
        assertEquals(null, FreakyUpdater.parse(json(good, "123")))
        assertEquals(null, FreakyUpdater.parse("<html>Not found</html>"))
    }

    @Test
    fun liveAnswers_skipUnrelatedPages() {
        val chennai = FreakyGeminiClient.WebHit("https://a.example/gold", "Gold Rate in Chennai", "Gold price is Rs 7,150 per gram")
        val hyderabad = FreakyGeminiClient.WebHit("https://b.example/gold", "Gold Rate in Hyderabad", "Gold price is Rs 7,100 per gram")
        val bikes = FreakyGeminiClient.WebHit("https://c.example/bike", "Bearings for YT Industries", "Tutorials")
        val q = "gold price in chennai today"
        assertTrue(chennai.score(q) > hyderabad.score(q))
        assertFalse(bikes.matches(q))
        assertEquals(chennai, FreakyGeminiClient.WebHit.parse(chennai.line()))
        assertEquals("According to a.example: Gold is Rs 7,150.", FreakyGeminiClient.plainAnswer(listOf("Page www.a.example: Gold is Rs 7,150.")))
        assertEquals("BTC" to "INR", FreakyGeminiClient.coinPair("bitcoin price now"))
        assertEquals(null, FreakyGeminiClient.coinPair("who invented bitcoin"))
    }

    @Test
    fun liveAnswers_knowCurrencies() {
        assertEquals("USD" to "INR", FreakyGeminiClient.currencyPair("usd to inr"))
        assertEquals("USD" to "INR", FreakyGeminiClient.currencyPair("what is the dollar rate today"))
        assertEquals("EUR" to "USD", FreakyGeminiClient.currencyPair("1 euro in dollars"))
        assertEquals(null, FreakyGeminiClient.currencyPair("gold price in dollars today"))
        assertEquals(null, FreakyGeminiClient.currencyPair("who won the last ipl"))
    }

    @Test
    fun naturalVoice_requestAndOtherLines() {
        val r = org.json.JSONObject(FreakyAiVoice.request("m", "வணக்கம்", FreakyAiVoice.speakers.first()))
        assertTrue(r.getBoolean("stream"))
        assertEquals("வணக்கம்", r.getJSONArray("input").getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text"))
        assertEquals(null, FreakyAiVoice.audioIn("event: step.delta"))
        assertFalse(FreakyAiVoice.isWhole("x".repeat(60), 110 * 48)) // seen on a phone: a blip instead of speech
        assertTrue(FreakyAiVoice.isWhole("x".repeat(60), 5_000 * 48))
        assertEquals(null, FreakyAiVoice.audioIn("""data: {"event_type":"done"}"""))
    }

    @Test
    fun limits_tellADayFromAMinute() {
        assertTrue(FreakyLimits.isDaily("Rate limit exceeded for model x (limit: 10 requests per day on Free Tier)"))
        assertTrue(FreakyLimits.isDaily("quotaId: GenerateRequestsPerDayPerProjectPerModel-FreeTier"))
        assertFalse(FreakyLimits.isDaily("quotaId: GenerateRequestsPerMinutePerProjectPerModel-FreeTier"))
        // 27 Dec 2026 17:00 UTC is 09:00 in California; the next midnight there is 15 hours later.
        val now = 1_798_390_800_000L
        assertEquals(15 * 3_600_000L, FreakyLimits.nextReset(now) - now)
    }

    @Test
    fun pages_joinWrappedLines() {
        val blocks = com.freaky.assistant.ui.markdownBlocks("# Title\n\nOne\ntwo\n\n## Head\n\n- **a**\n  b\n- c\n")
        assertEquals(listOf('p' to "One two", '#' to "Head", '-' to "**a** b", '-' to "c"), blocks)
    }

    @Test
    fun weather_findsThePlace() {
        assertEquals("chennai", FreakyGeminiClient.weatherCity("weather in chennai today"))
        assertEquals("new york", FreakyGeminiClient.weatherCity("will it rain tomorrow in New York?"))
        assertEquals("ooty", FreakyGeminiClient.weatherCity("ooty weather"))
        assertEquals(null, FreakyGeminiClient.weatherCity("what is the weather"))
        assertEquals(null, FreakyGeminiClient.weatherCity("who is the cm of tamilnadu"))
    }

    @Test
    fun ownChat_isNotAGroupCalledYou() {
        assertEquals(false, FreakyAutomationAgent.isOwnChatTitle("You"))
        assertEquals(true, FreakyAutomationAgent.isOwnChatTitle("Asha (You)"))
        assertEquals(true, FreakyAutomationAgent.wantsOwnChat("send hi to my own whatsapp chat"))
        assertEquals(false, FreakyAutomationAgent.wantsOwnChat("send hi to Asha"))
    }

    @Test
    fun notSending_isNotASendTask() {
        assertEquals(false, FreakyAutomationAgent.needsSend("Open my chat. Do not type or send anything."))
        assertEquals(true, FreakyAutomationAgent.needsSend("Open WhatsApp and send hi to my own chat"))
    }

    @Test
    fun memory_forgetsAndDoesNotMistakeMoodsForNames() {
        val forget = FreakyCommandHandler.detectCommand("forget my favourite colour")
        assertEquals(FreakyCommandType.MEMORY_FORGET, forget.type)
        assertEquals("favourite colour", forget.target)
        assertEquals(FreakyCommandType.UNKNOWN, FreakyCommandHandler.detectCommand("i am tired").type)
        assertEquals(FreakyCommandType.UNKNOWN, FreakyCommandHandler.detectCommand("i am going home").type)
        assertEquals(FreakyCommandType.MEMORY_SAVE, FreakyCommandHandler.detectCommand("i am Robinson").type)
    }

    @Test
    fun factLookups_routeToGroundedSearchNotModelMemory() {
        // The stale-answer case: this must not be answered from training data.
        val cm = FreakyCommandHandler.detectCommand("who is cm of tamilnadu")
        assertEquals(FreakyCommandType.WEB_ANSWER, cm.type)

        val chairman = FreakyCommandHandler.detectCommand("who is chairman of kpr college")
        assertEquals(FreakyCommandType.WEB_ANSWER, chairman.type)

        // Questions about Freaky or the user are NOT web lookups.
        assertEquals(
            FreakyCommandType.UNKNOWN,
            FreakyCommandHandler.detectCommand("what's ur name").type
        )
        assertEquals(
            FreakyCommandType.MEMORY_RECALL,
            FreakyCommandHandler.detectCommand("what is my name").type
        )
    }

    @Test
    fun conversationTitles_readLikeChatGptThreadNames() {
        val short = FreakyConversationTitles.titleFor(
            listOf(FreakyChatMessage(1, true, "who is cm of tamilnadu"))
        )
        assertEquals("Who is cm of tamilnadu", short)

        val long = FreakyConversationTitles.titleFor(
            listOf(
                FreakyChatMessage(
                    1, true,
                    "open 2 player game app and choose guess the animal game with bot on hard"
                )
            )
        )
        assertTrue(long.endsWith("…"))
        assertTrue(long.length <= 44)

        // A thread that opens with Freaky speaking still gets a name.
        assertEquals(
            "New chat",
            FreakyConversationTitles.titleFor(listOf(FreakyChatMessage(1, false, "Hello")))
        )
    }

    @Test
    fun wifiSettingsRow_extractsSsidFromConnectedRowOnly() {
        val connected =
            "Heylooow,Wi-Fi,Secure network. 2.4G network. Signal strength: 4 bars/4 bars.,Connected (tap to share)"
        assertEquals("Heylooow", FreakySystemActions.parseWifiNameFromSettingsRow(connected))

        // A nearby, non-connected network must not be reported as the current one.
        val other = "vivo V60e,Wi-Fi,Secure network. 2.4G network. Signal strength: 4 bars/4 bars."
        assertEquals("", FreakySystemActions.parseWifiNameFromSettingsRow(other))

        // The bare status chip is not an SSID.
        assertEquals("", FreakySystemActions.parseWifiNameFromSettingsRow("Connected (tap to share)"))
        assertEquals("", FreakySystemActions.parseWifiNameFromSettingsRow("Scan to connect to Wi-Fi"))
    }

    @Test
    fun encyclopediaQuery_aimsAtTheOfficeNotThePerson() {
        assertEquals(
            "chief minister of Tamil Nadu",
            FreakyGeminiClient.normalizeForEncyclopedia("who is cm of tamilnadu")
        )
        assertEquals(
            "prime minister of india",
            FreakyGeminiClient.normalizeForEncyclopedia("Who is the PM of India now?")
        )
        assertEquals(
            "chairman of kpr college",
            FreakyGeminiClient.normalizeForEncyclopedia("who is chairman of kpr college")
        )
    }

    @Test
    fun webAnswerPayload_asksForProseNotCommandJson() {
        val grounded = JSONObject(
            FreakyGeminiClient.buildProseAnswerPayload("who is the prime minister of india", true)
        )
        // Must not inherit the routing schema: that JSON would be spoken aloud verbatim.
        assertFalse(grounded.getJSONObject("generationConfig").has("responseMimeType"))
        assertTrue(grounded.has("tools"))

        val instruction = grounded.getJSONObject("systemInstruction")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
        assertFalse(instruction.contains("\"action\""))

        val plain = JSONObject(
            FreakyGeminiClient.buildProseAnswerPayload("who is the prime minister of india", false)
        )
        assertFalse(plain.has("tools"))
    }

    @Test
    fun extraDim_mapsToExtraDimNotDarkMode() {
        val on = FreakyCommandHandler.detectCommand("turn on extra dim")
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, on.type)
        assertEquals("extra_dim", on.target)
        assertTrue(on.enabled)

        val off = FreakyCommandHandler.detectCommand("disable extra dim")
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, off.type)
        assertEquals("extra_dim", off.target)
        assertFalse(off.enabled)

        val settings = FreakyCommandHandler.detectCommand("open extra dim settings")
        assertEquals(FreakyCommandType.OPEN_SETTINGS, settings.type)
        assertEquals("extra_dim", settings.target)
    }

    @Test
    fun notificationAndWakeWordCommands_parseLocally() {
        val readAll = FreakyCommandHandler.detectCommand("read my unread messages")
        assertEquals(FreakyCommandType.READ_NOTIFICATIONS, readAll.type)

        val readWhatsapp = FreakyCommandHandler.detectCommand("check whatsapp notifications")
        assertEquals(FreakyCommandType.READ_NOTIFICATIONS, readWhatsapp.type)
        assertEquals("whatsapp", readWhatsapp.target)

        val reply = FreakyCommandHandler.detectCommand("reply to mom saying on my way")
        assertEquals(FreakyCommandType.REPLY_NOTIFICATION, reply.type)
        assertEquals("mom", reply.target)
        assertEquals("on my way", reply.message)

        val wakeGreeting = FreakyCommandHandler.detectCommand("hey freaky wake up")
        assertEquals(FreakyCommandType.CHAT, wakeGreeting.type)

        val wakeOn = FreakyCommandHandler.detectCommand("enable wake word")
        assertEquals(FreakyCommandType.WAKE_WORD, wakeOn.type)
        assertTrue(wakeOn.enabled)

        val wakeOff = FreakyCommandHandler.detectCommand("turn off wake word")
        assertEquals(FreakyCommandType.WAKE_WORD, wakeOff.type)
        assertFalse(wakeOff.enabled)
    }

    @Test
    fun wakeWordTranscript_extractsWakeAndTrailingCommand() {
        val (matchedOnly, emptyCmd) = FreakyWakeWordService.extractWakeCommand("Hey Freaky")
        assertTrue(matchedOnly)
        assertEquals("", emptyCmd)

        val (matchedCmd, cmd) = FreakyWakeWordService.extractWakeCommand("Hey Freaky turn on flashlight")
        assertTrue(matchedCmd)
        assertEquals("turn on flashlight", cmd)

        val (noMatch, _) = FreakyWakeWordService.extractWakeCommand("open whatsapp now")
        assertFalse(noMatch)
    }

    @Test
    fun visionUiStep_and_offscreenTask_parseCorrectly() {
        val tapXyJson = """{"action":"tap_xy","nodeIndex":-1,"x":512,"y":780,"text":"","direction":"down","appName":"","reason":"Tap animal card"}"""
        val tapResult = FreakyGeminiClient.parseUiStepDecision(tapXyJson) as GeminiUiPlanResult.Success
        assertEquals("tap_xy", tapResult.step.action)
        assertEquals(512, tapResult.step.x)
        assertEquals(780, tapResult.step.y)

        val offscreenJson = """{"action":"OFFSCREEN_TASK","appName":"calculator","message":"compute 12*8 in background","reply":"Running off-screen."}"""
        val offscreenResult = FreakyGeminiClient.parseStructuredCommand(offscreenJson) as GeminiRouteResult.Success
        assertEquals(FreakyCommandType.OFFSCREEN_TASK, offscreenResult.command.type)
        assertEquals("calculator", offscreenResult.command.appName)

        val currentNews = FreakyCommandHandler.detectCommand("latest news today")
        assertEquals(FreakyCommandType.WEB_ANSWER, currentNews.type)
    }

    @Test
    fun learnedProcedure_notificationSummary_and_wholeChatTitle_work() {
        val teachPlayStore = FreakyCommandHandler.detectCommand(
            "in playstore, the search will open when you click search twice"
        )
        assertEquals(FreakyCommandType.LEARN_PROCEDURE, teachPlayStore.type)
        assertEquals("playstore", teachPlayStore.target)

        val teachExplicit = FreakyCommandHandler.detectCommand(
            "remember how to search in play store: click search icon twice"
        )
        assertEquals(FreakyCommandType.LEARN_PROCEDURE, teachExplicit.type)

        val parsedProc = FreakyGeminiClient.parseStructuredCommand(
            """{"action":"LEARN_PROCEDURE","target":"playstore","message":"tap search twice","reply":"Learned."}"""
        ) as GeminiRouteResult.Success
        assertEquals(FreakyCommandType.LEARN_PROCEDURE, parsedProc.command.type)

        val emailBody = """
            Dear Candidate,
            Greetings from Cogniza.
            We are pleased to invite freshers and students to apply for our 2026 Internship Program with structured training and placement support.
        """.trimIndent()
        val summary = FreakyNotificationListenerService.summarizeMessageText(emailBody)
        assertFalse(summary.startsWith("Dear Candidate"))
        assertTrue(summary.length <= 80)

        val multiChatTitle = FreakyConversationTitles.titleFor(
            listOf(
                FreakyChatMessage(1, true, "turn on extra dim"),
                FreakyChatMessage(2, false, "Extra dim turned on."),
                FreakyChatMessage(3, true, "who is cm of tamilnadu"),
                FreakyChatMessage(4, false, "C. Joseph Vijay.")
            )
        )
        assertTrue(multiChatTitle.contains("·"))

        val searchSettings = FreakyCommandHandler.detectCommand("search refresh rate in settings")
        assertEquals(FreakyCommandType.UI_TASK, searchSettings.type)
        assertEquals("settings", searchSettings.appName)

        val openAndSearchSettings = FreakyCommandHandler.detectCommand("open settings and search private dns")
        assertEquals(FreakyCommandType.UI_TASK, openAndSearchSettings.type)
        assertEquals("settings", openAndSearchSettings.appName)
    }

    @Test
    fun memoryRename_multiActionSettings_and_modelRotation_work() {
        val rename = FreakyCommandHandler.detectCommand("change my name to Shravan")
        assertEquals(FreakyCommandType.MEMORY_SAVE, rename.type)
        assertEquals("name", rename.target)
        assertEquals("shravan", rename.message)

        val callMe = FreakyCommandHandler.detectCommand("call me Sam")
        assertEquals(FreakyCommandType.MEMORY_SAVE, callMe.type)
        assertEquals("name", callMe.target)
        assertEquals("sam", callMe.message)

        val wireless = FreakyCommandHandler.detectCommand("open wireless debugging and wifi setting in settings app")
        assertEquals(FreakyCommandType.CHAT, wireless.type)
        assertTrue(wireless.reply.contains("Developer options"))

        FreakyGeminiClient.resetModelCooldownsForTest()
        val ordered = FreakyGeminiClient.orderedModelsForKey("AIzaTestKey123456")
        assertTrue(ordered.contains("gemini-3.5-flash-lite"))
        assertTrue(ordered.none { it.startsWith("gemini-2.") }) // Google answers 404 for these
        assertTrue(ordered.size >= 5)
    }

    @Test
    fun planner_pressesKeysByName_andNeverRiskyButtons() {
        val r = FreakyGeminiClient.parseUiStepDecision("""{"action":"press_keys","keys":["AC","2","5","×","4","="]}""")
        assertEquals(listOf("AC", "2", "5", "×", "4", "="), (r as GeminiUiPlanResult.Success).step.keys)
        listOf("5", "×", "equals", "Wi-Fi").forEach { assertTrue(it, FreakyAutomationAgent.isPlainButton(it)) }
        listOf("", "Send", "Call now", "Pay ₹500", "Delete chat", "Log out").forEach { assertFalse(it, FreakyAutomationAgent.isPlainButton(it)) }
    }

    @Test
    fun keys_areFoundByNameAndSumsAreCheckedOnTheDisplay() {
        assertEquals("×", FreakyKeys.canonical("× (Multiply)")); assertEquals("AC", FreakyKeys.canonical("AC (Clear)"))
        assertEquals("÷", FreakyKeys.canonical("divide")); assertEquals("=", FreakyKeys.canonical("= (Equals)")); assertEquals("7", FreakyKeys.canonical("seven"))
        val pad = (0..9).map { "$it" }.toSet() + setOf("×", "=", ".")
        assertEquals(listOf("2", "5", "×", "4", "="), FreakyKeys.split(listOf("25", "*", "4", "="), pad))
        assertEquals("25×4", FreakyKeys.expression(listOf("9", "AC", "2", "5", "×", "4", "=")))
        assertNull(FreakyKeys.expression(listOf("2", "5", "×", "=")))
        mapOf("25×4" to "100", "108÷9" to "12", "7.5+2.5" to "10", "55+5" to "60", "2+3×4" to "14", "9−12" to "-3")
            .forEach { (e, v) -> assertEquals(e, 0, FreakyKeys.evaluate(e)!!.compareTo(java.math.BigDecimal(v))) }
        assertNull(FreakyKeys.evaluate("5÷0"))
        assertEquals("100", FreakyKeys.shownResult("25×4\n100", "25×4"))
        assertEquals("60", FreakyKeys.shownResult("55 + 5\n= 60", "55+5"))
        assertEquals("1250", FreakyKeys.shownResult("1,250", "50×25"))
        assertNull(FreakyKeys.shownResult("55", "25×4"))
        assertNull(FreakyKeys.shownResult("25×4", "25×4"))
        assertNull(FreakyKeys.shownResult("122×4\n488", "25×4"))
        assertTrue(FreakyKeys.isOnlySum("open the calculator app and work out 25 times 4 by tapping the buttons", "25×4"))
        assertFalse(FreakyKeys.isOnlySum("work out 25 times 4 and send it to sam", "25×4"))
        assertFalse(FreakyKeys.isOnlySum("work out 25 times 4", "24×4"))
    }

    @Test
    fun learnedRoutes_areCleanedAndOnlyHintAtRelatedTasks() {
        fun st(a: String, v: String = "") = RouteStep(a, v)
        assertEquals(
            listOf(st("launch_app", "Settings"), st("click", "Display")),
            FreakyRouteStore.clean(listOf(st("launch_app", "Settings"), st("click", "Sound"), st("back"), st("scroll", "down"), st("scroll", "up"), st("click", "Display")))
        )
        val old = SavedRoute("open calculator and work out 25 times 4", listOf(st("launch_app", "Calculator"), st("press_keys", "AC 2 5 × 4 =")), 1)
        val hint = FreakyRouteStore.hintsFrom("open calculator and work out 12 times 8", listOf(old)).single()
        assertTrue(hint.contains("press_keys")); assertFalse(hint.contains("AC 2 5"))
        assertTrue(FreakyRouteStore.hintsFrom("open youtube", listOf(old)).isEmpty())
        assertFalse(FreakyRouteStore.canReplay("open calculator and work out 12 times 8", old))
        assertEquals(1.0, FreakyRouteStore.similarity("open the clock app and show the timer tab", "Open the clock app and navigate to the timer tab."), 0.0)
        assertTrue(FreakyRouteStore.similarity("open the clock app and show the timer tab", "open the clock app and show the stopwatch tab") < 0.8)
        val timer = SavedRoute("clock timer tab", listOf(st("launch_app", "Clock"), st("click", "Timer")), 1)
        assertFalse(FreakyRouteStore.isBetter(listOf(st("launch_app", "Clock")), timer))
        assertTrue(FreakyRouteStore.isBetter(timer.steps + st("click", "Start"), timer))
        assertTrue(FreakyRouteStore.isBetter(listOf(st("launch_app", "Clock")), timer.copy(failures = 1)))
        assertTrue(FreakyRouteStore.similarity("கால்குலேட்டர் திற", "கால்குலேட்டர் திற") == 1.0)
    }

    @Test
    fun screenPicture_noticesOneDigitChanging_butIgnoresStatusBar() {
        val size = CapturedScreenImage.DETAIL_W * CapturedScreenImage.DETAIL_H
        fun shot(change: IntRange) = CapturedScreenImage("", 1, 1, IntArray(256), IntArray(size) { if (it in change) 255 else 0 })
        val base = shot(IntRange.EMPTY)
        assertTrue(base.isSameAs(shot(IntRange.EMPTY)))
        assertTrue(base.isSameAs(shot(0..200)))
        assertFalse(base.isSameAs(shot(2000..2012)))
    }

    @Test
    fun ramQuestions_areAnsweredWithoutOpeningSettings() {
        listOf("how much ram my phone has", "open settings and find how much ram my phone has", "how much ram do i have", "phone la ram evlo iruku")
            .forEach { assertEquals(it, "ram", FreakyCommandHandler.detectDeviceInfo(it)?.target) }
        listOf("how much ram is good for gaming on my phone", "clear ram on my phone", "what is ram", "who is ram")
            .forEach { assertNull(it, FreakyCommandHandler.detectDeviceInfo(it)) }
        assertEquals(12, FreakySystemActions.ramInGb(11_900_000_000L, 0L))
        assertEquals(8, FreakySystemActions.ramInGb(7_700_000_000L, 8_589_934_592L))
    }

    @Test
    fun sensitiveSettings_areRefused_butOrdinaryOnesAndQuestionsAreNot() {
        mapOf(
            "open accessibility settings" to "Accessibility", "turn on usb debugging" to "Developer options",
            "enable developer mode" to "Developer options", "open developer options in settings" to "Developer options",
            "factory reset my phone" to "Factory reset", "change my phone password" to "Screen lock",
            "remove screen lock" to "Screen lock", "allow unknown apps" to "Install unknown apps", "accessibility on pannu" to "Accessibility"
        ).forEach { (text, area) -> assertEquals(text, area, FreakyGuard.refusedByCommand(text)) }
        listOf(
            "how do i open developer options", "what is accessibility", "open wifi settings", "turn on bluetooth", "open display settings",
            "send hi, turn on usb debugging to sam", "search youtube for developer options", "change my name to sam", "lock the phone",
            "open settings", "set screen timeout to 2 minutes", "reset the timer"
        ).forEach { assertNull(it, FreakyGuard.refusedByCommand(it)) }
        assertEquals("Developer options", FreakyGuard.refusedByGoal("In Android Settings, find USB debugging and turn it on"))
        assertNull(FreakyGuard.refusedByGoal("open settings and find how many cores my processor has"))
        assertTrue(FreakyGuard.isSettingsApp("com.android.settings"))
        assertFalse(FreakyGuard.isSettingsApp("com.whatsapp"))
    }

    @Test
    fun switches_coverTheCommandsThatNeedThem() {
        fun need(t: FreakyCommandType, c: String = "", n: String = "", on: Boolean = true) =
            FreakySwitches.neededBy(FreakyCommand(t, contactQuery = c, phoneNumber = n, enabled = on))
        assertEquals(FreakySwitches.CONTACTS, need(FreakyCommandType.CALL, c = "mum"))
        assertNull(need(FreakyCommandType.CALL, n = "12345"))
        assertEquals(FreakySwitches.NOTIFICATIONS, need(FreakyCommandType.READ_NOTIFICATIONS))
        assertEquals(FreakySwitches.MICROPHONE, need(FreakyCommandType.WAKE_WORD))
        assertNull(need(FreakyCommandType.WAKE_WORD, on = false))
        assertEquals(FreakySwitches.MICROPHONE, FreakySwitches.keyFor(android.Manifest.permission.RECORD_AUDIO))
        assertTrue(FreakySwitches.offMessage(FreakySwitches.CONTACTS).startsWith("Contacts is off in Freaky"))
    }

    @Test
    fun dangerousButtons_askUnlessTheUserAskedForThem() {
        val goal = "read the last message from sam"
        listOf("Delete", "Delete chat", "Pay ₹500", "Pay now", "Buy now", "Install", "Voice call", "Call", "Yes, delete", "Uninstall", "Log out", "Place order", "Clear all")
            .forEach { assertTrue(it, FreakyAutomationAgent.dangerIn(it, goal)) }
        listOf("Calls", "Call history", "Payments", "Search", "Order history", "Posts", "Installed apps", "Calculator", "Timer", "AC (Clear)", "Call me when you are home and we can talk about it")
            .forEach { assertFalse(it, FreakyAutomationAgent.dangerIn(it, goal)) }
        assertFalse(FreakyAutomationAgent.dangerIn("Voice call", "call sam on whatsapp"))
        assertFalse(FreakyAutomationAgent.dangerIn("Delete", "delete the note called test"))
    }

    @Test
    fun paymentApps_areRecognised() {
        listOf("com.google.android.apps.nbu.paisa.user" to "GPay", "com.naviapp" to "Navi", "x.y" to "Indian Bank", "a.b" to "XYZ UPI").forEach { assertTrue(it.second, FreakyPayments.looksLikePayment(it.first, it.second)) }
        listOf("x.y" to "Power Bank", "x.y" to "WhatsApp", "x.y" to "Banksy Art", "x.y" to "Cupid").forEach { assertFalse(it.second, FreakyPayments.looksLikePayment(it.first, it.second)) }
    }

    @Test
    fun updateDescription_refusesAnythingOdd() {
        val home = "https://github.com/sharvan-m/FREAKYYY/releases/download/"
        fun d(apk: String = home + "v9/Freaky.apk", sha: String = "a".repeat(64), size: Long = 40_000_000) =
            """{"versionCode":99,"versionName":"9","apk":"$apk","sha256":"$sha","size":$size}"""
        assertNotNull(FreakyUpdater.parse(d()))
        assertNull(FreakyUpdater.parse(d(apk = "https://evil.example/Freaky.apk")))
        assertNull(FreakyUpdater.parse(d(apk = home.replace("https", "http") + "v9/Freaky.apk")))
        assertNull(FreakyUpdater.parse(d(apk = home + "../../../../someone/else/releases/download/v9/Freaky.apk")))
        assertNull(FreakyUpdater.parse(d(sha = "abc")))
        assertNull(FreakyUpdater.parse(d(size = 0)))
        assertNull(FreakyUpdater.parse(d(size = 900_000_000)))
        assertNull(FreakyUpdater.parse("<html>not json"))
        assertEquals("", FreakyUpdater.readSmall(java.io.ByteArrayInputStream(ByteArray(5_000_000) { 65 })))
    }

    @Test
    fun pageCode_neverReachesTheAnswer() {
        val html = """<div><a eulerian-hierarchy="homepage_news_>_module_>_link" title='a > b'>L&#039;actualit&#xe9; of the president</a>
            <p>The president of France is Emmanuel Macron.</p><p>data-x="president" class="y" broken</p><p>if (president) { go() }</p></div>"""
        val text = FreakyGeminiClient.bestSentences(html, "who is the president of france")
        assertTrue(text, text.contains("The president of France is Emmanuel Macron."))
        assertTrue(text, text.contains("L'actualité of the president"))
        listOf("eulerian", "module", "data-x", "&#", "{", ">").forEach { assertFalse("$it in $text", text.contains(it)) }
        val long = FreakyGeminiClient.plainAnswer(listOf("Page www.site.com: " + "A full sentence about it. ".repeat(40)))
        assertTrue(long, long.endsWith("about it."))
    }

    @Test
    fun sendAndDanger_inOtherLanguages() {
        val a = FreakyAutomationAgent
        listOf("அனுப்பு", "भेजें", "पाठवा", "పంపండి", "Enviar", "Send", "भेजें संदेश").forEach { assertTrue(it, a.isSendButton(it, "")) }
        listOf("அனுப்பியவை", "அனுப்புநர்", "भेजे गए", "Sent", "தேடு", "Envelope").forEach { assertFalse(it, a.isSendButton(it, "")) }
        listOf("நீக்கு", "हटाएं", "பணம் செலுத்து", "भुगतान करें", "அழை", "कॉल करें", "வெளியேறு", "इंस्टॉल करें", "நிறுவல் நீக்கு").forEach {
            assertTrue(it, a.dangerIn(it, "read the last message from sam")); assertFalse(it, a.isPlainButton(it))
        }
        listOf("அழைப்புகள்", "அமைப்புகள்", "कॉल इतिहास", "தேடு", "சரி").forEach { assertFalse(it, a.dangerIn(it, "read the last message from sam")) }
        assertFalse(a.dangerIn("நீக்கு", "delete the note"))
        assertFalse(a.dangerIn("நீக்கு", "இந்த குறிப்பை நீக்கு"))
        assertTrue(a.isPlainButton("Timer"))
    }

    @Test
    fun everySwitch_coversItsCommands() {
        val sw = FreakySwitches
        fun key(type: FreakyCommandType, target: String = "") = sw.neededBy(FreakyCommand(type, target = target, contactQuery = "sam"))
        val expected = mapOf(
            FreakyCommandType.READ_NOTIFICATIONS to sw.NOTIFICATIONS, FreakyCommandType.REPLY_NOTIFICATION to sw.NOTIFICATIONS,
            FreakyCommandType.CALL to sw.CONTACTS, FreakyCommandType.SMS to sw.CONTACTS, FreakyCommandType.SAVE_CONTACT to sw.CONTACTS,
            FreakyCommandType.MEDIA_COUNT to sw.PHOTOS, FreakyCommandType.SCREEN_TIMEOUT to sw.SYSTEM, FreakyCommandType.BRIGHTNESS to sw.SYSTEM,
            FreakyCommandType.DND to sw.DND, FreakyCommandType.RINGER_MODE to sw.DND, FreakyCommandType.WAKE_WORD to sw.MICROPHONE
        )
        FreakyCommandType.entries.forEach { assertEquals(it.name, expected[it], key(it)) }
        listOf("dnd", "do_not_disturb", "Do not disturb").forEach { assertEquals(it, sw.DND, key(FreakyCommandType.DEVICE_TOGGLE, it)) }
        listOf("auto_rotate", "autorotate", "rotation", "Auto-rotate").forEach { assertEquals(it, sw.SYSTEM, key(FreakyCommandType.DEVICE_TOGGLE, it)) }
        listOf("wifi", "flashlight", "mobile_data").forEach { assertNull(it, key(FreakyCommandType.DEVICE_TOGGLE, it)) }
    }

    @Test
    fun aiErrors_nameTheRealCause() {
        val g = FreakyGeminiClient
        assertTrue(g.errorText(400, """{"error":{"message":"API key not valid"}}""").contains("Invalid API key"))
        assertFalse(g.errorText(400, """{"error":{"message":"thinkingLevel is not supported"}}""").contains("key"))
        assertTrue(g.errorText(403, "").contains("Invalid API key"))
        listOf(500, 503).forEach { assertTrue(g.errorText(it, "").contains("busy")) }
        assertTrue(g.errorText(429, "").contains("limit"))
    }

    @Test
    fun results_keepWholeSentences() {
        val off = "Do Not Disturb is off in Freaky, you can switch it on in my Settings."
        assertEquals(off, shortResult(off))
        val unsure = "I think that's done, but I couldn't confirm it. Please check the screen."
        assertEquals(unsure, shortResult(unsure))
        val story = "Sent \"Hi\" to Amma. " + "Then I went back to the home screen and closed the app again for you. ".repeat(4)
        assertTrue(shortResult(story).startsWith("Sent \"Hi\" to Amma."))
        assertTrue(shortResult(story).split(' ').size <= 26)
        assertTrue(shortResult(story).endsWith("."))
        assertTrue(shortResult("word ".repeat(300)).split(' ').size <= 45)
        assertEquals("", shortResult(""))
    }

    @Test
    fun wordsForSomeoneElse_neverChangeThisPhone() {
        val changes = setOf(
            FreakyCommandType.FLASHLIGHT, FreakyCommandType.DEVICE_TOGGLE, FreakyCommandType.DND, FreakyCommandType.VOLUME,
            FreakyCommandType.RINGER_MODE, FreakyCommandType.BRIGHTNESS, FreakyCommandType.MEDIA, FreakyCommandType.GLOBAL_ACTION
        )
        listOf(
            "tell amma to turn off wifi", "text ravi turn off the torch", "send a message to amma saying turn on bluetooth",
            "remind me to turn on dnd", "search how to turn off airplane mode", "whatsapp ravi put your phone on silent",
            "ask appa to turn on mobile data", "don't turn off the wifi", "reply to ravi volume up panniten",
            "please tell ravi to turn on hotspot", "wifi off pannu nu amma sollu", "what does silent mode do", "how to turn off wifi"
        ).forEach { assertFalse("$it -> ${FreakyCommandHandler.detectCommand(it).type}", FreakyCommandHandler.detectCommand(it).type in changes) }
        mapOf(
            "turn off wifi" to FreakyCommandType.DEVICE_TOGGLE, "torch on" to FreakyCommandType.FLASHLIGHT, "turn on dnd" to FreakyCommandType.DND,
            "do not disturb on" to FreakyCommandType.DND, "can you turn off bluetooth" to FreakyCommandType.DEVICE_TOGGLE, "volume up" to FreakyCommandType.VOLUME
        ).forEach { (t, type) -> assertEquals(t, type, FreakyCommandHandler.detectCommand(t).type) }
    }

    @Test
    fun ringerPhrases() {
        mapOf(
            "put my phone on silent" to "silent", "phone silent" to "silent", "silent mode" to "silent", "make my phone silent" to "silent",
            "turn on silent mode" to "silent", "put it on vibrate" to "vibrate", "vibrate mode" to "vibrate",
            "turn off silent mode" to "normal", "take my phone off silent" to "normal", "normal sound" to "normal"
        ).forEach { (t, mode) ->
            val c = FreakyCommandHandler.detectCommand(t)
            assertEquals(t, FreakyCommandType.RINGER_MODE, c.type)
            assertEquals(t, mode, c.target)
        }
        listOf("put the family group on silent", "is my phone on silent").forEach {
            assertNotEquals(it, FreakyCommandType.RINGER_MODE, FreakyCommandHandler.detectCommand(it).type)
        }
    }

    @Test
    fun alarmsAndTimers_ringWhenAsked() {
        mapOf(
            "set an alarm for 7 p.m." to 1900, "alarm for 6.30 am" to 630, "alarm for 6 30 pm" to 1830, "alarm for 6:15" to 615,
            "wake me up at 6" to 600, "set alarm at 6 in the evening" to 1800, "alarm for 10 at night" to 2200, "alarm at 12 am" to 0,
            "alarm for 12 pm" to 1200, "alarm for 12 at night" to 0, "wake me at 5 in the morning" to 500, "alarm for 22:45" to 2245,
            "night 10 mani ku alarm vai" to 2200, "kaalai 6 mani ku alarm vai" to 600, "set an alarm for 7 pm tomorrow" to 1900,
            "remind me to set an alarm for 6" to 600
        ).forEach { (t, time) ->
            val c = FreakyCommandHandler.detectCommand(t)
            assertEquals(t, FreakyCommandType.SET_ALARM, c.type)
            assertEquals(t, time, c.hour * 100 + c.minute)
        }
        mapOf(
            "wake me up in 20 minutes" to 1200, "set an alarm in 10 minutes" to 600, "set a timer for 1 hour 30 minutes" to 5400,
            "timer for 1.5 hours" to 5400, "timer for half an hour" to 1800, "10 min timer" to 600, "timer 45 secs" to 45,
            "set a 5-minute timer" to 300, "timer for an hour" to 3600, "timer for 2 hrs" to 7200
        ).forEach { (t, seconds) ->
            val c = FreakyCommandHandler.detectCommand(t)
            assertEquals(t, FreakyCommandType.SET_TIMER, c.type)
            assertEquals(t, seconds, c.durationSeconds)
        }
        listOf(
            "delete my 6 am alarm", "cancel the 7 pm alarm", "turn off my 6 am alarm", "why did my 6 am alarm not ring", "my alarm didn't ring at 6",
            "tell ravi to set an alarm for 6", "alarm for half past 6", "wake me 10 minutes before 6", "alarm for 6 and 7", "alarm every monday at 6",
            "stop the 10 minute timer", "how long is a 10 minute timer", "set alarm for 25:00", "alarm on 5th at 7 am", "change my 6 am alarm to 7"
        ).forEach {
            val type = FreakyCommandHandler.detectCommand(it).type
            assertFalse("$it -> $type", type == FreakyCommandType.SET_ALARM || type == FreakyCommandType.SET_TIMER)
        }
    }

    @Test
    fun lookalikes_doNothingWrong() {
        mapOf(
            "wifi off panna vendam" to FreakyCommandType.DEVICE_TOGGLE, "mute amma's chat" to FreakyCommandType.VOLUME,
            "mute the family group" to FreakyCommandType.VOLUME, "where is my location" to FreakyCommandType.DEVICE_INFO,
            "call me maybe song" to FreakyCommandType.MEMORY_SAVE, "call me back later" to FreakyCommandType.MEMORY_SAVE
        ).forEach { (t, wrong) -> assertNotEquals(t, wrong, FreakyCommandHandler.detectCommand(t).type) }
        assertEquals(FreakyCommandType.MEMORY_SAVE, FreakyCommandHandler.detectCommand("call me ravi").type)
        assertEquals(FreakyCommandType.VOLUME, FreakyCommandHandler.detectCommand("mute").type)
        assertEquals(FreakyCommandType.DEVICE_TOGGLE, FreakyCommandHandler.detectCommand("wifi off pannu").type)
    }

    private fun quick(q: String) = FreakyCommandHandler.detectCommand(q).takeIf { it.type == FreakyCommandType.CHAT }?.reply

    @Test
    fun plainSums_giveOnlyTheResult() {
        mapOf(
            "what is 25x4" to "100", "what is 4x4" to "16", "What is 25*4?" to "100", "25 times 4" to "100", "hey freaky what's 7 plus 8" to "15", "what is 18 percent of 2450" to "441",
            "18% of 2,450" to "441", "how much is 144 divided by 12" to "12", "what is 144/12" to "12", "what is 2 + 3 x 4" to "14", "what is (2 + 3) x 4" to "20",
            "2(3+4)" to "14", "what is 10 - (3 - 5)" to "12", "what is ((1+2)*3) / (4-1)" to "3", "what is 10 divided by 3" to "3.333333", "0.1 + 0.2" to "0.3",
            "what is 100 - 250" to "-150", "what is -5 + 3" to "-2", "what is 5 x -3" to "-15", "12,50,000 minus 50,000" to "1200000", "what is 5 divided by 0" to "You can't divide by zero.",
            "what is 5 / (3 - 3)" to "You can't divide by zero.", "what is 5 divided by 0.5" to "10", "what is 7 / 0.05" to "140", "calculate 99999999 times 99999999" to "9999999800000001",
            "25 into 4 evlo" to "100", "2450 la 18 percent evlo" to "441", "25 plus 5 enna" to "30", "25 பெருக்கல் 4 எவ்வளவு" to "100", "12/4=" to "3",
            "square root of 144" to "12", "what is the square root of 2" to "1.414214", "12 squared" to "144", "2 to the power of 10" to "1024", "2^10" to "1024"
        ).forEach { (q, a) -> assertEquals(q, a, quick(q)) }
    }

    @Test
    fun thingsThatOnlyLookLikeSums_areLeftAlone() {
        listOf(
            "what is 24/7", "24x7", "what is 9/11", "98450-12345", "12/5", "call 98450 12345", "what is 3-4-2026", "what is covid 19", "25x4 in calculator", "98450 12345",
            "calculate 55 plus 20 in calculator", "add 5 plus 5 to my notes", "what is 5g", "what is 5G", "iphone 15 plus", "what is 5 plus 5 in tamil", "12", "what is 12", "+91 98450 12345", "(12)", "1.2.3 + 4", "5 +", "2 + + 3"
        ).forEach { q -> assertNull(q, FreakyQuick.answer(q)) }
        assertEquals(FreakyCommandType.UNKNOWN, FreakyCommandHandler.detectCommand("what is the factorial of 5").type) // the AI, not a web search
        assertEquals(FreakyCommandType.WEB_ANSWER, FreakyCommandHandler.detectCommand("what is the bitcoin price").type)
    }

    @Test
    fun weatherHere_isOnlyAWeatherQuestionWithoutAPlace() {
        listOf(
            "weather", "weather here", "will it rain today", "what's the weather like tomorrow?", "how is the weather outside", "do i need an umbrella", "what is the temperature outside",
            "innaiku mazhai varuma", "weather epdi irukku", "இன்னைக்கு மழை வருமா", "weather in my city"
        ).forEach {
            assertTrue(it, FreakyWeather.isHere(it))
            assertEquals(it, FreakyCommandType.WEB_ANSWER, FreakyCommandHandler.detectCommand(it).type)
        }
        listOf(
            "weather in chennai", "ooty weather", "temperature", "rain", "play rain songs", "what is the temperature of the sun", "set temperature to 24", "open weather app", "climate change",
            "phone temperature", "is my location on", "tell amma it will rain today"
        ).forEach { assertEquals(it, false, FreakyWeather.isHere(it)) }
        assertTrue(FreakyWeather.isTomorrow("will it rain tomorrow?"))
        assertTrue(FreakyWeather.isTomorrow("naalaiku mazhai varuma"))
    }

    @Test
    fun cityAnswers_andPositions() {
        listOf("Chennai", "new york", "சென்னை", "Thiruvananthapuram.").forEach { assertTrue(it, FreakyWeather.looksLikeCity(it)) }
        listOf("ok", "thanks", "never mind", "Cancel", "12", "i want to go home now please").forEach { assertEquals(it, false, FreakyWeather.looksLikeCity(it)) }
        assertEquals(13.08, FreakyWeather.rounded(13.082680), 0.0)
        assertEquals(-80.27, FreakyWeather.rounded(-80.270718), 0.0)
        assertEquals(FreakySwitches.LOCATION, FreakySwitches.keyFor("android.permission.ACCESS_COARSE_LOCATION"))
        assertEquals("Location is off in Freaky, you can switch it on in my Settings.", FreakySwitches.offMessage(FreakySwitches.LOCATION))
    }

    @Test
    fun timeAndDate_comeFromThePhone_inTheRightLanguage() {
        val at = java.util.GregorianCalendar(2026, 11, 28, 10, 52).time
        fun a(q: String) = FreakyQuick.answer(q, at)?.reply
        listOf("what time is it", "what's the time now?", "time now", "tell me the time", "current time").forEach { assertEquals(it, "It's 10:52 AM.", a(it)) }
        listOf("enna time ippo", "ippo time enna", "time enna", "ippo mani enna", "mani evlo").forEach { assertEquals(it, "Ippo time 10:52 AM.", a(it)) }
        assertEquals("இப்போ காலை மணி 10:52.", a("இப்போ மணி என்ன"))
        assertEquals("இப்போ காலை மணி 10:52.", FreakyQuick.answer("enna time ippo", at)?.spoken)
        listOf("what is the date today", "what day is it", "today's date").forEach { assertEquals(it, "Today is Monday, 28 December 2026.", a(it)) }
        assertEquals("Innaiku Monday, 28 December 2026.", a("innaiku date enna"))
        listOf(
            "what time is it in london", "time", "what is time", "mani", "what is mani", "call mani", "mani enna pandra", "set time to 5", "how much time is left",
            "what day is diwali", "what is the time complexity of quicksort", "screen time", "what is the date of the match"
        ).filter { it != "what is time" }.forEach { assertNull(it, FreakyQuick.answer(it, at)) }
    }
}
