package com.freaky.assistant

import android.content.Context
import kotlinx.coroutines.CancellationException

sealed class FreakyExecutionOutcome {
    /** [spoken] is an optional separate text for the voice (e.g. Tamil script for Thanglish). */
    data class Completed(val message: String, val spoken: String = "") : FreakyExecutionOutcome()

    /** Freaky needs the user to confirm or pick before it can continue. */
    data class NeedsChoice(val pending: FreakyPendingChoice) : FreakyExecutionOutcome() {
        val message: String get() = pending.question
    }
}

object FreakyActionExecutor {

    suspend fun execute(
        context: Context,
        command: FreakyCommand,
        appManager: FreakyAppManager = FreakyAppManager(context),
        appMatcher: FreakyAppMatcher = FreakyAppMatcher(appManager, FreakyPreferenceManager(context)),
        apiKey: String = "",
        backupApiKey: String = "",
        onProgress: (String) -> Unit = {},
        /** Asked mid-task right before sending a message; false = don't send. */
        confirm: suspend (String) -> Boolean = { true },
        /** Lets Android ask for the approximate location; false = not allowed. */
        askLocation: suspend () -> Boolean = { false }
    ): FreakyExecutionOutcome {
        // Device and OEM APIs throw (SecurityException on a missing permission, vendor
        // RemoteExceptions); without this the whole app dies mid-conversation.
        FreakySwitches.refusal(context, command)?.let { return FreakyExecutionOutcome.Completed(it) }
        FreakySafety.confirmationFor(command)?.let { return FreakyExecutionOutcome.NeedsChoice(it) }
        return try {
            dispatch(context, command, appManager, appMatcher, apiKey, backupApiKey, onProgress, confirm, askLocation)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: SecurityException) {
            FreakyExecutionOutcome.Completed("Error: Permission required.")
        } catch (_: Exception) {
            FreakyExecutionOutcome.Completed("Error: Action failed.")
        }
    }

