package com.freaky.assistant

import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Multi-step Accessibility-driven UI automation agent powered by Gemini.
 * Displays a live floating overlay while navigating other apps and supports instant cancellation.
 */
object FreakyAutomationAgent {

    private const val MAX_STEPS = 25

    suspend fun runTask(
        context: Context,
        goal: String,
        apiKey: String,
        backupApiKey: String = "",
        initialAppHint: String = "",
        appManager: FreakyAppManager = FreakyAppManager(context),
        appMatcher: FreakyAppMatcher = FreakyAppMatcher(appManager, FreakyPreferenceManager(context)),
        onProgress: (String) -> Unit = {},
        /** Asked right before Freaky taps Send; return false to stop without sending. */
        confirmSend: suspend (String) -> Boolean = { true }
    ): SystemActionOutcome {
        val service = FreakyAccessibilityService.instance
        if (service == null) {
            FreakySystemActions.openAccessibilitySettings(context)
            return SystemActionOutcome(
                false,
                "Enable Freaky Device Control in Accessibility Settings so I can automate tasks across apps."
            )
        }
        if (apiKey.isBlank() && backupApiKey.isBlank()) {
            return SystemActionOutcome(
                false,
                "Add a Gemini API key in Settings so Freaky can plan UI automation steps."
            )
        }

        val currentJob = currentCoroutineContext()[Job]
        val stopCallback: () -> Unit = { currentJob?.cancel(kotlinx.coroutines.CancellationException("Stop tapped on the island")) }
        val stepHistory = mutableListOf<String>()
        val learnedProcedures = FreakyMemoryStore(context).asProcedurePromptBlock()
        val sentTexts = mutableSetOf<String>()
        var lastSentOriginal: String? = null
        var pendingTypedText: String? = null
        val goalNeedsSend = Regex("""\b(send|sent|message|text|reply|type)\b""", RegexOption.IGNORE_CASE).containsMatchIn(goal) &&
            Regex("""\b(send|reply)\b""", RegexOption.IGNORE_CASE).containsMatchIn(goal)
        var prematureDoneRejections = 0
        var lastActionSignature = ""
        var repeatedActionCount = 0
        val targetAccount = accountSwitchTarget(goal)
        val appNames by lazy { appManager.getInstalledApps().associate { it.packageName to it.name } }
        var switchTapped = false
        // True right after something was opened; the first move there must not be a scroll.
        var justOpened = initialAppHint.isNotBlank()
        val openedSettingsPages = mutableSetOf<String>()
        var finishNudged = false
        var lastScreenSig = 0
        var unchangedSteps = 0
        // Route memory: what worked this time, by meaning (not coordinates).
        val route = mutableListOf<RouteStep>()
        var routeReplayable = !goalNeedsSend
        // Small trace of the last task (files/last_task.txt) for diagnosing what the agent did.
        val trace = StringBuilder("goal: $goal\n")
        fun note(line: String) {
            trace.append(line).append('\n')
            try {
                java.io.File(context.filesDir, "last_task.txt").writeText(trace.toString())
            } catch (_: Exception) {
            }
        }
        fun saveRouteIfUseful() {
            if (routeReplayable && route.isNotEmpty() && sentTexts.isEmpty()) {
                FreakyRouteStore.save(context, goal, route.toList())
                note("route saved: " + route.joinToString(" > ") { "${it.action}(${it.value})" })
            } else {
                note("route NOT saved: replayable=$routeReplayable steps=${route.size} sent=${sentTexts.size}")
            }
        }

        fun publishProgress(stepTag: String, detail: String) {
            android.util.Log.d("FreakyAgent", "$stepTag: $detail")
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
                    route.add(RouteStep("launch_app", app.name))
                    delay(550L)
                }
            }

