package com.freaky.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreakyChoiceTest {

    private fun call(name: String, number: String) = FreakyChoice(
        label = name,
        detail = number,
        action = FreakyChoiceAction.Run(FreakyCommand(FreakyCommandType.CALL, phoneNumber = number, contactQuery = name, confirmed = true))
    )

    private val people = FreakyPendingChoice(
        question = "Who should I call?",
        isConfirmation = false,
        choices = listOf(
            call("Arun Kumar", "+91 98765 43210"),
            call("Arun College", "+91 91234 56789"),
            call("Arun Office", "+91 99887 76655"),
            FreakyChoice("Cancel", action = FreakyChoiceAction.Cancel)
        )
    )

    private val confirm = FreakyPendingChoice.confirm(
        "Send \"hi\" as a reply to Mom?",
        FreakyCommand(FreakyCommandType.REPLY_NOTIFICATION, target = "Mom", message = "hi")
    )

    @Test
    fun resolvesContactByName() {
        assertEquals("Arun College", FreakyChoiceResolver.resolve("arun college", people)?.label)
        assertEquals("Arun Office", FreakyChoiceResolver.resolve("the office one", people)?.label)
        assertEquals("Arun Kumar", FreakyChoiceResolver.resolve("Kumar", people)?.label)
    }

    @Test
    fun resolvesContactByOrdinal() {
        assertEquals("Arun College", FreakyChoiceResolver.resolve("the second one", people)?.label)
        assertEquals("Arun Kumar", FreakyChoiceResolver.resolve("first", people)?.label)
        assertEquals("Arun Office", FreakyChoiceResolver.resolve("last one", people)?.label)
        assertEquals("Arun Office", FreakyChoiceResolver.resolve("number 3", people)?.label)
    }

    @Test
    fun ambiguousNameIsNotGuessed() {
        // "Arun" matches all three equally - Freaky must ask again, not pick one.
        assertNull(FreakyChoiceResolver.resolve("arun", people))
    }

    @Test
    fun cancelWordsCancel() {
        assertTrue(FreakyChoiceResolver.resolve("cancel", people)?.action is FreakyChoiceAction.Cancel)
        assertTrue(FreakyChoiceResolver.resolve("no", confirm)?.action is FreakyChoiceAction.Cancel)
        assertTrue(FreakyChoiceResolver.resolve("venda", confirm)?.action is FreakyChoiceAction.Cancel)
    }

    @Test
    fun yesConfirmsAndMarksCommandConfirmed() {
        val picked = FreakyChoiceResolver.resolve("yes please", confirm)
        val run = picked?.action as? FreakyChoiceAction.Run
        assertNotNull(run)
        assertTrue(run!!.command.confirmed)
        assertNotNull(FreakyChoiceResolver.resolve("go ahead", confirm))
        assertNotNull(FreakyChoiceResolver.resolve("haan", confirm))
    }

    @Test
    fun safetyAsksBeforeSensitiveActions() {
        assertNotNull(FreakySafety.confirmationFor(FreakyCommand(FreakyCommandType.REPLY_NOTIFICATION, target = "Mom", message = "ok")))
        assertNotNull(FreakySafety.confirmationFor(FreakyCommand(FreakyCommandType.UI_TASK, message = "delete the last photo in gallery")))
        // Sending is confirmed at the moment of tapping Send, not before the task starts.
        assertNull(FreakySafety.confirmationFor(FreakyCommand(FreakyCommandType.UI_TASK, message = "send hi to Ravi on WhatsApp")))
        assertNull(FreakySafety.confirmationFor(FreakyCommand(FreakyCommandType.UI_TASK, message = "open messages and read unread chats")))
        assertNotNull(FreakySafety.confirmationFor(FreakyCommand(FreakyCommandType.DEVICE_TOGGLE, target = "airplane_mode", enabled = true)))
        // Already approved, or harmless:
        assertNull(FreakySafety.confirmationFor(FreakyCommand(FreakyCommandType.UI_TASK, message = "send hi", confirmed = true)))
        assertNull(FreakySafety.confirmationFor(FreakyCommand(FreakyCommandType.UI_TASK, message = "open youtube and search lofi")))
        assertNull(FreakySafety.confirmationFor(FreakyCommand(FreakyCommandType.FLASHLIGHT, enabled = true)))
    }

    @Test
    fun detectsWhatsAppSelfChat() {
        listOf(
            "open my account in whatsapp",
            "Hey Freaky, open my chat on WhatsApp",
            "open whatsapp my account",
            "my whatsapp chat",
            "show me my own chat in whatsapp"
        ).forEach { phrase ->
            assertEquals(phrase, FreakyCommandType.WHATSAPP_SELF, FreakyCommandHandler.detectCommand(phrase).type)
        }
        // Opening the app itself is still a plain app open.
        assertEquals(FreakyCommandType.OPEN_APP, FreakyCommandHandler.detectCommand("open whatsapp").type)
    }

    @Test
    fun detectsCallPhrasings() {
        listOf(
            "call arun" to "arun",
            "call to arun kumar" to "arun kumar",
            "make a call to amma" to "amma",
            "arun ku call pannu" to "arun",
            "call mom now" to "mom"
        ).forEach { (phrase, who) ->
            val cmd = FreakyCommandHandler.detectCommand(phrase)
            assertEquals(phrase, FreakyCommandType.CALL, cmd.type)
            assertEquals(phrase, who, cmd.contactQuery)
        }
    }

    @Test
    fun extractsAccountSwitchTarget() {
        assertEquals("sharvan.m", FreakyAutomationAgent.accountSwitchTarget("switch to my other instagram account sharvan.m"))
        assertEquals("freaky_dev", FreakyAutomationAgent.accountSwitchTarget("open instagram and switch account to @freaky_dev"))
        assertNull(FreakyAutomationAgent.accountSwitchTarget("switch to my other account"))
        assertNull(FreakyAutomationAgent.accountSwitchTarget("open instagram and like the first post"))
    }

    @Test
    fun compoundAppRequestGoesToAi() {
        val cmd = FreakyCommandHandler.detectCommand("open messages app I mean the Google messages and read the unread messages")
        assertTrue(cmd.type != FreakyCommandType.OPEN_APP)
    }

    @Test
    fun detectsScreenRecording() {
        assertEquals(FreakyCommandType.SCREEN_RECORD, FreakyCommandHandler.detectCommand("start screen recording").type)
        val stop = FreakyCommandHandler.detectCommand("stop screen recording")
        assertEquals(FreakyCommandType.SCREEN_RECORD, stop.type)
        assertTrue(!stop.enabled)
    }

    @Test
    fun tamilYesNoAnswers() {
        assertTrue(FreakyChoiceResolver.resolve("சரி", confirm)?.action is FreakyChoiceAction.Run)
        assertTrue(FreakyChoiceResolver.resolve("வேண்டாம்", confirm)?.action is FreakyChoiceAction.Cancel)
    }

    @Test
    fun detectsUnreadSummaryRequests() {
        val a = FreakyCommandHandler.detectCommand("open messages app and tell me summary of unread messages")
        assertEquals(FreakyCommandType.READ_APP_UNREAD, a.type)
        assertEquals("messages", a.appName)
        val b = FreakyCommandHandler.detectCommand("summarise my unread whatsapp chats")
        assertEquals(FreakyCommandType.READ_APP_UNREAD, b.type)
        assertEquals("whatsapp", b.appName)
    }

    @Test
    fun harmlessSearchDoesNotAsk() {
        val cmd = FreakyCommand(FreakyCommandType.UI_TASK, message = "Open Android Settings, tap 'Search settings', type 'system update', and open the best matching result.")
        assertNull(FreakySafety.confirmationFor(cmd))
        assertNotNull(FreakySafety.confirmationFor(FreakyCommand(FreakyCommandType.UI_TASK, message = "report this account on instagram")))
    }

    @Test
    fun thanglishDetection() {
        assertTrue(FreakyLanguage.looksThanglish("Sari da, alarm 6 mani ku vechiten"))
        assertTrue(!FreakyLanguage.looksThanglish("The weather today is sunny and warm."))
    }

    @Test
    fun routeMatchingBySimilarWording() {
        val a = "check for system update in settings"
        assertTrue(FreakyRouteStore.similarity(a, "open settings and check for system updates") >= 0.75)
        assertTrue(FreakyRouteStore.similarity(a, "hey freaky check system update in settings please") >= 0.75)
        assertTrue(FreakyRouteStore.similarity(a, "turn on wifi in settings") < 0.75)
    }

    @Test
    fun savesCopiedNumberAsContactNotMemory() {
        val c = FreakyCommandHandler.detectCommand("save that number in my contacts as Thambi")
        assertEquals(FreakyCommandType.SAVE_CONTACT, c.type)
        assertEquals("thambi", c.contactQuery)
        assertEquals("", c.phoneNumber)
        val d = FreakyCommandHandler.detectCommand("save 98400 12345 as Ravi")
        assertEquals(FreakyCommandType.SAVE_CONTACT, d.type)
        assertEquals("9840012345", d.phoneNumber)
        assertEquals("+919840012345", FreakySystemActions.extractPhoneNumber("call +91 98400-12345 now"))
    }

    @Test
    fun screenTimeoutIsDirect() {
        val c = FreakyCommandHandler.detectCommand("charge sleep timer of phone to 2 minute in settings")
        assertEquals(FreakyCommandType.SCREEN_TIMEOUT, c.type)
        assertEquals(120, c.durationSeconds)
        assertEquals(30, FreakyCommandHandler.detectCommand("set screen timeout to 30 seconds").durationSeconds)
    }

    private fun sendQuestion() = FreakyPendingChoice(
        question = "Should I send it?",
        isConfirmation = true,
        choices = kotlinx.coroutines.CompletableDeferred<Boolean>().let { a ->
            listOf(
                FreakyChoice("Send", action = FreakyChoiceAction.Resolve(a, true)),
                FreakyChoice("Don't send", action = FreakyChoiceAction.Resolve(a, false))
            )
        }
    )

    @Test
    fun midTaskSendQuestion_understandsNo() {
        for (no in listOf("no", "don't send", "Don't send it", "no don't", "I don't want to send it", "please do not send it", "venda", "cancel", "stop")) {
            assertEquals(no, "Don't send", FreakyChoiceResolver.resolve(no, sendQuestion())?.label)
        }
        for (yes in listOf("yes", "send", "send it", "yes send it now", "okay send it", "please send", "yeah go ahead and send that", "aama anuppu")) {
            assertEquals(yes, "Send", FreakyChoiceResolver.resolve(yes, sendQuestion())?.label)
        }
        assertTrue(sendQuestion().holdsTask)
        assertTrue(!confirm.holdsTask)
    }

    @Test
    fun newRequest_isNotPermission() {
        for (other in listOf("send hi to Ravi", "open youtube", "ok open youtube", "call Arun", "please open instagram")) {
            assertNull(other, FreakyChoiceResolver.resolve(other, confirm))
        }
    }
}
