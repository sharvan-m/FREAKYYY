package com.troit.assistant

import android.content.Context
import kotlinx.coroutines.CancellationException

sealed class TroitExecutionOutcome {
    data class Completed(val message: String) : TroitExecutionOutcome()
    data class NeedsConfirmation(val app: TroitApp, val message: String) : TroitExecutionOutcome()
    data class NeedsSelection(val apps: List<TroitApp>, val message: String) : TroitExecutionOutcome()
}

object TroitActionExecutor {

    suspend fun execute(
        context: Context,
        command: TroitCommand,
        appManager: TroitAppManager = TroitAppManager(context),
        appMatcher: TroitAppMatcher = TroitAppMatcher(appManager, TroitPreferenceManager(context)),
        apiKey: String = "",
        backupApiKey: String = "",
        onProgress: (String) -> Unit = {}
    ): TroitExecutionOutcome {
        // Device and OEM APIs throw (SecurityException on a missing permission, vendor
        // RemoteExceptions); without this the whole app dies mid-conversation.
        return try {
            dispatch(context, command, appManager, appMatcher, apiKey, backupApiKey, onProgress)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: SecurityException) {
            TroitExecutionOutcome.Completed(
                "Android blocked that action because Troit is missing a permission for it."
            )
        } catch (e: Exception) {
            TroitExecutionOutcome.Completed(
                "That action failed on this device: ${e.message ?: "unknown error"}"
            )
        }
    }