            // Replay a route that worked before, checking each step against the screen.
            val saved = if (routeReplayable) FreakyRouteStore.find(context, goal) else null
            if (saved != null) {
                route.clear()
                var replayed = 0
                var failure: String? = null
                for (step in saved.steps) {
                    if (!currentCoroutineContext().isActive) return SystemActionOutcome(false, "Automation stopped.")
                    publishProgress("Step ${replayed + 1}", step.describe())
                    val ok = when (step.action) {
                        "launch_app" -> appMatcher.match(step.value).apps.firstOrNull()?.let { appManager.launchApp(it) } == true
                        "open_settings" -> {
                            FreakySystemActions.openSettingsPage(context, step.value.ifBlank { "general" })
                            true
                        }
                        "click" -> service.findAndClickLabel(listOf(step.value.lowercase()), timeoutMs = 2500L)
                        "scroll" -> service.scroll(step.value)
                        "type" -> service.setText(null, step.value)
                        "back" -> service.performGlobal("back")
                        "home" -> service.performGlobal("home")
                        else -> false
                    }
                    if (!ok) {
                        failure = "'${step.value}' was not on the screen"
                        break
                    }
                    route.add(step)
                    replayed++
                    delay(if (step.action == "click" || step.action.contains("open") || step.action == "launch_app") 650L else 450L)
                }
                android.util.Log.d("FreakyAgent", "replayed $replayed/${saved.steps.size} saved steps, failure=$failure")
                note("replayed $replayed/${saved.steps.size} saved steps, failure=$failure")
                stepHistory.add(
                    if (failure == null) {
                        "Replayed a saved route (${saved.steps.size} steps). Check the current screen: if the goal is achieved, return done with the answer."
                    } else {
                        "Replayed $replayed of ${saved.steps.size} saved steps, then the next step failed because $failure. The screen changed - continue from here."
                    }
                )
            }