    private suspend fun dispatch(
        context: Context,
        command: FreakyCommand,
        appManager: FreakyAppManager,
        appMatcher: FreakyAppMatcher,
        apiKey: String,
        backupApiKey: String,
        onProgress: (String) -> Unit,
        confirm: suspend (String) -> Boolean,
        askLocation: suspend () -> Boolean
    ): FreakyExecutionOutcome {
        return when (command.type) {
            FreakyCommandType.OPEN_APP -> executeOpenApp(command, appManager, appMatcher)
            FreakyCommandType.SET_ALARM -> finish(
                FreakySystemActions.setAlarm(context, command.hour, command.minute, command.message),
                command.reply
            )
            FreakyCommandType.SET_TIMER -> finish(
                FreakySystemActions.setTimer(context, command.durationSeconds, command.message),
                command.reply
            )
            FreakyCommandType.FLASHLIGHT -> finish(
                FreakySystemActions.setFlashlight(context, command.enabled),
                command.reply
            )
            FreakyCommandType.DEVICE_TOGGLE -> finish(
                FreakySystemActions.toggleDeviceSetting(context, command.target, command.enabled),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            FreakyCommandType.VOLUME -> finish(
                FreakySystemActions.adjustVolume(
                    context = context,
                    streamName = command.target,
                    operation = command.operation,
                    levelPercent = command.levelPercent
                ),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            FreakyCommandType.BRIGHTNESS -> finish(
                FreakySystemActions.setBrightness(
                    context = context,
                    operation = command.operation,
                    levelPercent = command.levelPercent
                ),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            FreakyCommandType.DND -> finish(
                FreakySystemActions.setDoNotDisturb(context, command.enabled),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            FreakyCommandType.RINGER_MODE -> finish(
                FreakySystemActions.setRingerMode(context, command.target),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            FreakyCommandType.MEDIA -> finish(
                FreakySystemActions.controlMedia(context, command.operation),
                command.reply
            )
            FreakyCommandType.SYSTEM_UPDATE_CHECK -> {
                val direct = FreakySystemActions.checkSystemUpdate(context, apiKey, backupApiKey, onProgress)
                if (direct.success) {
                    FreakyExecutionOutcome.Completed(direct.message)
                } else {
                    val outcome = FreakyAutomationAgent.runTask(
                        context = context,
                        goal = command.message,
                        apiKey = apiKey,
                        backupApiKey = backupApiKey,
                        initialAppHint = "settings",
                        appManager = appManager,
                        appMatcher = appMatcher,
                        onProgress = onProgress,
                        confirmSend = confirm
                    )
                    FreakyExecutionOutcome.Completed(outcome.message)
                }
            }
            FreakyCommandType.READ_APP_UNREAD -> finish(
                FreakySystemActions.summarizeUnreadInApp(
                    context = context,
                    appName = command.appName,
                    appMatcher = appMatcher,
                    appManager = appManager,
                    apiKey = apiKey,
                    backupApiKey = backupApiKey,
                    onProgress = onProgress
                ),
                preferOutcomeMessage = true
            )
            FreakyCommandType.SCREEN_RECORD -> finish(
                FreakySystemActions.toggleScreenRecording(context, command.enabled),
                preferOutcomeMessage = true
            )
            FreakyCommandType.GLOBAL_ACTION -> finish(
                run {
                    // Let Freaky's own card/keyboard leave the screen so the screenshot shows
                    // what the user was looking at, not Freaky.
                    if (command.target == "screenshot") kotlinx.coroutines.delay(750L)
                    FreakySystemActions.executeGlobalAction(context, command.target)
                },
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            FreakyCommandType.OPEN_SETTINGS -> finish(
                FreakySystemActions.openSettingsPage(context, command.target),
                command.reply
            )
            FreakyCommandType.YOUTUBE_SEARCH -> finish(
                FreakySystemActions.searchInYouTubeApp(context, command.message, appManager),
                command.reply
            )
            FreakyCommandType.WEB_ANSWER -> finish(
                if (FreakySystemActions.checkNetworkQuality(context) == NetworkQuality.OFFLINE) {
                    SystemActionOutcome(false, "There's no internet right now, so I can't look that up. Calls, alarms and opening apps still work.")
                } else if (FreakyWeather.isHere(command.target)) {
                    FreakyWeather.answerHere(context, command.target, askLocation)
                } else FreakyGeminiClient.searchAndAnswerInBackground(command.target, apiKey, backupApiKey),
                preferOutcomeMessage = true
            )
            FreakyCommandType.SAVE_CONTACT -> FreakyExecutionOutcome.Completed(
                FreakySystemActions.saveContact(context, command.contactQuery, command.phoneNumber).message
            )
            FreakyCommandType.SCREEN_TIMEOUT -> FreakyExecutionOutcome.Completed(
                FreakySystemActions.setScreenTimeout(context, command.durationSeconds).message
            )
            FreakyCommandType.MEMORY_SAVE -> {
                FreakyMemoryStore(context).remember(command.target, command.message)
                FreakyExecutionOutcome.Completed(
                    "Got it. I'll remember your ${command.target} is ${command.message}."
                )
            }
            FreakyCommandType.LEARN_PROCEDURE -> {
                val topic = command.target.ifBlank { "this workflow" }
                FreakyMemoryStore(context).rememberProcedure(topic, command.message)
                FreakyExecutionOutcome.Completed(
                    "Got it. I'll remember that for $topic and use it next time."
                )
            }
            FreakyCommandType.MEMORY_RECALL -> {
                val store = FreakyMemoryStore(context)
                if (command.target.isBlank()) {
                    val facts = store.allFacts()
                    FreakyExecutionOutcome.Completed(
                        if (facts.isEmpty()) {
                            "You haven't told me anything about yourself yet."
                        } else {
                            "Here's what I remember: " +
                                facts.joinToString("; ") { "your ${it.key} is ${it.value}" } + "."
                        }
                    )
                } else {
                    val value = store.recall(command.target)
                    FreakyExecutionOutcome.Completed(
                        if (value.isNullOrBlank()) {
                            "You haven't told me your ${command.target} yet."
                        } else {
                            "Your ${command.target} is $value."
                        }
                    )
                }
            }
            FreakyCommandType.MEMORY_FORGET -> FreakyExecutionOutcome.Completed(
                if (FreakyMemoryStore(context).forget(command.target)) {
                    "Okay, I've forgotten your ${command.target}."
                } else {
                    "I don't have your ${command.target} saved."
                }
            )
            FreakyCommandType.DEVICE_INFO -> finish(
                FreakySystemActions.deviceInfo(context, command.target),
                preferOutcomeMessage = true
            )
            FreakyCommandType.WIFI_INFO -> finish(
                FreakySystemActions.getConnectedWifiInfo(context),
                preferOutcomeMessage = true
            )
            FreakyCommandType.QR_SCANNER -> finish(
                FreakySystemActions.openQrScanner(context),
                preferOutcomeMessage = true
            )
            FreakyCommandType.WEB_SEARCH -> finish(
                FreakySystemActions.webSearchOrOpenUrl(
                    context = context,
                    queryOrUrl = command.target,
                    appHint = command.appName,
                    appMatcher = appMatcher
                ),
                command.reply
            )
            FreakyCommandType.MEDIA_COUNT -> finish(
                FreakySystemActions.countDeviceImages(context),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            FreakyCommandType.EMAIL -> finish(
                FreakySystemActions.composeEmail(
                    context = context,
                    recipient = command.target,
                    subject = command.title,
                    body = command.message
                ),
                command.reply
            )
            FreakyCommandType.CALENDAR_EVENT -> finish(
                FreakySystemActions.createCalendarEvent(
                    context = context,
                    title = command.title,
                    location = command.location,
                    description = command.message
                ),
                command.reply
            )
            FreakyCommandType.TAKE_PHOTO -> finish(
                FreakySystemActions.openCamera(context, videoMode = command.enabled),
                command.reply
            )
            FreakyCommandType.CALL -> {
                disambiguateContact(context, command, verb = "call")?.let { return it }
                finish(
                    FreakySystemActions.dialNumber(
                        context = context,
                        phoneNumber = command.phoneNumber,
                        contactQuery = command.contactQuery
                    ),
                    preferOutcomeMessage = true,
                    plannedReply = command.reply
                )
            }
            FreakyCommandType.WHATSAPP_SELF -> {
                val direct = FreakySystemActions.openWhatsAppSelfChat(context)
                if (direct.success) {
                    FreakyExecutionOutcome.Completed(direct.message)
                } else {
                    onProgress("Finding your own chat in WhatsApp...")
                    val outcome = FreakyAutomationAgent.runTask(
                        context = context,
                        goal = FreakySystemActions.WHATSAPP_SELF_CHAT_GOAL,
                        apiKey = apiKey,
                        backupApiKey = backupApiKey,
                        initialAppHint = "whatsapp",
                        appManager = appManager,
                        appMatcher = appMatcher,
                        onProgress = onProgress,
                        confirmSend = confirm
                    )
                    // Trust the chat's title, not the AI: a group called "You" looks right to it.
                    val rightChat = FreakyAccessibilityService.instance?.captureScreenState()
                        ?.let { FreakyAutomationAgent.isOwnChatOpen(it) } == true
                    FreakyExecutionOutcome.Completed(
                        if (outcome.success && outcome.message != FreakyAutomationAgent.OWN_CHAT_OPENED && !rightChat) {
                            FreakyRouteStore.forget(context, FreakySystemActions.WHATSAPP_SELF_CHAT_GOAL)
                            FreakyAutomationAgent.OWN_CHAT_NOT_FOUND
                        } else {
                            outcome.message
                        }
                    )
                }
            }
            FreakyCommandType.SMS -> {
                disambiguateContact(context, command, verb = "message")?.let { return it }
                finish(
                FreakySystemActions.composeSms(
                    context = context,
                    phoneNumber = command.phoneNumber,
                    message = command.message,
                    contactQuery = command.contactQuery
                ),
                preferOutcomeMessage = true,
                plannedReply = command.reply
                )
            }
            FreakyCommandType.READ_NOTIFICATIONS -> finish(
                FreakyNotificationListenerService.readSummarizedMessages(
                    context = context,
                    filter = command.target,
                    apiKey = apiKey,
                    backupApiKey = backupApiKey
                ),
                preferOutcomeMessage = true
            )
            FreakyCommandType.REPLY_NOTIFICATION -> finish(
                FreakyNotificationListenerService.replyToRecentMessage(
                    context = context,
                    targetFilter = command.target,
                    replyText = command.message
                ),
                preferOutcomeMessage = true
            )
            FreakyCommandType.WAKE_WORD -> finish(
                FreakySystemActions.setWakeWordListening(context, command.enabled),
                preferOutcomeMessage = true
            )
            FreakyCommandType.UI_TASK -> {
                val goal = command.message.ifBlank { command.reply }
                val outcome = FreakyAutomationAgent.runTask(
                    context = context,
                    goal = goal,
                    apiKey = apiKey,
                    backupApiKey = backupApiKey,
                    initialAppHint = command.appName,
                    appManager = appManager,
                    appMatcher = appMatcher,
                    onProgress = onProgress,
                    confirmSend = confirm
                )
                FreakyExecutionOutcome.Completed(outcome.message)
            }
            FreakyCommandType.OFFSCREEN_TASK -> {
                val goal = command.message.ifBlank { command.reply }
                // Messages go on-screen, where Freaky can show the text and ask before sending.
                val outcome = if (FreakyAutomationAgent.needsSend(goal)) FreakyAutomationAgent.runTask(
                    context = context,
                    goal = goal,
                    apiKey = apiKey,
                    backupApiKey = backupApiKey,
                    initialAppHint = command.appName,
                    appManager = appManager,
                    appMatcher = appMatcher,
                    onProgress = onProgress,
                    confirmSend = confirm
                ) else FreakyAutomationAgent.runOffscreenTask(
                    context = context,
                    goal = goal,
                    apiKey = apiKey,
                    backupApiKey = backupApiKey,
                    initialAppHint = command.appName,
                    appManager = appManager,
                    appMatcher = appMatcher,
                    onProgress = onProgress
                )
                FreakyExecutionOutcome.Completed(outcome.message)
            }
            FreakyCommandType.CHAT -> FreakyExecutionOutcome.Completed(
                command.reply.ifBlank { "I didn't catch a response." },
                spoken = command.spoken
            )
            FreakyCommandType.UNKNOWN -> FreakyExecutionOutcome.Completed(
                "I didn't understand that command."
            )
        }
    }

    private fun finish(
        outcome: SystemActionOutcome,
        plannedReply: String = "",
        preferOutcomeMessage: Boolean = false
    ): FreakyExecutionOutcome {
        val text = if (!outcome.success || preferOutcomeMessage || plannedReply.isBlank()) {
            outcome.message
        } else {
            plannedReply
        }
        return FreakyExecutionOutcome.Completed(text)
    }

    private fun executeOpenApp(
        command: FreakyCommand,
        appManager: FreakyAppManager,
        appMatcher: FreakyAppMatcher
    ): FreakyExecutionOutcome {
        val result = appMatcher.match(command.appName)
        return when (result.type) {
            AppMatchType.DIRECT -> {
                val app = result.apps.firstOrNull()
                    ?: return FreakyExecutionOutcome.Completed("I couldn't identify that app.")
                if (appManager.launchApp(app)) {
                    FreakyExecutionOutcome.Completed("Opening ${app.name}")
                } else {
                    FreakyExecutionOutcome.Completed("I couldn't open ${app.name}.")
                }
            }
            AppMatchType.SUGGESTION -> {
                val app = result.apps.firstOrNull()
                    ?: return FreakyExecutionOutcome.Completed(result.message)
                if (app.name.equals(FreakyCommandHandler.normalizeAppQuery(command.appName), ignoreCase = true) &&
                    appManager.launchApp(app)
                ) {
                    FreakyExecutionOutcome.Completed("Opening ${app.name}")
                } else {
                    confirmOpen(app)
                }
            }
            AppMatchType.MULTIPLE -> FreakyExecutionOutcome.NeedsChoice(
                FreakyPendingChoice(
                    question = result.message,
                    isConfirmation = false,
                    choices = result.apps.take(6).map { app ->
                        FreakyChoice(label = app.name, action = FreakyChoiceAction.LaunchApp(app))
                    } + FreakyChoice(label = "Cancel", action = FreakyChoiceAction.Cancel)
                )
            )
            AppMatchType.NOT_FOUND -> FreakyExecutionOutcome.Completed(result.message)
        }
    }

    private fun confirmOpen(app: FreakyApp) = FreakyExecutionOutcome.NeedsChoice(
        FreakyPendingChoice(
            question = "Do you want me to open ${app.name}?",
            isConfirmation = true,
            choices = listOf(
                FreakyChoice(
                    label = "Open",
                    action = FreakyChoiceAction.LaunchApp(app),
                    style = FreakyChoiceStyle.PRIMARY
                ),
                FreakyChoice(label = "No", action = FreakyChoiceAction.Cancel)
            )
        )
    )

    /**
     * "Call Arun" with three Aruns in Contacts must not silently ring the first one. When the
     * name matches several people, ask which one. When it matches one person only loosely
     * (e.g. "call mom" -> "Mom Office"), confirm first. An exact single match goes straight through.
     */
    private fun disambiguateContact(
        context: Context,
        command: FreakyCommand,
        verb: String
    ): FreakyExecutionOutcome? {
        if (command.phoneNumber.isNotBlank() || command.contactQuery.isBlank() || command.confirmed) return null
        val matches = FreakySystemActions.findContacts(context, command.contactQuery)
        if (matches.isEmpty()) return null // dialNumber/composeSms explain "not found" / permission.
        val query = command.contactQuery.trim()
        fun runFor(contact: ResolvedContact) = FreakyChoiceAction.Run(
            command.copy(phoneNumber = contact.phoneNumber, contactQuery = contact.displayName, confirmed = true)
        )
        if (matches.size == 1) {
            val only = matches.first()
            if (only.displayName.equals(query, ignoreCase = true)) return null
            return FreakyExecutionOutcome.NeedsChoice(
                FreakyPendingChoice(
                    question = "Did you mean ${only.displayName}? Should I $verb them?",
                    isConfirmation = true,
                    choices = listOf(
                        FreakyChoice(
                            label = if (verb == "call") "Call" else "Message",
                            detail = only.phoneNumber,
                            action = runFor(only),
                            style = FreakyChoiceStyle.PRIMARY
                        ),
                        FreakyChoice(label = "No", action = FreakyChoiceAction.Cancel)
                    )
                )
            )
        }
        val shown = matches.take(5)
        val distinctNames = shown.map { it.displayName }.distinct()
        val names = if (distinctNames.size <= 3) {
            distinctNames.joinToString(", ")
        } else {
            distinctNames.take(3).joinToString(", ") + " and ${matches.size - 3} more"
        }
        return FreakyExecutionOutcome.NeedsChoice(
            FreakyPendingChoice(
                question = "I found ${matches.size} contacts matching \"$query\": $names. Who should I $verb?",
                isConfirmation = false,
                choices = shown.map { contact ->
                    FreakyChoice(
                        label = contact.displayName,
                        detail = contact.phoneNumber,
                        action = runFor(contact),
                        voiceAliases = listOf(contact.phoneNumber.takeLast(4))
                    )
                } + FreakyChoice(label = "Cancel", action = FreakyChoiceAction.Cancel)
            )
        )
    }
}
