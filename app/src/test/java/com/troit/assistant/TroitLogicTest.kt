package com.troit.assistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TroitLogicTest {

    @Test
    fun detectCommand_parsesEnglishAndTanglishAppOpen() {
        val en = TroitCommandHandler.detectCommand("Hey Troit, open WhatsApp!")
        assertEquals(TroitCommandType.OPEN_APP, en.type)
        assertEquals("whatsapp", en.appName)

        val tanglish = TroitCommandHandler.detectCommand("troit instagram open pannu da")
        assertEquals(TroitCommandType.OPEN_APP, tanglish.type)
        assertEquals("instagram", tanglish.appName)
    }

    @Test
    fun detectCommand_rejectsBareWordWithoutActionVerb() {
        val bare = TroitCommandHandler.detectCommand("Hey Troit, whatsapp?")
        assertEquals(TroitCommandType.UNKNOWN, bare.type)
    }

    @Test
    fun detectCommand_parsesAlarmTimerFlashlightCallSms() {
        val alarm = TroitCommandHandler.detectCommand("set an alarm for 8:30 pm")
        assertEquals(TroitCommandType.SET_ALARM, alarm.type)
        assertEquals(20, alarm.hour)
        assertEquals(30, alarm.minute)

        val timer = TroitCommandHandler.detectCommand("set a timer for 25 minutes")
        assertEquals(TroitCommandType.SET_TIMER, timer.type)
        assertEquals(1500, timer.durationSeconds)

        val torchOn = TroitCommandHandler.detectCommand("turn on flashlight")
        assertEquals(TroitCommandType.FLASHLIGHT, torchOn.type)
        assertTrue(torchOn.enabled)

        val torchOff = TroitCommandHandler.detectCommand("torch off pannu")
        assertEquals(TroitCommandType.FLASHLIGHT, torchOff.type)
        assertFalse(torchOff.enabled)

        val call = TroitCommandHandler.detectCommand("call +91 98765 43210")
        assertEquals(TroitCommandType.CALL, call.type)
        assertEquals("+919876543210", call.phoneNumber)

        val sms = TroitCommandHandler.detectCommand("send sms to 9876543210 saying running late")
        assertEquals(TroitCommandType.SMS, sms.type)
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
        val alarmResult = TroitGeminiClient.parseStructuredCommand(alarmJson)
        assertTrue(alarmResult is GeminiRouteResult.Success)
        val alarmCmd = (alarmResult as GeminiRouteResult.Success).command
        assertEquals(TroitCommandType.SET_ALARM, alarmCmd.type)
        assertEquals(8, alarmCmd.hour)
        assertEquals(0, alarmCmd.minute)
        assertEquals("Setting your 8 AM alarm.", alarmCmd.reply)

        val chatJson = """{"action":"CHAT","reply":"Tokyo is the capital of Japan."}"""
        val chatResult = TroitGeminiClient.parseStructuredCommand(chatJson) as GeminiRouteResult.Success
        assertEquals(TroitCommandType.CHAT, chatResult.command.type)
        assertEquals("Tokyo is the capital of Japan.", chatResult.command.reply)

        val payload = TroitGeminiClient.buildRequestPayload(
            userInput = "And its population?",
            history = listOf(
                TroitChatMessage(1L, true, "Capital of Japan?"),
                TroitChatMessage(2L, false, "Tokyo is the capital of Japan."),
                TroitChatMessage(3L, false, "Error ignored", isError = true)
            )
        )
        assertTrue(payload.contains("\"role\":\"model\""))
        assertTrue(payload.contains("Capital of Japan?"))
        assertFalse(payload.contains("Error ignored"))
    }

    @Test
    fun detectCommand_parsesDeviceTogglesAndSystemControls() {
        val btOff = TroitCommandHandler.detectCommand("turn off bluetooth")
        assertEquals(TroitCommandType.DEVICE_TOGGLE, btOff.type)
        assertEquals("bluetooth", btOff.target)
        assertFalse(btOff.enabled)

        val btSpacedOn = TroitCommandHandler.detectCommand("turn on blue tooth")
        assertEquals(TroitCommandType.DEVICE_TOGGLE, btSpacedOn.type)
        assertEquals("bluetooth", btSpacedOn.target)
        assertTrue(btSpacedOn.enabled)

        val wifiOn = TroitCommandHandler.detectCommand("switch on wifi")
        assertEquals(TroitCommandType.DEVICE_TOGGLE, wifiOn.type)
        assertEquals("wifi", wifiOn.target)
        assertTrue(wifiOn.enabled)

        val dataOff = TroitCommandHandler.detectCommand("disable mobile data")
        assertEquals(TroitCommandType.DEVICE_TOGGLE, dataOff.type)
        assertEquals("mobile_data", dataOff.target)
        assertFalse(dataOff.enabled)

        val volSet = TroitCommandHandler.detectCommand("set media volume to 65%")
        assertEquals(TroitCommandType.VOLUME, volSet.type)
        assertEquals("media", volSet.target)
        assertEquals("set", volSet.operation)
        assertEquals(65, volSet.levelPercent)

        val brightAuto = TroitCommandHandler.detectCommand("turn on auto brightness")
        assertEquals(TroitCommandType.BRIGHTNESS, brightAuto.type)
        assertEquals("auto", brightAuto.operation)

        val dndOn = TroitCommandHandler.detectCommand("turn on do not disturb")
        assertEquals(TroitCommandType.DND, dndOn.type)
        assertTrue(dndOn.enabled)

        val silent = TroitCommandHandler.detectCommand("put phone on silent mode")
        assertEquals(TroitCommandType.RINGER_MODE, silent.type)
        assertEquals("silent", silent.target)

        val pause = TroitCommandHandler.detectCommand("pause music")
        assertEquals(TroitCommandType.MEDIA, pause.type)
        assertEquals("pause", pause.operation)

        val screenshot = TroitCommandHandler.detectCommand("take a screenshot")
        assertEquals(TroitCommandType.GLOBAL_ACTION, screenshot.type)
        assertEquals("screenshot", screenshot.target)

        val settingsBt = TroitCommandHandler.detectCommand("open bluetooth settings")
        assertEquals(TroitCommandType.OPEN_SETTINGS, settingsBt.type)
        assertEquals("bluetooth", settingsBt.target)

        val callName = TroitCommandHandler.detectCommand("call mom")
        assertEquals(TroitCommandType.CALL, callName.type)
        assertEquals("mom", callName.contactQuery)

        val web = TroitCommandHandler.detectCommand("google weather in chennai")
        assertEquals(TroitCommandType.WEB_SEARCH, web.type)
        assertEquals("weather in chennai", web.target)
    }

    @Test
    fun detectCommand_defersMultiStepAndDescriptiveOpenCommandsToGemini() {
        val multi = TroitCommandHandler.detectCommand("open whatsapp and turn off read receipts")
        assertEquals(TroitCommandType.UNKNOWN, multi.type)

        val ytInBrave = TroitCommandHandler.detectCommand("open YouTube website in brave")
        assertEquals(TroitCommandType.UNKNOWN, ytInBrave.type)

        val ytSearch = TroitCommandHandler.detectCommand("open YouTube and search oru pere varalaru")
        assertEquals(TroitCommandType.YOUTUBE_SEARCH, ytSearch.type)
        assertEquals("oru pere varalaru", ytSearch.message)

        val ytSong = TroitCommandHandler.detectCommand("open thalapathy katcheri song in youtube")
        assertEquals(TroitCommandType.YOUTUBE_SEARCH, ytSong.type)
        assertEquals("thalapathy katcheri song", ytSong.message)

        val qr = TroitCommandHandler.detectCommand("open qr scanner")
        assertEquals(TroitCommandType.QR_SCANNER, qr.type)

        val scanCode = TroitCommandHandler.detectCommand("open scan code")
        assertEquals(TroitCommandType.QR_SCANNER, scanCode.type)

        val wifiInfo = TroitCommandHandler.detectCommand("which wifi is connected now")
        assertEquals(TroitCommandType.WIFI_INFO, wifiInfo.type)

        assertEquals(
            "Heylooow",
            TroitSystemActions.parseWifiNameFromTileLabel("Wi-Fi-ConnectedHeylooow-Signal strength: 4 bars of 4 bars")
        )

        val lockPhone = TroitCommandHandler.detectCommand("lock my phone")
        assertEquals(TroitCommandType.GLOBAL_ACTION, lockPhone.type)
        assertEquals("lock_screen", lockPhone.target)

        val notifHistory = TroitCommandHandler.detectCommand("open notification history")
        assertEquals(TroitCommandType.OPEN_SETTINGS, notifHistory.type)
        assertEquals("notification_history", notifHistory.target)

        val dataUsage = TroitCommandHandler.detectCommand("check data usage today")
        assertEquals(TroitCommandType.OPEN_SETTINGS, dataUsage.type)
        assertEquals("data_usage", dataUsage.target)

        val imgCount = TroitCommandHandler.detectCommand("how many images in my mobile")
        assertEquals(TroitCommandType.MEDIA_COUNT, imgCount.type)
    }

    @Test
    fun geminiParser_parsesDeviceToggleAndUiStepDecision() {
        val toggleJson = """{"action":"DEVICE_TOGGLE","target":"bluetooth","enabled":false,"reply":"Turning off Bluetooth."}"""
        val toggleResult = TroitGeminiClient.parseStructuredCommand(toggleJson) as GeminiRouteResult.Success
        assertEquals(TroitCommandType.DEVICE_TOGGLE, toggleResult.command.type)
        assertEquals("bluetooth", toggleResult.command.target)
        assertFalse(toggleResult.command.enabled)

        val uiJson = """{"action":"UI_TASK","appName":"whatsapp","message":"open whatsapp and mute archived","reply":"Working on it."}"""
        val uiResult = TroitGeminiClient.parseStructuredCommand(uiJson) as GeminiRouteResult.Success
        assertEquals(TroitCommandType.UI_TASK, uiResult.command.type)
        assertEquals("whatsapp", uiResult.command.appName)

        val stepJson = """{"action":"click","nodeIndex":4,"text":"","direction":"down","appName":"","reason":"Tap Settings"}"""
        val stepResult = TroitGeminiClient.parseUiStepDecision(stepJson) as GeminiUiPlanResult.Success
        assertEquals("click", stepResult.step.action)
        assertEquals(4, stepResult.step.nodeIndex)
        assertEquals("Tap Settings", stepResult.step.reason)

        val truncatedWait = """{
  "action": "wait","""
        val waitRecovered = TroitGeminiClient.parseUiStepDecision(truncatedWait) as GeminiUiPlanResult.Success
        assertEquals("wait", waitRecovered.step.action)
    }

    @Test
    fun memoryCommands_captureAndRecallTaughtFacts() {
        val save = TroitCommandHandler.detectCommand("my name is Robinson")
        assertEquals(TroitCommandType.MEMORY_SAVE, save.type)
        assertEquals("name", save.target)
        assertEquals("robinson", save.message)

        val iAm = TroitCommandHandler.detectCommand("i am Robinson")
        assertEquals(TroitCommandType.MEMORY_SAVE, iAm.type)
        assertEquals("name", iAm.target)

        val explicit = TroitCommandHandler.detectCommand("remember that my car is a swift")
        assertEquals(TroitCommandType.MEMORY_SAVE, explicit.type)
        assertEquals("car", explicit.target)
        assertEquals("a swift", explicit.message)

        val recall = TroitCommandHandler.detectCommand("what is my name")
        assertEquals(TroitCommandType.MEMORY_RECALL, recall.type)
        assertEquals("name", recall.target)

        val whoAmI = TroitCommandHandler.detectCommand("who am i")
        assertEquals(TroitCommandType.MEMORY_RECALL, whoAmI.type)
    }

    @Test
    fun factLookups_routeToGroundedSearchNotModelMemory() {
        // The stale-answer case: this must not be answered from training data.
        val cm = TroitCommandHandler.detectCommand("who is cm of tamilnadu")
        assertEquals(TroitCommandType.WEB_ANSWER, cm.type)

        val chairman = TroitCommandHandler.detectCommand("who is chairman of kpr college")
        assertEquals(TroitCommandType.WEB_ANSWER, chairman.type)

        // Questions about Troit or the user are NOT web lookups.
        assertEquals(
            TroitCommandType.UNKNOWN,
            TroitCommandHandler.detectCommand("what's ur name").type
        )
        assertEquals(
            TroitCommandType.MEMORY_RECALL,
            TroitCommandHandler.detectCommand("what is my name").type
        )
    }

    @Test
    fun conversationTitles_readLikeChatGptThreadNames() {
        val short = TroitConversationTitles.titleFor(
            listOf(TroitChatMessage(1, true, "who is cm of tamilnadu"))
        )
        assertEquals("Who is cm of tamilnadu", short)

        val long = TroitConversationTitles.titleFor(
            listOf(
                TroitChatMessage(
                    1, true,
                    "open 2 player game app and choose guess the animal game with bot on hard"
                )
            )
        )
        assertTrue(long.endsWith("…"))
        assertTrue(long.length <= 44)

        // A thread that opens with Troit speaking still gets a name.
        assertEquals(
            "New chat",
            TroitConversationTitles.titleFor(listOf(TroitChatMessage(1, false, "Hello")))
        )
    }

    @Test
    fun wifiSettingsRow_extractsSsidFromConnectedRowOnly() {
        val connected =
            "Heylooow,Wi-Fi,Secure network. 2.4G network. Signal strength: 4 bars/4 bars.,Connected (tap to share)"
        assertEquals("Heylooow", TroitSystemActions.parseWifiNameFromSettingsRow(connected))

        // A nearby, non-connected network must not be reported as the current one.
        val other = "vivo V60e,Wi-Fi,Secure network. 2.4G network. Signal strength: 4 bars/4 bars."
        assertEquals("", TroitSystemActions.parseWifiNameFromSettingsRow(other))

        // The bare status chip is not an SSID.
        assertEquals("", TroitSystemActions.parseWifiNameFromSettingsRow("Connected (tap to share)"))
        assertEquals("", TroitSystemActions.parseWifiNameFromSettingsRow("Scan to connect to Wi-Fi"))
    }

    @Test
    fun encyclopediaQuery_aimsAtTheOfficeNotThePerson() {
        assertEquals(
            "chief minister of Tamil Nadu",
            TroitGeminiClient.normalizeForEncyclopedia("who is cm of tamilnadu")
        )
        assertEquals(
            "prime minister of india",
            TroitGeminiClient.normalizeForEncyclopedia("Who is the PM of India now?")
        )
        assertEquals(
            "chairman of kpr college",
            TroitGeminiClient.normalizeForEncyclopedia("who is chairman of kpr college")
        )
    }

    @Test
    fun webAnswerPayload_asksForProseNotCommandJson() {
        val grounded = JSONObject(
            TroitGeminiClient.buildProseAnswerPayload("who is the prime minister of india", true)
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
            TroitGeminiClient.buildProseAnswerPayload("who is the prime minister of india", false)
        )
        assertFalse(plain.has("tools"))
    }
}
