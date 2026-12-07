package com.troit.assistant

import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Multi-step Accessibility-driven UI automation agent powered by Gemini.
 * Displays a live floating overlay while navigating other apps and supports instant cancellation.
 */
object TroitAutomationAgent {

    private const val MAX_STEPS = 16

    suspend fun runTask(
        context: Context,
        goal: String,
        apiKey: String,
        backupApiKey: String = "",
        initialAppHint: String = "",
        appManager: TroitAppManager = TroitAppManager(context),
        appMatcher: TroitAppMatcher = TroitAppMatcher(appManager, TroitPreferenceManager(context)),
        onProgress: (String) -> Unit = {}
    ): SystemActionOutcome {
        val service = TroitAccessibilityService.instance
        if (service == null) {
            TroitSystemActions.openAccessibilitySettings(context)
            return SystemActionOutcome(
                false,
                "Enable Troit Device Control in Accessibility Settings so I can automate tasks across apps."
            )
        }
        if (apiKey.isBlank() && backupApiKey.isBlank()) {
            return SystemActionOutcome(
                false,
                "Add a Gemini API key in Apps so Troit can plan UI automation steps."
            )
        }

        val currentJob = currentCoroutineContext()[Job]
        val stopCallback: () -> Unit = { currentJob?.cancel() }
        val stepHistory = mutableListOf<String>()

        fun publishProgress(stepTag: String, detail: String) {
            onProgress("$stepTag: $detail")
            service.showStatusOverlay(stepTag, detail, stopCallback)
        }

        try {
            if (initialAppHint.isNotBlank()) {
                val match = appMatcher.match(initialAppHint)
                val app = match.apps.firstOrNull()
                if (app != null && appManager.launchApp(app)) {
                    publishProgress("Step 1", "Opening ${app.name}...")
                    stepHistory.add("Launched ${app.name}")
                    delay(550L)
                }
            }

            for (stepIndex in 1..MAX_STEPS) {
                if (!currentCoroutineContext().isActive) {
                    return SystemActionOutcome(false, "Automation stopped.")
                }

                val stepTag = "Step $stepIndex"
                val snapshot = service.captureScreenState()
                val screenLabel = snapshot.packageName.substringAfterLast('.').ifBlank { "screen" }
                publishProgress(stepTag, "Analyzing $screenLabel...")

                val plan = TroitGeminiClient.planUiStep(
                    goal = goal,
                    screenSummary = snapshot.summary,
                    stepIndex = stepIndex,
                    stepHistory = stepHistory,
                    apiKey = apiKey,
                    backupApiKey = backupApiKey
                )

                val decision = when (plan) {
                    is GeminiUiPlanResult.Success -> plan.step
                    is GeminiUiPlanResult.Error -> {
                        return SystemActionOutcome(false, plan.message)
                    }
                }

                if (decision.reason.isNotBlank()) {
                    publishProgress(stepTag, decision.reason)
                }

                when (decision.action) {
                    "done" -> {
                        return SystemActionOutcome(
                            true,
                            decision.reason.ifBlank { "Task completed." }
                        )
                    }
                    "fail" -> {
                        return SystemActionOutcome(
                            false,
                            decision.reason.ifBlank { "I couldn't complete that task on the current screen." }
                        )
                    }
                    "launch_app" -> {
                        val match = appMatcher.match(decision.appName)
                        val app = match.apps.firstOrNull()
                        if (app != null && appManager.launchApp(app)) {
                            stepHistory.add("Launched ${app.name}")
                            delay(550L)
                        } else {
                            stepHistory.add("Failed to find app ${decision.appName}")
                            delay(200L)
                        }
                    }
                    "open_settings" -> {
                        TroitSystemActions.openSettingsPage(context, decision.appName.ifBlank { "general" })
                        stepHistory.add("Opened ${decision.appName.ifBlank { "general" }} settings")
                        delay(550L)
                    }
                    "click" -> {
                        val element = snapshot.elements.firstOrNull { it.index == decision.nodeIndex }
                        val ok = if (element != null) service.clickNode(element) else false
                        stepHistory.add(
                            if (ok) "Clicked [${decision.nodeIndex}] ${element?.label.orEmpty()}"
                            else "Failed click on [${decision.nodeIndex}]"
                        )
                        delay(420L)
                    }
                    "type" -> {
                        val element = snapshot.elements.firstOrNull { it.index == decision.nodeIndex }
                        val ok = service.setText(element, decision.text)
                        stepHistory.add(
                            if (ok) "Typed '${decision.text}' into [${decision.nodeIndex}]"
                            else "Failed typing into [${decision.nodeIndex}]"
                        )
                        delay(400L)
                    }
                    "scroll" -> {
                        val ok = service.scroll(decision.direction)
                        stepHistory.add(
                            if (ok) "Scrolled ${decision.direction}" else "Scroll ${decision.direction} failed"
                        )
                        delay(400L)
                    }
                    "back" -> {
                        service.performGlobal("back")
                        stepHistory.add("Pressed Back")
                        delay(380L)
                    }
                    "home" -> {
                        service.performGlobal("home")
                        stepHistory.add("Pressed Home")
                        delay(420L)
                    }
                    "wait" -> {
                        stepHistory.add("Waited for screen update")
                        delay(800L)
                    }
                    else -> {
                        return SystemActionOutcome(false, "Unknown UI action: ${decision.action}")
                    }
                }
            }

            return SystemActionOutcome(
                false,
                "Reached maximum automation steps ($MAX_STEPS) before confirming completion."
            )
        } finally {
            service.hideStatusOverlay()
        }
    }
}
