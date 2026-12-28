package com.freaky.assistant

import android.graphics.Rect
import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/**
 * Multi-step Accessibility-driven UI automation agent powered by Gemini.
 * Displays a live floating overlay while navigating other apps and supports instant cancellation.
 */
object FreakyAutomationAgent {

    private const val MAX_STEPS = 25
    private const val NOT_SENT = "Okay, I didn't send it."
    private const val UNCONFIRMED = "I think that's done, but I couldn't confirm it. Please check the screen."
    private const val NOT_PERFORMED =
        "YOUR LAST %s WAS NOT PERFORMED because you also said the goal is met. If this screen already shows the " +
            "goal's end state, return \"done\" with only the end result. If that action is still needed, return it " +
            "again with goalMet=false and name it under LEFT."
    private val STUCK_NOTES = listOf("NO EFFECT", "NOTE:", "BLOCKED", "END OF LIST", "NOT VERIFIED", "Failed", "There is no app")

    /** Words on buttons that must never be pressed as part of a quick run of taps. */
    private val RISKY = Regex(
        """send|post|share|publish|submit|call|dial|pay|buy|order|purchase|transfer|confirm|delete|remove|erase|reset|uninstall|install|format|sign out|log ?out|block|accept|agree|allow""",
        RegexOption.IGNORE_CASE
    )

    internal fun isPlainButton(label: String) = label.isNotBlank() && !RISKY.containsMatchIn(label) && !dangerIn(label, "") && !isSendButton(label, "")

    const val CONTROL_LOST =
        "Your phone's security app switched Device control off, so I had to stop. Turn it on again in Settings, Accessibility, Freaky."
    const val CONTROL_OFF = "Device control is off, so I can't tap in apps. Tap \"Turn on\" in Freaky to switch it on."
    private const val NOT_CONFIRMED = "I couldn't confirm the answer on the screen, so I won't guess it."
    const val OWN_CHAT_OPENED = "Opened your own chat in WhatsApp."
    const val OWN_CHAT_NOT_FOUND =
        "I can't find your own WhatsApp chat; say \"my number is…\" and I'll open it directly."

