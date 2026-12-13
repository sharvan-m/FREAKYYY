package com.freaky.assistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        val wirelessAndWifi = FreakyCommandHandler.detectCommand(
            "open wireless debugging and wifi setting in settings app"
        )
        assertEquals(FreakyCommandType.UNKNOWN, wirelessAndWifi.type)

        val wirelessOnly = FreakyCommandHandler.detectCommand("open wireless debugging in settings")
        assertEquals(FreakyCommandType.UNKNOWN, wirelessOnly.type)

        FreakyGeminiClient.resetModelCooldownsForTest()
        val ordered = FreakyGeminiClient.orderedModelsForKey("AIzaTestKey123456")
        assertTrue(ordered.contains("gemini-3.5-flash-lite"))
        assertTrue(ordered.contains("gemini-2.5-flash-lite"))
        assertTrue(ordered.contains("gemini-2.5-flash"))
        assertTrue(ordered.size >= 7)
    }
}