            for (stepIndex in 1..MAX_STEPS) {
                if (!currentCoroutineContext().isActive) {
                    return SystemActionOutcome(false, "Automation stopped.")
                }

                val stepTag = "Step $stepIndex"
                val snapshot = service.captureScreenState()
                // Stuck detector: the screen has not changed for several steps in a row.
                val screenSig = snapshot.summary.hashCode()
                unchangedSteps = if (screenSig == lastScreenSig) unchangedSteps + 1 else 0
                lastScreenSig = screenSig
                if (unchangedSteps >= 6) {
                    note("stopped: screen unchanged for $unchangedSteps steps")
                    return SystemActionOutcome(false, "I got stuck on this screen, so I stopped.")
                }
                targetAccount?.let { account ->
                    if (switchTapped && isAccountActive(snapshot.summary, account)) {
                        return SystemActionOutcome(true, "Switched to $account. Stopped here.")
                    }
                }
                val screenshot = service.captureScreenshotBase64()
                val appLabel = appNames[snapshot.packageName]
                publishProgress(stepTag, if (appLabel != null) "Looking at $appLabel…" else "Looking at the screen…")

                val plan = FreakyGeminiClient.planUiStep(
                    goal = goal,
                    screenSummary = snapshot.summary,
                    stepIndex = stepIndex,
                    stepHistory = stepHistory,
                    apiKey = apiKey,
                    backupApiKey = backupApiKey,
                    screenshotBase64 = screenshot?.base64Jpeg,
                    learnedProcedures = learnedProcedures
                )

                val decision = when (plan) {
                    is GeminiUiPlanResult.Success -> plan.step
                    is GeminiUiPlanResult.Error -> {
                        return SystemActionOutcome(false, plan.message)
                    }
                }

                android.util.Log.d("FreakyAgent", "decision ${decision.action} node=${decision.nodeIndex} xy=${decision.x},${decision.y} app=${decision.appName} met=${decision.goalMet} :: ${decision.reason}")
                note("$stepTag ${decision.action} node=${decision.nodeIndex} xy=${decision.x},${decision.y} app=${decision.appName} dir=${decision.direction} text=${decision.text} met=${decision.goalMet} :: ${decision.reason}")
                if (decision.reason.isNotBlank()) {
                    publishProgress(stepTag, decision.reason)
                }

                // Carry the planner's own progress note forward so it remembers what is already done.
                if (decision.progress.isNotBlank()) {
                    stepHistory.removeAll { it.startsWith("PROGRESS:") }
                    stepHistory.add("PROGRESS: ${decision.progress}")
                    if (Regex("""LEFT:\s*(nothing|none|-|n/?a)\b""", RegexOption.IGNORE_CASE).containsMatchIn(decision.progress) &&
                        decision.action != "done" && decision.action != "fail" && !goalNeedsSend
                    ) {
                        // The planner says nothing is left but still wants to act: skip the action and
                        // make it finish with the result instead of wandering on.
                        if (!finishNudged) {
                            finishNudged = true
                            stepHistory.add("STOP: your progress says nothing is left. Return action \"done\" now with only the end result (2-8 words).")
                            continue
                        }
                        saveRouteIfUseful()
                        return SystemActionOutcome(true, "Done.")
                    }
                }
                // A send task is not finished until Freaky itself has sent the message in this run;
                // an old bubble with the same text must not be reported as "sent".
                if (goalNeedsSend && sentTexts.isEmpty() && (decision.goalMet || decision.action == "done") &&
                    prematureDoneRejections < 2
                ) {
                    prematureDoneRejections++
                    stepHistory.add("NOT DONE: nothing has been typed and sent in this task yet (no CONFIRMED_SENT). Type the message and tap Send.")
                    continue
                }
                // Stop the moment the goal is reached instead of wandering on.
                if (decision.goalMet && decision.action != "fail") {
                    saveRouteIfUseful()
                    return SystemActionOutcome(true, decision.reason.ifBlank { "Done." })
                }

                // Don't scroll past content that is already on screen right after opening an app.
                if (decision.action == "scroll" && justOpened) {
                    justOpened = false
                    stepHistory.add("BLOCKED SCROLL: the app just opened. Read what is visible on this screen first and act on it (the target is often at the top). Scroll only if it is really not here.")
                    continue
                }
                justOpened = decision.action == "launch_app" || decision.action == "open_settings"

                val actionSig = "${decision.action}|${decision.nodeIndex}|${decision.x}|${decision.y}|${decision.text}|${decision.appName}|${decision.direction}"
                // Repeating an action is often a legit retry (slow screen). Nudge the planner to try
                // something else first; only give up when it is clearly stuck.
                val repeatLimit = if (decision.action == "scroll") 7 else 4
                if (actionSig == lastActionSignature && decision.action != "wait") {
                    repeatedActionCount++
                    if (repeatedActionCount in 1 until repeatLimit) {
                        stepHistory.add("NOTE: the same action was just repeated and the screen may not have changed. Try a different approach (another element, scroll, back, or search).")
                    }
                    if (repeatedActionCount >= repeatLimit) {
                        val doneMsg = if (sentTexts.isNotEmpty()) {
                            "Done."
                        } else {
                            "I got stuck on this screen, so I stopped."
                        }
                        return SystemActionOutcome(sentTexts.isNotEmpty(), if (sentTexts.isNotEmpty()) "Sent \"${lastSentOriginal}\"." else doneMsg)
                    }
                } else {
                    lastActionSignature = actionSig
                    repeatedActionCount = 0
                }

                when (decision.action) {
                    "done" -> {
                        saveRouteIfUseful()
                        val sent = sentTexts.lastOrNull()
                        return SystemActionOutcome(
                            true,
                            if (sent != null) "Sent \"${lastSentOriginal ?: sent}\"." else decision.reason.ifBlank { "Done." }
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
                            route.add(RouteStep("launch_app", app.name))
                            delay(550L)
                        } else {
                            stepHistory.add("Failed to find app ${decision.appName}")
                            delay(200L)
                        }
                    }
                    "open_settings" -> {
                        val page = decision.appName.ifBlank { "general" }
                        if (page in openedSettingsPages) {
                            // Re-opening the same page loops forever (e.g. Developer options -> Wireless debugging -> back).
                            stepHistory.add("BLOCKED: '$page' settings were already opened in this task. You are already there or past it - check the current screen and return done if the goal is met.")
                            continue
                        }
                        openedSettingsPages.add(page)
                        FreakySystemActions.openSettingsPage(context, decision.appName.ifBlank { "general" })
                        stepHistory.add("Opened ${decision.appName.ifBlank { "general" }} settings")
                        route.add(RouteStep("open_settings", decision.appName.ifBlank { "general" }))
                        delay(550L)
                    }
                    "click" -> {
                        val element = snapshot.elements.firstOrNull { it.index == decision.nodeIndex }
                        val label = element?.label.orEmpty()
                        // Only a message task can "send"; tapping search after typing a query is not a send.
                        val looksLikeSend = goalNeedsSend && (label.contains("send", ignoreCase = true) ||
                            decision.reason.contains("send", ignoreCase = true))
                        if (looksLikeSend && pendingTypedText == null && sentTexts.isNotEmpty()) {
                            return SystemActionOutcome(true, "Sent \"${lastSentOriginal ?: "the message"}\".")
                        }
                        if (targetAccount != null && label.contains(targetAccount, ignoreCase = true)) {
                            switchTapped = true
                        }
                        if (looksLikeSend && pendingTypedText != null) {
                            publishProgress(stepTag, "Ready to send")
                            if (!confirmSend("I've typed \"${pendingTypedText}\". Should I send it?")) {
                                return SystemActionOutcome(true, "Okay, I didn't send it.")
                            }
                        }
                        var ok = when {
                            element != null -> service.clickNode(element)
                            decision.x in 0..1000 && decision.y in 0..1000 ->
                                service.dispatchTapNormalized(decision.x, decision.y)
                            else -> false
                        }
                        // Some rows (e.g. vivo Settings search results) ignore accessibility clicks.
                        // If nothing changed, tap the element's centre like a finger would.
                        if (element != null && !(looksLikeSend && pendingTypedText != null)) {
                            delay(650L)
                            if (service.captureScreenState().summary.hashCode() == screenSig) {
                                ok = service.tapBounds(element.bounds)
                                delay(650L)
                                if (service.captureScreenState().summary.hashCode() == screenSig) {
                                    stepHistory.add("NO EFFECT: tapping '$label' did not change the screen. Do not tap it again - try a different element, Back, or another route.")
                                    note("click on '$label' had no effect")
                                }
                            }
                        }
                        if (ok && looksLikeSend && pendingTypedText != null) {
                            lastSentOriginal = pendingTypedText
                            sentTexts.add(pendingTypedText!!.lowercase())
                            stepHistory.add("CONFIRMED_SENT: '$pendingTypedText' (DO NOT send again)")
                            pendingTypedText = null
                        } else {
                            stepHistory.add(
                                if (ok) "Clicked [${decision.nodeIndex}] $label"
                                else "Failed click on [${decision.nodeIndex}]"
                            )
                            if (ok) {
                                // Replays find this element by its label; a label-less tap can't be replayed.
                                val routeLabel = label.substringBefore(',').trim().take(80)
                                if (routeLabel.length >= 2 && element != null) route.add(RouteStep("click", routeLabel))
                                else routeReplayable = false
                            }
                        }
                        delay(420L)
                    }
                    "tap_xy" -> {
                        routeReplayable = false
                        if (targetAccount != null && decision.reason.contains(targetAccount, ignoreCase = true)) {
                            switchTapped = true
                        }
                        val looksLikeSend = goalNeedsSend && (decision.reason.contains("send", ignoreCase = true) ||
                            (pendingTypedText != null && decision.x >= 800))
                        if (looksLikeSend && pendingTypedText == null && sentTexts.isNotEmpty()) {
                            return SystemActionOutcome(true, "Sent \"${lastSentOriginal ?: "the message"}\".")
                        }
                        if (looksLikeSend && pendingTypedText != null) {
                            publishProgress(stepTag, "Ready to send")
                            if (!confirmSend("I've typed \"${pendingTypedText}\". Should I send it?")) {
                                return SystemActionOutcome(true, "Okay, I didn't send it.")
                            }
                        }
                        val ok = if (decision.x in 0..1000 && decision.y in 0..1000) {
                            service.dispatchTapNormalized(decision.x, decision.y)
                        } else {
                            false
                        }
                        if (ok && looksLikeSend && pendingTypedText != null) {
                            lastSentOriginal = pendingTypedText
                            sentTexts.add(pendingTypedText!!.lowercase())
                            stepHistory.add("CONFIRMED_SENT: '$pendingTypedText' (DO NOT send again)")
                            pendingTypedText = null
                        } else {
                            stepHistory.add(
                                if (ok) "Tapped visual (${decision.x}, ${decision.y})"
                                else "Failed visual tap (${decision.x}, ${decision.y})"
                            )
                        }
                        delay(420L)
                    }
                    "type" -> {
                        if (goalNeedsSend) routeReplayable = false
                        val typedNormalized = decision.text.trim().lowercase()
                        if (typedNormalized.isNotBlank() && typedNormalized in sentTexts &&
                            goal.contains("send", ignoreCase = true)
                        ) {
                            return SystemActionOutcome(true, "Sent \"${lastSentOriginal ?: "the message"}\".")
                        }
                        val element = snapshot.elements.firstOrNull { it.index == decision.nodeIndex }
                        if (element == null && decision.x in 0..1000 && decision.y in 0..1000) {
                            service.dispatchTapNormalized(decision.x, decision.y)
                            delay(240L)
                        }
                        val ok = service.setText(element, decision.text)
                        if (ok && typedNormalized.isNotBlank()) {
                            pendingTypedText = decision.text.trim()
                            // Search queries can be replayed; messages never are (goalNeedsSend).
                            if (!goalNeedsSend) route.add(RouteStep("type", decision.text.trim()))
                        }
                        stepHistory.add(
                            if (ok) "Typed '${decision.text}' into [${decision.nodeIndex}]"
                            else "Failed typing into [${decision.nodeIndex}]"
                        )
                        delay(400L)
                    }
                    "scroll" -> {
                        val ok = service.scroll(decision.direction)
                        if (ok) route.add(RouteStep("scroll", decision.direction))
                        stepHistory.add(
                            if (ok) "Scrolled ${decision.direction}" else "Scroll ${decision.direction} failed"
                        )
                        delay(400L)
                    }
                    "back" -> {
                        service.performGlobal("back")
                        route.add(RouteStep("back"))
                        stepHistory.add("Pressed Back")
                        delay(380L)
                    }
                    "home" -> {
                        service.performGlobal("home")
                        route.add(RouteStep("home"))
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

            return SystemActionOutcome(false, "Reached the maximum steps.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            note("cancelled: ${e.message}")
            throw e
        } finally {
            service.hideStatusOverlay()
        }
    }

    /**
     * "switch to my other account sharvan.m" -> "sharvan.m". Only explicit usernames/names are
     * extracted; a vague "switch to my other account" relies on the planner's goalMet check.
     */
    internal fun accountSwitchTarget(goal: String): String? {
        val g = goal.lowercase()
        if (!Regex("""\b(switch|change|move)\b""").containsMatchIn(g) ||
            !Regex("""\b(account|acc|profile|id)\b""").containsMatchIn(g)
        ) return null
        val m = Regex("""@([a-z0-9._]{2,30})""").find(g)
            ?: Regex("""\b(?:account|acc|profile|id)\s+(?:named\s+|called\s+)?([a-z0-9._]{3,30})\b""").find(g)
            ?: Regex("""\bto\s+([a-z0-9._]{3,30})(?:'s)?\s+(?:account|acc|profile|id)\b""").find(g)
            ?: return null
        val name = m.groupValues[1].trim('.')
        val stop = setOf("my", "the", "other", "another", "second", "different", "in", "on", "and", "then", "instagram", "insta", "youtube", "gmail")
        return name.takeIf { it.isNotBlank() && it !in stop }
    }

    /** After tapping the target account, the app's home/profile shows that name and no switcher list. */
    private fun isAccountActive(screenSummary: String, account: String): Boolean {
        val lower = screenSummary.lowercase()
        if (!lower.contains(account.lowercase())) return false
        val stillInSwitcher = listOf("add account", "switch accounts", "add instagram account", "accounts center")
            .any { lower.contains(it) }
        return !stillInSwitcher
    }

    /**
     * Tier 3 Off-Screen Automation: drives target apps inside an off-screen VirtualDisplay
     * using Shizuku shell input + ImageReader frame capture + Gemini Vision.
     */
    suspend fun runOffscreenTask(
        context: Context,
        goal: String,
        apiKey: String,
        backupApiKey: String = "",
        initialAppHint: String = "",
        appManager: FreakyAppManager = FreakyAppManager(context),
        appMatcher: FreakyAppMatcher = FreakyAppMatcher(appManager, FreakyPreferenceManager(context)),
        onProgress: (String) -> Unit = {}
    ): SystemActionOutcome {
        if (!FreakyShizukuOffscreen.isShizukuRunning()) {
            val installed = FreakyShizukuOffscreen.isShizukuInstalled(context)
            if (installed) FreakyShizukuOffscreen.openShizukuApp(context)
            return SystemActionOutcome(
                false,
                if (installed) {
                    "Shizuku-Next isn't running yet. Start Shizuku-Next in the app that opened, then grant Freaky permission in Settings."
                } else {
                    "Shizuku-Next is required for Tier 3 off-screen VirtualDisplay automation. Install and start Shizuku-Next, then enable it in Settings."
                }
            )
        }
        if (!FreakyShizukuOffscreen.hasPermission()) {
            FreakyShizukuOffscreen.requestPermission()
            return SystemActionOutcome(
                false,
                "Please allow Shizuku-Next permission for Freaky, then repeat your off-screen task."
            )
        }
        if (apiKey.isBlank() && backupApiKey.isBlank()) {
            return SystemActionOutcome(
                false,
                "Add a Gemini API key in Settings so Freaky can plan off-screen UI steps."
            )
        }

        val session = FreakyShizukuOffscreen.openSession(context)
            ?: return SystemActionOutcome(
                false,
                "Failed to initialize the off-screen VirtualDisplay or Shizuku shell service."
            )

        val stepHistory = mutableListOf<String>()
        val learnedProcedures = FreakyMemoryStore(context).asProcedurePromptBlock()
        try {
            if (initialAppHint.isNotBlank()) {
                val app = appMatcher.match(initialAppHint).apps.firstOrNull()
                if (app != null && session.launchPackage(app.packageName)) {
                    onProgress("Off-screen Step 1: Launching ${app.name}...")
                    stepHistory.add("Launched ${app.name} on VirtualDisplay #${session.displayId}")
                    delay(850L)
                }
            }

            for (stepIndex in 1..MAX_STEPS) {
                if (!currentCoroutineContext().isActive) {
                    return SystemActionOutcome(false, "Off-screen automation stopped.")
                }

                val stepTag = "Step $stepIndex (Off-screen)"
                val frameB64 = session.captureBase64Jpeg()
                onProgress("$stepTag: Inspecting VirtualDisplay...")

                val summary = "Off-screen VirtualDisplay #${session.displayId} (${session.widthPx}x${session.heightPx}). " +
                    "Accessibility tree is not attached; inspect the screenshot and use tap_xy (0..1000)."
                val plan = FreakyGeminiClient.planUiStep(
                    goal = goal,
                    screenSummary = summary,
                    stepIndex = stepIndex,
                    stepHistory = stepHistory,
                    apiKey = apiKey,
                    backupApiKey = backupApiKey,
                    screenshotBase64 = frameB64,
                    learnedProcedures = learnedProcedures
                )
                val decision = when (plan) {
                    is GeminiUiPlanResult.Success -> plan.step
                    is GeminiUiPlanResult.Error -> return SystemActionOutcome(false, plan.message)
                }

                if (decision.reason.isNotBlank()) {
                    onProgress("$stepTag: ${decision.reason}")
                }

                when (decision.action) {
                    "done" -> return SystemActionOutcome(
                        true,
                        decision.reason.ifBlank { "Off-screen task completed." }
                    )
                    "fail" -> return SystemActionOutcome(
                        false,
                        decision.reason.ifBlank { "I couldn't complete that off-screen task." }
                    )
                    "launch_app" -> {
                        val app = appMatcher.match(decision.appName).apps.firstOrNull()
                        if (app != null && session.launchPackage(app.packageName)) {
                            stepHistory.add("Launched ${app.name} off-screen")
                            delay(850L)
                        } else {
                            stepHistory.add("Failed off-screen launch for ${decision.appName}")
                            delay(300L)
                        }
                    }
                    "click", "tap_xy" -> {
                        val ok = if (decision.x in 0..1000 && decision.y in 0..1000) {
                            session.tapNormalized(decision.x, decision.y)
                        } else {
                            false
                        }
                        stepHistory.add(
                            if (ok) "Tapped off-screen (${decision.x}, ${decision.y})"
                            else "Failed off-screen tap (missing coordinates)"
                        )
                        delay(500L)
                    }
                    "type" -> {
                        if (decision.x in 0..1000 && decision.y in 0..1000) {
                            session.tapNormalized(decision.x, decision.y)
                            delay(250L)
                        }
                        session.typeText(decision.text)
                        stepHistory.add("Typed '${decision.text}' off-screen")
                        delay(450L)
                    }
                    "scroll" -> {
                        session.swipeDirection(decision.direction)
                        stepHistory.add("Scrolled ${decision.direction} off-screen")
                        delay(450L)
                    }
                    "back" -> {
                        session.keyEvent(4)
                        stepHistory.add("Pressed Back off-screen")
                        delay(420L)
                    }
                    "home" -> {
                        session.keyEvent(3)
                        stepHistory.add("Pressed Home off-screen")
                        delay(450L)
                    }
                    "wait" -> {
                        stepHistory.add("Waited off-screen")
                        delay(850L)
                    }
                    else -> return SystemActionOutcome(false, "Unknown off-screen action: ${decision.action}")
                }
            }

            return SystemActionOutcome(
                false,
                "Reached maximum off-screen automation steps ($MAX_STEPS) before confirming completion."
            )
        } finally {
            session.close()
        }
    }
}