    /** Settings has nothing to lose, so tasks start on its first page, not on an old search. */
    private fun isSettings(app: FreakyApp) = app.packageName == "com.android.settings"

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
        confirmSend: suspend (String) -> Boolean = { false }
    ): SystemActionOutcome {
        var result: SystemActionOutcome? = null
        try {
            return runSteps(
                context, goal, apiKey, backupApiKey, initialAppHint, appManager, appMatcher, onProgress, confirmSend
            ).also { result = it }
        } finally {
            // A tick, a red mark, or neither when it was stopped or the user said no.
            FreakyAccessibilityService.instance?.hideStatusOverlay(result?.takeIf { it.message != NOT_SENT }?.success)
        }
    }

    private suspend fun runSteps(
        context: Context,
        goal: String,
        apiKey: String,
        backupApiKey: String,
        initialAppHint: String,
        appManager: FreakyAppManager,
        appMatcher: FreakyAppMatcher,
        onProgress: (String) -> Unit,
        confirmSend: suspend (String) -> Boolean
    ): SystemActionOutcome {
        FreakyGuard.refusedByGoal(goal)?.let { return SystemActionOutcome(false, FreakyGuard.message(it)) }
        var service: FreakyAccessibilityService = FreakyAccessibilityService.awaitReturn(context)
            ?: return SystemActionOutcome(false, CONTROL_OFF)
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
        val goalNeedsSend = needsSend(goal)
        var prematureDoneRejections = 0
        var lastActionSignature = ""
        var repeatedActionCount = 0
        val targetAccount = accountSwitchTarget(goal)
        val appNames by lazy { appManager.getInstalledApps().associate { it.packageName to it.name } }
        var switchTapped = false
        // True right after something was opened; the first move there must not be a scroll.
        var justOpened = initialAppHint.isNotBlank()
        val openedSettingsPages = mutableSetOf<String>()
        var finishNudges = 0
        val ownChat = wantsOwnChat(goal)
        var wrongChatBlocks = 0
        var wrongChats = 0
        var inWrongChat = false
        var numberRechecks = 0
        /** What an independent look at the screen last read, for screens without readable text. */
        var lastRead = ""
        var shotsRead = 0
        /** True once a calculator's own display showed the sum that was entered, with its result. */
        var sumShown = false
        val deviceFacts = "This phone: ${FreakySystemActions.phoneName()}, Android ${android.os.Build.VERSION.RELEASE}."
        var lastScreenSig = 0
        var lastShot: CapturedScreenImage? = null
        var lastAction = ""
        var deadTaps = 0
        var planErrors = 0
        var unchangedSteps = 0
        // Route memory: what worked this time, by meaning (not coordinates).
        val route = mutableListOf<RouteStep>()
        val taskStarted = android.os.SystemClock.elapsedRealtime()
        val hints = FreakyRouteStore.hints(context, goal)
        if (BuildConfig.DEBUG && hints.isNotEmpty()) android.util.Log.d("FreakyAgent", "hints from earlier tasks: ${hints.size}")
        var routeReplayable = !goalNeedsSend
        // Small trace of the last task (files/last_task.txt) for diagnosing what the agent did.
        val trace = StringBuilder("goal: $goal\n")
        fun note(line: String) {
            if (!BuildConfig.DEBUG) return // it can hold message text, so only test builds keep it
            trace.append(line).append('\n')
            try {
                java.io.File(context.filesDir, "last_task.txt").writeText(trace.toString())
            } catch (_: Exception) {
            }
        }
        fun saveRouteIfUseful() {
            if (routeReplayable && route.isNotEmpty() && sentTexts.isEmpty()) {
                FreakyRouteStore.save(context, goal, route.toList(), android.os.SystemClock.elapsedRealtime() - taskStarted)
                note("route saved: " + route.joinToString(" > ") { "${it.action}(${it.value})" })
            } else {
                note("route NOT saved: replayable=$routeReplayable steps=${route.size} sent=${sentTexts.size}")
            }
        }

        fun publishProgress(stepTag: String, detail: String) {
            if (BuildConfig.DEBUG) android.util.Log.d("FreakyAgent", "$stepTag: $detail")
            onProgress("$stepTag: $detail")
            service.showStatusOverlay(stepTag, detail, stopCallback)
        }

        try {
            var openedOwnChat = false
            if (ownChat && (initialAppHint.contains("whatsapp", true) || goal.contains("whatsapp", true))) {
                publishProgress("Step 1", "Opening your own chat…")
                openedOwnChat = openOwnWhatsAppChat(service, appManager, appMatcher)
                note("own chat opened directly: $openedOwnChat")
                if (openedOwnChat) {
                    if (!goalNeedsSend) return SystemActionOutcome(true, OWN_CHAT_OPENED)
                    stepHistory.add("Opened the user's own WhatsApp chat. You are already in the right chat: type the message here.")
                }
            }
            if (initialAppHint.isNotBlank() && !openedOwnChat) {
                val match = appMatcher.match(initialAppHint)
                val app = match.apps.firstOrNull()
                val before = service.captureScreenState().signature
                if (app != null && appManager.launchApp(app, fresh = isSettings(app))) {
                    publishProgress("Step 1", "Opening ${app.name}...")
                    stepHistory.add("Launched ${app.name}")
                    route.add(RouteStep("launch_app", app.name))
                    service.awaitChange(before, 1800L)
                }
            }

            // Replay a route that worked before, checking each step against the screen.
            val saved = if (routeReplayable) FreakyRouteStore.find(context, goal) else null
            if (FreakyAccessibilityService.instance == null) FreakyPayments.openedMessage(context)?.let { return SystemActionOutcome(true, it) }
            if (saved != null) {
                route.clear()
                var replayed = 0
                var failure: String? = null
                for (step in saved.steps) {
                    if (!currentCoroutineContext().isActive) return SystemActionOutcome(false, "Automation stopped.")
                    publishProgress("Step ${replayed + 1}", step.describe())
                    val here = service.captureScreenState()
                    leaveIfOffLimits(context, service, here, step.value)?.let { return it }
                    val before = here.signature
                    val ok = when (step.action) {
                        "launch_app" -> appMatcher.match(step.value).apps.firstOrNull()?.let { appManager.launchApp(it, fresh = isSettings(it)) } == true
                        "open_settings" -> {
                            FreakySystemActions.openSettingsPage(context, step.value.ifBlank { "general" })
                            true
                        }
                        // A saved route never sends; from here the normal steps take over, which ask first.
                        "press_keys" -> {
                            val pressed = pressKeys(service, step.value.split(' '), apiKey, ::note)
                            if (pressed.result != null && pressed.expression != null && FreakyKeys.isOnlySum(goal, pressed.expression)) {
                                FreakyRouteStore.succeeded(context, saved)
                                return SystemActionOutcome(true, "${FreakyKeys.pretty(pressed.expression)} = ${pressed.result}.")
                            }
                            pressed.result != null
                        }
                        "click" -> !isSendButton(step.value, "") && service.findAndClickLabel(listOf(step.value.lowercase()), timeoutMs = 2500L)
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
                    service.awaitChange(before, if (step.action == "launch_app") 1800L else 1200L)
                }
                if (BuildConfig.DEBUG) android.util.Log.d("FreakyAgent", "replayed $replayed/${saved.steps.size} saved steps, failure=$failure")
                note("replayed $replayed/${saved.steps.size} saved steps, failure=$failure")
                if (failure != null) FreakyRouteStore.failed(context, saved)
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

                // Some phones' security apps (vivo, Xiaomi, Oppo…) switch Device control off mid-task.
                if (FreakyAccessibilityService.instance !== service) {
                    FreakyPayments.openedMessage(context)?.let { note("stopped: payment app"); return SystemActionOutcome(true, it) }
                    // Android may only have restarted the service; then the task simply carries on.
                    service = FreakyAccessibilityService.awaitReturn(context) ?: run {
                        note("stopped: Device control was switched off")
                        return SystemActionOutcome(false, CONTROL_LOST)
                    }
                    note("Device control reconnected")
                }

                val stepTag = "Step $stepIndex"
                val t0 = android.os.SystemClock.uptimeMillis()
                val snapshot = service.captureScreenState(goal = goal)
                val t1 = android.os.SystemClock.uptimeMillis()
                leaveIfOffLimits(context, service, snapshot)?.let { note("stopped: off-limits page"); return it }
                val screenshot = service.captureScreenshotBase64()
                val t2 = android.os.SystemClock.uptimeMillis()
                // Stuck detector: the screen has not changed for several steps in a row. Games and
                // other drawn screens expose no text, so how the screen looks counts as well.
                val screenSig = snapshot.signature
                val same = screenSig == lastScreenSig && (screenshot == null || lastShot == null || (screenshot.looksLike(lastShot) && screenshot.isSameAs(lastShot)))
                unchangedSteps = if (same) unchangedSteps + 1 else 0
                deadTaps = if (same && lastAction == "tap_xy") deadTaps + 1 else 0
                lastScreenSig = screenSig
                lastShot = screenshot
                if (deadTaps in 1..2) {
                    stepHistory.add("NO EFFECT: the last tap did not change the screen. Aim at the exact centre of the target in the screenshot, or use another way (Back, search, open_settings).")
                } else if (deadTaps >= 3) {
                    note("stopped: $deadTaps taps in a row had no effect")
                    return SystemActionOutcome(false, stuckMessage("tap_xy"))
                }
                if (unchangedSteps >= 6) {
                    note("stopped: screen unchanged for $unchangedSteps steps")
                    return SystemActionOutcome(false, stuckMessage(lastActionSignature))
                }
                if (ownChat) {
                    // Opening the same wrong chat over and over won't make it the right one.
                    val title = chatTitle(snapshot)
                    val wrong = title != null && !isOwnChatOpen(snapshot)
                    if (wrong && !inWrongChat && ++wrongChats > 2) {
                        note("own chat not found, kept landing in: $title")
                        return SystemActionOutcome(false, OWN_CHAT_NOT_FOUND)
                    }
                    inWrongChat = wrong
                }
                targetAccount?.let { account ->
                    if (switchTapped && isAccountActive(snapshot.summary, account)) {
                        return SystemActionOutcome(true, "Switched to $account. Stopped here.")
                    }
                }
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
                    learnedProcedures = "$deviceFacts\n$learnedProcedures\n${hints.joinToString("\n")}".trim(),
                    // Easy steps go to the quick model; a stronger one is asked only when it is stuck.
                    stuck = unchangedSteps >= 2 || planErrors > 0 || STUCK_NOTES.any { stepHistory.lastOrNull()?.startsWith(it) == true }
                )

                val decision = when (plan) {
                    is GeminiUiPlanResult.Success -> plan.step
                    is GeminiUiPlanResult.Error -> {
                        // One garbled or dropped answer shouldn't end a task that is going well.
                        note("$stepTag planner error: ${plan.message}")
                        if (++planErrors <= 2 && !plan.message.contains("key", ignoreCase = true)) {
                            delay(400L)
                            continue
                        }
                        return SystemActionOutcome(false, plan.message)
                    }
                }
                planErrors = 0

                if (BuildConfig.DEBUG) android.util.Log.d("FreakyAgent", "decision ${decision.action} node=${decision.nodeIndex} xy=${decision.x},${decision.y} app=${decision.appName} met=${decision.goalMet} :: ${decision.reason}")
                note("  screen ${t1 - t0}ms, picture ${t2 - t1}ms, thinking ${android.os.SystemClock.uptimeMillis() - t2}ms")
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
                        // It says nothing is left but still wants to act. Never guess: skip the action
                        // and make it say which is true, so an unperformed tap is not called done.
                        if (finishNudges++ < 2) {
                            stepHistory.add(NOT_PERFORMED.format(decision.action))
                            continue
                        }
                        return SystemActionOutcome(true, UNCONFIRMED) // so nothing is learned from it either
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
                if ((decision.goalMet || decision.action == "done") && !sumShown && FreakyKeys.isCalculation(goal)) {
                    if (++numberRechecks > 3) return SystemActionOutcome(false, NOT_CONFIRMED)
                    note("not done: the sum was not entered and shown in this task")
                    stepHistory.add("NOT DONE: this task has not entered the sum itself yet; an old result on the display doesn't count. Use press_keys with the clear key first and = last.")
                    continue
                }
                // An answer with a number in it must come from the screen, not from the model's memory.
                if ((decision.goalMet || decision.action == "done") && sentTexts.isEmpty() && !sumShown) {
                    val known = snapshot.elements.joinToString(" ") { it.label } + " " + goal + " " + deviceFacts
                    val numbers = Regex("""\d+(?:[.,]\d+)*""").findAll(decision.reason).map { it.value }.toList()
                    if (numbers.any { !known.contains(it) }) {
                        // Some screens only draw their text. Then a second look, which isn't told the goal, reads it.
                        lastRead = screenshot?.let { FreakyGeminiClient.readScreen(it.base64Jpeg, apiKey) }.orEmpty()
                        val seen = known + " " + lastRead + " " + lastRead.replace(",", "")
                        val unseen = numbers.filterNot { seen.contains(it) }
                        note("second look: '${lastRead.replace('\n', '|').take(200)}' unseen=$unseen")
                        if (unseen.isNotEmpty()) {
                            if (++numberRechecks > 2) return SystemActionOutcome(false, NOT_CONFIRMED)
                            stepHistory.add("NOT VERIFIED: ${unseen.joinToString()} is not visible on the current screen. Never answer from memory: find the real value on screen, then return done.")
                            continue
                        }
                    }
                }
                // Stop the moment the goal is reached instead of wandering on.
                if (decision.goalMet && decision.action in setOf("click", "tap_xy", "type", "launch_app", "open_settings") && finishNudges++ < 2) {
                    note("goalMet with a pending ${decision.action}: asked to choose")
                    stepHistory.add(NOT_PERFORMED.format(decision.action))
                    continue
                }
                if (decision.goalMet && decision.action in setOf("click", "tap_xy", "type", "launch_app", "open_settings")) {
                    return SystemActionOutcome(true, UNCONFIRMED)
                }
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

                // Only what the action really uses: the planner fills unused fields with random values.
                val actionSig = when (decision.action) {
                    "scroll" -> "scroll|${decision.direction}"
                    "launch_app", "open_settings" -> "${decision.action}|${decision.appName}"
                    "type" -> "type|${decision.nodeIndex}|${decision.text}"
                    "press_keys" -> "press_keys|${decision.keys}"
                    else -> "${decision.action}|${decision.nodeIndex}|${decision.x}|${decision.y}"
                }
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
                            stuckMessage(lastActionSignature)
                        }
                        return SystemActionOutcome(sentTexts.isNotEmpty(), if (sentTexts.isNotEmpty()) "Sent \"${lastSentOriginal}\"." else doneMsg)
                    }
                } else {
                    lastActionSignature = actionSig
                    repeatedActionCount = 0
                }

                if (decision.action == "click" || decision.action == "tap_xy") {
                    // The words under the finger, or the row they sit in, tell where a tap leads.
                    val el = snapshot.elements.firstOrNull { it.index == decision.nodeIndex }
                    val (w, h) = service.fullScreenSize()
                    val x = el?.bounds?.centerX() ?: (decision.x * w / 1000)
                    val y = el?.bounds?.centerY() ?: (decision.y * h / 1000)
                    val under = snapshot.elements.filter { it.bounds.contains(x, y) && it.bounds.height() < h / 5 }.map { it.label } + el?.label.orEmpty()
                    val area = if (FreakyGuard.isSettingsApp(snapshot.packageName)) under.firstNotNullOfOrNull { FreakyGuard.refusedLabel(context, it) } else null
                    if (area != null) {
                        note("stopped: tap leads to $area")
                        return SystemActionOutcome(false, FreakyGuard.message(area))
                    }
                }
                if (decision.action == "open_settings") FreakyGuard.areaIn(decision.appName.replace('_', ' '))?.let {
                    return SystemActionOutcome(false, FreakyGuard.message(it))
                }

                lastAction = decision.action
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
                        // The AI sometimes answers with the package id it sees on screen.
                        val app = appManager.getInstalledApps().firstOrNull { it.packageName == decision.appName.trim() }
                            ?: appMatcher.match(decision.appName).apps.firstOrNull()
                        if (app != null && appManager.launchApp(app, fresh = isSettings(app))) {
                            stepHistory.add("Launched ${app.name}")
                            route.add(RouteStep("launch_app", app.name))
                            service.awaitChange(screenSig, 1800L)
                        } else {
                            stepHistory.add("There is no app called ${decision.appName}. Use the app's name as shown under its icon, e.g. \"Play Store\".")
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
                        service.awaitChange(screenSig, 1500L)
                    }
                    "click" -> {
                        val element = snapshot.elements.firstOrNull { it.index == decision.nodeIndex }
                        val label = element?.label.orEmpty()
                        // Only a message task can "send"; tapping search after typing a query is not a send.
                        // A real Send button always counts, whoever wrote the text waiting in the box.
                        val sendButton = if (element != null) tapsSendButton(snapshot, element.bounds.centerX(), element.bounds.centerY())
                            else tapsSendButton(snapshot, decision.x, decision.y, normalized = service.fullScreenSize())
                        val looksLikeSend = sendButton || goalNeedsSend && (label.contains("send", ignoreCase = true) ||
                            decision.reason.contains("send", ignoreCase = true))
                        val sending = sendButton || looksLikeSend && pendingTypedText != null
                        val message = if (sendButton) draftText(snapshot) ?: pendingTypedText.orEmpty() else pendingTypedText.orEmpty()
                        if (looksLikeSend && pendingTypedText == null && sentTexts.isNotEmpty()) {
                            return SystemActionOutcome(true, "Sent \"${lastSentOriginal ?: "the message"}\".")
                        }
                        if (targetAccount != null && label.contains(targetAccount, ignoreCase = true)) {
                            switchTapped = true
                        }
                        if (sending) {
                            routeReplayable = false
                            publishProgress(stepTag, "Ready to send")
                            if (!confirmSend(sendQuestion(message, snapshot))) {
                                return SystemActionOutcome(true, NOT_SENT)
                            }
                        }
                        val px = element?.bounds?.centerX() ?: (decision.x * service.fullScreenSize().first / 1000)
                        val py = element?.bounds?.centerY() ?: (decision.y * service.fullScreenSize().second / 1000)
                        if (!sending) dangerAt(snapshot, px, py, goal)?.let {
                            routeReplayable = false
                            if (!confirmSend("Tap \"$it\"? You didn't ask for that.")) return SystemActionOutcome(true, "OK, I didn't tap \"$it\".")
                        }
                        var ok = when {
                            element != null -> service.clickNode(element)
                            decision.x in 0..1000 && decision.y in 0..1000 ->
                                service.dispatchTapNormalized(decision.x, decision.y)
                            else -> false
                        }
                        // Some rows (e.g. vivo Settings search results) ignore accessibility clicks.
                        // If nothing changed, tap the element's centre like a finger would.
                        if (element != null && !sending) {
                            // A calculator's or game's display is only visible in the picture: without that
                            // check every key was pressed twice.
                            suspend fun changed() = service.awaitChange(screenSig, 700L) ||
                                screenshot != null && service.captureScreenshotBase64()?.let { !it.isSameAs(screenshot) } == true
                            if (!changed()) {
                                ok = service.tapBounds(element.bounds)
                                if (!changed()) {
                                    stepHistory.add("NO EFFECT: tapping '$label' did not change the screen. Do not tap it again - try a different element, Back, or another route.")
                                    note("click on '$label' had no effect")
                                    FreakyRouteStore.learnDeadEnd(context, snapshot.packageName, label)
                                }
                            }
                        }
                        if (ok && sending) {
                            lastSentOriginal = message
                            sentTexts.add(message.lowercase())
                            stepHistory.add("CONFIRMED_SENT: '$message' (DO NOT send again)")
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
                        if (element == null || looksLikeSend) service.awaitChange(screenSig, 900L)
                    }
                    "press_keys" -> {
                        val before = shotsRead
                        val pressed = pressKeys(service, decision.keys, apiKey, ::note)
                        if (pressed.display != null) { shotsRead = before + 1; lastRead = pressed.display }
                        stepHistory.add(pressed.report)
                        if (pressed.result != null && pressed.expression != null) {
                            sumShown = true
                            route.add(RouteStep("press_keys", pressed.keys.joinToString(" ")))
                            if (FreakyKeys.isOnlySum(goal, pressed.expression)) {
                                saveRouteIfUseful()
                                return SystemActionOutcome(true, "${FreakyKeys.pretty(pressed.expression)} = ${pressed.result}.")
                            }
                        } else routeReplayable = false
                    }
                    "tap_xy" -> {
                        routeReplayable = false
                        if (targetAccount != null && decision.reason.contains(targetAccount, ignoreCase = true)) {
                            switchTapped = true
                        }
                        val sendButton = tapsSendButton(snapshot, decision.x, decision.y, normalized = service.fullScreenSize())
                        val looksLikeSend = sendButton || goalNeedsSend && (decision.reason.contains("send", ignoreCase = true) ||
                            (pendingTypedText != null && decision.x >= 800))
                        val sending = sendButton || looksLikeSend && pendingTypedText != null
                        val message = if (sendButton) draftText(snapshot) ?: pendingTypedText.orEmpty() else pendingTypedText.orEmpty()
                        if (looksLikeSend && pendingTypedText == null && sentTexts.isNotEmpty()) {
                            return SystemActionOutcome(true, "Sent \"${lastSentOriginal ?: "the message"}\".")
                        }
                        if (sending) {
                            routeReplayable = false
                            publishProgress(stepTag, "Ready to send")
                            if (!confirmSend(sendQuestion(message, snapshot))) {
                                return SystemActionOutcome(true, NOT_SENT)
                            }
                        }
                        val size = service.fullScreenSize()
                        if (!sending) dangerAt(snapshot, decision.x * size.first / 1000, decision.y * size.second / 1000, goal)?.let {
                            if (!confirmSend("Tap \"$it\"? You didn't ask for that.")) return SystemActionOutcome(true, "OK, I didn't tap \"$it\".")
                        }
                        val ok = if (decision.x in 0..1000 && decision.y in 0..1000) {
                            service.dispatchTapNormalized(decision.x, decision.y)
                        } else {
                            false
                        }
                        if (ok && sending) {
                            lastSentOriginal = message
                            sentTexts.add(message.lowercase())
                            stepHistory.add("CONFIRMED_SENT: '$message' (DO NOT send again)")
                            pendingTypedText = null
                        } else {
                            stepHistory.add(
                                if (ok) "Tapped visual (${decision.x}, ${decision.y})"
                                else "Failed visual tap (${decision.x}, ${decision.y})"
                            )
                        }
                        service.awaitChange(screenSig, 900L)
                    }
                    "type" -> {
                        if (goalNeedsSend) routeReplayable = false
                        val openChat = chatTitle(snapshot)
                        if (goalNeedsSend && ownChat && openChat != null && !isOwnChatOpen(snapshot)) {
                            if (++wrongChatBlocks > 3) {
                                return SystemActionOutcome(false, OWN_CHAT_NOT_FOUND)
                            }
                            note("wrong chat: $openChat")
                            stepHistory.add("BLOCKED: this chat is \"$openChat\", not the user's own chat. Press back and open the chat whose name ends with \"(You)\".")
                            continue
                        }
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
                        service.awaitChange(screenSig, 900L)
                    }
                    "scroll" -> {
                        val ok = service.scroll(decision.direction)
                        if (ok) route.add(RouteStep("scroll", decision.direction))
                        stepHistory.add(
                            if (ok) "Scrolled ${decision.direction}" else "Scroll ${decision.direction} failed"
                        )
                        if (!service.awaitChange(screenSig, 1500L)) {
                            stepHistory.add("END OF LIST: nothing moved, there is no more content ${decision.direction}. Do not scroll ${decision.direction} again here.")
                        }
                    }
                    "back" -> {
                        service.performGlobal("back")
                        route.add(RouteStep("back"))
                        stepHistory.add("Pressed Back")
                        service.awaitChange(screenSig, 800L)
                    }
                    "home" -> {
                        service.performGlobal("home")
                        route.add(RouteStep("home"))
                        stepHistory.add("Pressed Home")
                        service.awaitChange(screenSig, 800L)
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
        }
    }

    /**
     * Opens WhatsApp's chat with yourself without any guessing: its New chat page always lists it
     * as "Name (You)". Nothing is typed. Returns false if that row isn't there.
     */
    private class Pressed(val report: String, val keys: List<String> = emptyList(), val display: String? = null, val expression: String? = null, val result: String? = null)

    /**
     * Presses named keys one by one, each found again right before its press. All must be on the
     * screen, or none is pressed. A sum is cleared first and then checked on the display itself;
     * a wrong display gets one clean second try.
     */
    private suspend fun pressKeys(service: FreakyAccessibilityService, wanted: List<String>, apiKey: String, note: (String) -> Unit): Pressed {
        // An app that is still sliding open has its keys in the wrong places; wait until they stand still.
        var screen = service.captureScreenState(170)
        for (i in 0 until 6) {
            delay(180L)
            val next = service.captureScreenState(170)
            val still = next.packageName == screen.packageName && next.elements.map { it.label to it.bounds } == screen.elements.map { it.label to it.bounds }
            screen = next
            if (still) break
        }
        if (screen.elements.any { SECRET.containsMatchIn(it.label) || it.nodeInfo.isPassword }) {
            return Pressed("BLOCKED: PINs, passwords and payments are only for the user to type. Return fail.")
        }
        val byName = LinkedHashMap<String, UiElementNode>()
        for (e in screen.elements) if (e.label.isNotBlank() && !e.editable) {
            val name = FreakyKeys.canonical(e.label)
            // The larger element is the key; the smaller one may be its text or a number on the display.
            val old = byName[name]
            if (old == null || e.bounds.width() * e.bounds.height() > old.bounds.width() * old.bounds.height()) byName[name] = e
        }
        var keys = FreakyKeys.split(wanted, byName.keys)
        val expression = FreakyKeys.expression(keys)
        if (expression != null && "AC" !in keys && "AC" in byName) keys = listOf("AC") + keys
        val missing = keys.filter { it !in byName }.distinct()
        if (keys.isEmpty() || missing.isNotEmpty()) {
            note("keys missing: $missing of $keys")
            return Pressed("NOT PRESSED: there is no key called ${missing.joinToString()}. Keys here: ${byName.keys.filter { it.length < 12 }.take(40).joinToString(" ")}")
        }
        val risky = keys.mapNotNull { byName[it] }.firstOrNull { !isPlainButton(it.label) || tapsSendButton(screen, it.bounds.centerX(), it.bounds.centerY()) }
        if (risky != null) return Pressed("BLOCKED: '${risky.label}' can't be pressed this way.")

        var display: String? = null
        for (attempt in 1..(if (expression != null) 2 else 1)) {
            for ((i, name) in keys.withIndex()) {
                currentCoroutineContext().ensureActive()
                val old = byName.getValue(name)
                var live = service.findAgain(old)
                var tries = 0
                while (live == null && tries++ < 5) { // moved or hidden for a moment
                    delay(200L)
                    live = service.captureScreenState(170).elements
                        .filter { !it.editable && FreakyKeys.canonical(it.label) == name }
                        .maxByOrNull { it.bounds.width() * it.bounds.height() }
                }
                val ok = live != null && if (live.clickable) service.clickNode(live) else live != null && service.tapBounds(live.bounds)
                if (!ok) {
                    note("key '$name' could not be pressed after ${keys.take(i)}")
                    return Pressed("STOPPED: pressed ${keys.take(i).joinToString(" ")}, but '$name' was gone. Look at the screen again.", keys)
                }
                delay(170L)
            }
            delay(350L)
            display = service.captureScreenshotBase64()?.let { FreakyGeminiClient.readScreen(it.base64Jpeg, apiKey) }
            note("pressed ${keys.joinToString(" ")}; display reads '${display?.replace('\n', '|')}'")
            if (expression == null) break
            val shown = display?.let { FreakyKeys.shownResult(it, expression) }
            if (shown != null) return Pressed("PRESSED ${keys.joinToString(" ")}. DISPLAY READS: $display", keys, display, expression, shown)
            if (display == null) break // nothing could read it; pressing again wouldn't help
        }
        return if (expression == null) Pressed("PRESSED ${keys.joinToString(" ")}. SCREEN READS: ${display ?: "(unreadable)"}", keys, display)
        else Pressed("WRONG: after pressing ${keys.joinToString(" ")} the display reads '${display ?: "(unreadable)"}', which is not the result of ${FreakyKeys.pretty(expression)}.", keys, display, expression)
    }

    private val SECRET = Regex("""\b(?:UPI|MPIN|PIN|passcode|password|CVV|OTP)\b""", RegexOption.IGNORE_CASE)

    /** Backs out and ends the task when an off-limits page is open, or [nextLabel] would open one. */
    private fun leaveIfOffLimits(context: Context, service: FreakyAccessibilityService, screen: ScreenSnapshot, nextLabel: String = ""): SystemActionOutcome? {
        val page = FreakyGuard.refusedPage(context, screen)
        if (page != null) service.performGlobal("back")
        val area = page ?: (if (FreakyGuard.isSettingsApp(screen.packageName)) FreakyGuard.refusedLabel(context, nextLabel) else null) ?: return null
        return SystemActionOutcome(false, FreakyGuard.message(area))
    }

    private suspend fun openOwnWhatsAppChat(
        service: FreakyAccessibilityService,
        appManager: FreakyAppManager,
        appMatcher: FreakyAppMatcher
    ): Boolean {
        val app = appMatcher.match("whatsapp").apps.firstOrNull() ?: return false
        if (!appManager.launchApp(app, fresh = true)) return false
        suspend fun find(ms: Long, test: (UiElementNode) -> Boolean): UiElementNode? {
            val end = android.os.SystemClock.uptimeMillis() + ms
            while (android.os.SystemClock.uptimeMillis() < end) {
                service.captureScreenState(120).takeIf { it.packageName == app.packageName }
                    ?.elements?.firstOrNull(test)?.let { return it }
                delay(120L)
            }
            return null
        }
        // The button reads "Send message" when wide and "New chat" when small.
        val newChat = find(3500L) { it.label.trim().lowercase() in setOf("new chat", "send message") } ?: return false
        service.clickNode(newChat)
        val row = find(3000L) { it.bounds.height() > 0 && isOwnChatTitle(it.label) } ?: return false
        val before = service.captureScreenState().signature
        service.clickNode(row)
        if (!service.awaitChange(before, 1000L)) service.tapBounds(row.bounds)
        // The chat's header fills in a moment after the chat opens. A text box means it is a chat.
        val header = row.bounds.top * 0.6f
        val opened = find(3000L) { it.bounds.top < header && isOwnChatTitle(it.label) } != null
        return opened && find(1500L) { it.editable } != null
    }

    /** True when the goal is to send something; "do not type or send anything" is the opposite. */
    internal fun needsSend(goal: String): Boolean {
        val wanted = goal.replace(
            Regex("""\b(?:do not|don't|dont|never|without)\b[^.,;]*?\b(?:send|sending|reply|replying)\b""", RegexOption.IGNORE_CASE), " "
        )
        return Regex("""\b(send|reply)\b""", RegexOption.IGNORE_CASE).containsMatchIn(wanted)
    }

    /** Some screens (account menus, payments) hide from assistants and ignore their taps. */
    private fun stuckMessage(lastAction: String): String =
        if (FreakyAccessibilityService.instance == null) CONTROL_LOST
        else if (lastAction.startsWith("tap_xy")) {
            "This screen doesn't accept my taps, so I left it open for you."
        } else {
            "I got stuck on this screen, so I stopped."
        }

    /** The name at the top of an open chat, or null when this isn't a chat Freaky recognises. */
    internal fun chatTitle(snapshot: ScreenSnapshot): String? {
        val limit = (snapshot.elements.maxOfOrNull { it.bounds.bottom } ?: 0) * 0.16f
        return snapshot.elements.firstOrNull { el ->
            val id = el.viewId.substringAfterLast('/').lowercase()
            el.bounds.top < limit && !el.editable && el.label.length in 1..40 &&
                el.nodeInfo.packageName?.toString() == snapshot.packageName &&
                Regex("contact_name|chat_name|header_title|toolbar_title|action_bar_title|conversation_title|thread_title").containsMatchIn(id)
        }?.label
    }

    /** Your own chat can carry any name ("Personal notes"); "(You)" then stands under it. */
    internal fun isOwnChatOpen(snapshot: ScreenSnapshot): Boolean {
        val limit = (snapshot.elements.maxOfOrNull { it.bounds.bottom } ?: 0) * 0.16f
        return snapshot.elements.any { it.bounds.top < limit && !it.editable && isOwnChatTitle(it.label) }
    }

    /** WhatsApp shows your own chat as "Name (You)"; a group called just "You" is not it. */
    internal fun isOwnChatTitle(title: String): Boolean =
        title.contains("(You)", ignoreCase = true) || title.contains("Message yourself", ignoreCase = true)

    internal fun wantsOwnChat(goal: String): Boolean =
        Regex("""\(You\)|message yourself|\bmy own (?:\w+ )?chat\b|\bmyself\b""", RegexOption.IGNORE_CASE).containsMatchIn(goal)

    /** Send in the languages used around Freaky's users: a whole first word, so "Sent" and "Sender" don't count. */
    private val SEND_ELSEWHERE = Regex("""^(?:அனுப்பு|அனுப்புக|அனுப்பவும்|भेजें|भेजो|भेजिए|पाठवा|పంపు|పంపండి|పంపించు|ಕಳುಹಿಸು|ಕಳುಹಿಸಿ|അയയ്ക്കുക|അയക്കുക|পাঠান|મોકલો|ਭੇਜੋ|بھیجیں|إرسال|enviar|envoyer|senden|invia|отправить|kirim)(?:\s.{0,20})?$""", RegexOption.IGNORE_CASE)

    /** An icon without any name, right of a filled message box in the lower part of the screen, is taken for Send. */
    internal fun isUnnamedSend(x: Int, y: Int, box: Rect, screenBottom: Int, tappedLabel: String, tappedId: String): Boolean =
        tappedLabel.isBlank() && tappedId.isBlank() && box.top > screenBottom * 0.35f && x >= box.right - box.height() && y in box.top..box.bottom

    /** A button that sends for real, known by its own name or id rather than by what the AI says about it. */
    internal fun isSendButton(label: String, viewId: String): Boolean =
        Regex("""^send\b.{0,24}$""", RegexOption.IGNORE_CASE).matches(label.trim()) || SEND_ELSEWHERE.containsMatchIn(label.trim()) ||
            Regex("""(?:^|[_-])send(?:[_-]|$|button|btn)|btn_?send""", RegexOption.IGNORE_CASE)
                .containsMatchIn(viewId.substringAfterLast('/'))

    /** True when a tap here lands on a Send button, also through an unnamed icon or container on top of it. */
    private fun tapsSendButton(snapshot: ScreenSnapshot, x: Int, y: Int, normalized: Pair<Int, Int>? = null): Boolean {
        val px = if (normalized != null) x * normalized.first / 1000 else x
        val py = if (normalized != null) y * normalized.second / 1000 else y
        return snapshot.elements.any { !it.editable && it.bounds.contains(px, py) && isSendButton(it.label, it.viewId) } ||
            snapshot.elements.filter { it.editable && !it.nodeInfo.isShowingHintText && !it.nodeInfo.text.isNullOrBlank() }.any { box ->
                val on = snapshot.elements.filter { !it.editable && it.bounds.contains(px, py) }.minByOrNull { it.bounds.width() * it.bounds.height() }
                isUnnamedSend(px, py, box.bounds, snapshot.elements.maxOf { it.bounds.bottom }, on?.label.orEmpty(), on?.viewId.orEmpty())
            }
    }

    private val DANGER = Regex(
        """^(?:(?:yes|ok|confirm)\W+)?(delete|remove|erase|clear (?:all|data|history)|uninstall|install|pay|buy|place order|order now|check ?out|purchase|subscribe|""" +
            """transfer|call|voice call|video call|audio call|start call|log ?out|sign ?out|unfollow|block|deactivate|factory reset|post|publish)\b""" +
            """(?!\s+(?:history|logs?|settings|list|records?|info|details|options|management|methods?))(.{0,24})$""",
        RegexOption.IGNORE_CASE
    )

    /** The same buttons in Tamil and Hindi, with the English word that also counts as asking for them. */
    private val DANGER_ELSEWHERE = listOf(
        "delete|remove|erase|clear" to "நீக்கு|நீக்கவும்|அழி|அழிக்கவும்|டெலிட்|हटाएं|हटाएँ|हटाओ|मिटाएं|मिटाएँ|डिलीट",
        "uninstall" to "நிறுவல்நீக்கு|நிறுவல் நீக்கு|अनइंस्टॉल",
        "install" to "நிறுவு|நிறுவவும்|इंस्टॉल",
        "pay" to "பணம் செலுத்து|பணம் செலுத்தவும்|செலுத்து|भुगतान|पे करें|पेमेंट करें",
        "buy|order|purchase" to "வாங்கு|வாங்கவும்|ஆர்டர் செய்|खरीदें|ऑर्डर करें",
        "call" to "அழை|அழைக்கவும்|குரல் அழைப்பு|வீடியோ அழைப்பு|कॉल करें|वॉइस कॉल|वीडियो कॉल",
        "log ?out|sign ?out" to "வெளியேறு|வெளியேறவும்|लॉग आउट|लॉगआउट|साइन आउट",
        "block" to "தடு|தடைசெய்|ब्लॉक",
        "post|publish" to "இடுகையிடு|வெளியிடு|पोस्ट करें|प्रकाशित करें"
    ).map { (asked, labels) -> Regex(asked, RegexOption.IGNORE_CASE) to Regex("^(?:$labels)(?:\\s.{0,20})?$") }

    /** The verb of a button that costs, deletes, calls or publishes, when [goal] never asked for it. */
    internal fun dangerIn(label: String, goal: String): Boolean {
        DANGER_ELSEWHERE.firstOrNull { it.second.containsMatchIn(label.trim()) }?.let { (asked, _) ->
            return !asked.containsMatchIn(goal) && !goal.contains(label.trim().substringBefore(' '))
        }
        val verb = DANGER.find(label.trim())?.groupValues?.get(1)?.lowercase() ?: return false
        val word = verb.split(' ').last { it != "now" && it != "all" }
        return !Regex("""\b$word""", RegexOption.IGNORE_CASE).containsMatchIn(goal)
    }

    /** Text on a screen can try to steer the AI, so this check is made here and not left to it. */
    private fun dangerAt(snapshot: ScreenSnapshot, x: Int, y: Int, goal: String): String? =
        snapshot.elements.firstOrNull { !it.editable && it.bounds.contains(x, y) && dangerIn(it.label, goal) }?.label?.trim()

    /** What is written in the message box right now, including a draft the user left there earlier. */
    private fun draftText(snapshot: ScreenSnapshot): String? =
        snapshot.elements.filter { it.editable && !it.nodeInfo.isShowingHintText }
            .maxByOrNull { it.bounds.bottom }?.nodeInfo?.text?.toString()?.trim()?.takeIf { it.isNotBlank() }

    /** Names the open chat, so the user can see where the message is about to go. */
    private fun sendQuestion(text: String, snapshot: ScreenSnapshot): String {
        val chat = if (isOwnChatOpen(snapshot)) "your own chat" else chatTitle(snapshot)
        if (text.isBlank()) return if (chat != null) "Send this to $chat?" else "Should I send this?"
        return if (chat != null) "Send \"$text\" to $chat?" else "I've typed \"$text\". Should I send it?"
    }

    /**
     * "switch to my other account alex.k" -> "alex.k". Only explicit usernames/names are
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
        FreakyGuard.refusedByGoal(goal)?.let { return SystemActionOutcome(false, FreakyGuard.message(it)) }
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
                if (app != null && !FreakyGuard.isSettingsApp(app.packageName) && !FreakyPayments.isPayment(app.packageName) && session.launchPackage(app.packageName)) {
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
                        if (app != null && !FreakyGuard.isSettingsApp(app.packageName) && !FreakyPayments.isPayment(app.packageName) && session.launchPackage(app.packageName)) {
                            stepHistory.add("Launched ${app.name} off-screen")
                            delay(850L)
                        } else {
                            stepHistory.add("Failed off-screen launch for ${decision.appName}. Settings can only be used on screen.")
                            delay(300L)
                        }
                    }
                    "click", "tap_xy" -> {
                        // Off-screen there is no way to ask first, so a message is never sent from here.
                        if (Regex("""\b(?:send|reply)""", RegexOption.IGNORE_CASE).containsMatchIn(decision.reason)) {
                            return SystemActionOutcome(false, "I don't send messages off-screen. Ask me without \"in the background\" and I'll check with you first.")
                        }
                        if (Regex("""\b(?:delete|erase|pay|buy|order|purchase|transfer|call|uninstall|install|publish)\b""", RegexOption.IGNORE_CASE).containsMatchIn(decision.reason)) {
                            return SystemActionOutcome(false, "I don't do that off-screen. Ask me without \"in the background\" so you can see it.")
                        }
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