    private suspend fun dispatch(
        context: Context,
        command: TroitCommand,
        appManager: TroitAppManager,
        appMatcher: TroitAppMatcher,
        apiKey: String,
        backupApiKey: String,
        onProgress: (String) -> Unit
    ): TroitExecutionOutcome {
        return when (command.type) {
            TroitCommandType.OPEN_APP -> executeOpenApp(command, appManager, appMatcher)
            TroitCommandType.SET_ALARM -> finish(
                TroitSystemActions.setAlarm(context, command.hour, command.minute, command.message),
                command.reply
            )
            TroitCommandType.SET_TIMER -> finish(
                TroitSystemActions.setTimer(context, command.durationSeconds, command.message),
                command.reply
            )
            TroitCommandType.FLASHLIGHT -> finish(
                TroitSystemActions.setFlashlight(context, command.enabled),
                command.reply
            )
            TroitCommandType.DEVICE_TOGGLE -> finish(
                TroitSystemActions.toggleDeviceSetting(context, command.target, command.enabled),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            TroitCommandType.VOLUME -> finish(
                TroitSystemActions.adjustVolume(
                    context = context,
                    streamName = command.target,
                    operation = command.operation,
                    levelPercent = command.levelPercent
                ),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            TroitCommandType.BRIGHTNESS -> finish(
                TroitSystemActions.setBrightness(
                    context = context,
                    operation = command.operation,
                    levelPercent = command.levelPercent
                ),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            TroitCommandType.DND -> finish(
                TroitSystemActions.setDoNotDisturb(context, command.enabled),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            TroitCommandType.RINGER_MODE -> finish(
                TroitSystemActions.setRingerMode(context, command.target),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            TroitCommandType.MEDIA -> finish(
                TroitSystemActions.controlMedia(context, command.operation),
                command.reply
            )
            TroitCommandType.GLOBAL_ACTION -> finish(
                TroitSystemActions.executeGlobalAction(context, command.target),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            TroitCommandType.OPEN_SETTINGS -> finish(
                TroitSystemActions.openSettingsPage(context, command.target),
                command.reply
            )
            TroitCommandType.YOUTUBE_SEARCH -> finish(
                TroitSystemActions.searchInYouTubeApp(context, command.message, appManager),
                command.reply
            )
            TroitCommandType.WEB_ANSWER -> finish(
                TroitGeminiClient.searchAndAnswerInBackground(command.target, apiKey, backupApiKey),
                preferOutcomeMessage = true
            )
            TroitCommandType.MEMORY_SAVE -> {
                TroitMemoryStore(context).remember(command.target, command.message)
                TroitExecutionOutcome.Completed(
                    "Got it. I'll remember your ${command.target} is ${command.message}."
                )
            }
            TroitCommandType.MEMORY_RECALL -> {
                val store = TroitMemoryStore(context)
                if (command.target.isBlank()) {
                    val facts = store.allFacts()
                    TroitExecutionOutcome.Completed(
                        if (facts.isEmpty()) {
                            "You haven't told me anything about yourself yet."
                        } else {
                            "Here's what I remember: " +
                                facts.joinToString("; ") { "your ${it.key} is ${it.value}" } + "."
                        }
                    )
                } else {
                    val value = store.recall(command.target)
                    TroitExecutionOutcome.Completed(
                        if (value.isNullOrBlank()) {
                            "You haven't told me your ${command.target} yet."
                        } else {
                            "Your ${command.target} is $value."
                        }
                    )
                }
            }
            TroitCommandType.WIFI_INFO -> finish(
                TroitSystemActions.getConnectedWifiInfo(context),
                preferOutcomeMessage = true
            )
            TroitCommandType.QR_SCANNER -> finish(
                TroitSystemActions.openQrScanner(context),
                preferOutcomeMessage = true
            )
            TroitCommandType.WEB_SEARCH -> finish(
                TroitSystemActions.webSearchOrOpenUrl(
                    context = context,
                    queryOrUrl = command.target,
                    appHint = command.appName,
                    appMatcher = appMatcher
                ),
                command.reply
            )
            TroitCommandType.MEDIA_COUNT -> finish(
                TroitSystemActions.countDeviceImages(context),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            TroitCommandType.EMAIL -> finish(
                TroitSystemActions.composeEmail(
                    context = context,
                    recipient = command.target,
                    subject = command.title,
                    body = command.message
                ),
                command.reply
            )
            TroitCommandType.CALENDAR_EVENT -> finish(
                TroitSystemActions.createCalendarEvent(
                    context = context,
                    title = command.title,
                    location = command.location,
                    description = command.message
                ),
                command.reply
            )
            TroitCommandType.TAKE_PHOTO -> finish(
                TroitSystemActions.openCamera(context, videoMode = command.enabled),
                command.reply
            )
            TroitCommandType.CALL -> finish(
                TroitSystemActions.dialNumber(
                    context = context,
                    phoneNumber = command.phoneNumber,
                    contactQuery = command.contactQuery
                ),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            TroitCommandType.SMS -> finish(
                TroitSystemActions.composeSms(
                    context = context,
                    phoneNumber = command.phoneNumber,
                    message = command.message,
                    contactQuery = command.contactQuery
                ),
                preferOutcomeMessage = true,
                plannedReply = command.reply
            )
            TroitCommandType.UI_TASK -> {
                val goal = command.message.ifBlank { command.reply }
                val outcome = TroitAutomationAgent.runTask(
                    context = context,
                    goal = goal,
                    apiKey = apiKey,
                    backupApiKey = backupApiKey,
                    initialAppHint = command.appName,
                    appManager = appManager,
                    appMatcher = appMatcher,
                    onProgress = onProgress
                )
                TroitExecutionOutcome.Completed(outcome.message)
            }
            TroitCommandType.CHAT -> TroitExecutionOutcome.Completed(
                command.reply.ifBlank { "I didn't catch a response." }
            )
            TroitCommandType.UNKNOWN -> TroitExecutionOutcome.Completed(
                "I didn't understand that command."
            )
        }
    }

    private fun finish(
        outcome: SystemActionOutcome,
        plannedReply: String = "",
        preferOutcomeMessage: Boolean = false
    ): TroitExecutionOutcome {
        val text = if (!outcome.success || preferOutcomeMessage || plannedReply.isBlank()) {
            outcome.message
        } else {
            plannedReply
        }
        return TroitExecutionOutcome.Completed(text)
    }

    private fun executeOpenApp(
        command: TroitCommand,
        appManager: TroitAppManager,
        appMatcher: TroitAppMatcher
    ): TroitExecutionOutcome {
        val result = appMatcher.match(command.appName)
        return when (result.type) {
            AppMatchType.DIRECT -> {
                val app = result.apps.firstOrNull()
                    ?: return TroitExecutionOutcome.Completed("I couldn't identify that app.")
                if (result.requiresConfirmation) {
                    TroitExecutionOutcome.NeedsConfirmation(
                        app = app,
                        message = "Do you want me to open ${app.name}?"
                    )
                } else if (appManager.launchApp(app)) {
                    TroitExecutionOutcome.Completed("Opening ${app.name}")
                } else {
                    TroitExecutionOutcome.Completed("I couldn't open ${app.name}.")
                }
            }
            AppMatchType.SUGGESTION -> {
                val app = result.apps.firstOrNull()
                    ?: return TroitExecutionOutcome.Completed(result.message)
                TroitExecutionOutcome.NeedsConfirmation(
                    app = app,
                    message = "Do you want me to open ${app.name}?"
                )
            }
            AppMatchType.MULTIPLE -> TroitExecutionOutcome.NeedsSelection(
                apps = result.apps,
                message = result.message
            )
            AppMatchType.NOT_FOUND -> TroitExecutionOutcome.Completed(result.message)
        }
    }
}
