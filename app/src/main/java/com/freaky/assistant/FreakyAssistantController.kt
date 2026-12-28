package com.freaky.assistant

import android.Manifest
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The single brain behind both the full app and the power-button / "Hey Freaky" overlay.
 *
 * Before this existed the two screens each had their own copy of the input pipeline and they
 * had drifted apart: the overlay could not answer a follow-up question at all, never saved its
 * conversations, and kept showing the previous exchange. Everything that is not drawing pixels
 * lives here now.
 */
class FreakyAssistantController(
    context: Context,
    private val scope: CoroutineScope,
    resumeRecent: Boolean = false
) {
    private val appContext = context.applicationContext.also { FreakyLanguage.load(it) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val appManager = FreakyAppManager(appContext)
    private val preferenceManager = FreakyPreferenceManager(appContext)
    private val appMatcher = FreakyAppMatcher(appManager, preferenceManager)
    private val memoryStore = FreakyMemoryStore(appContext)
    private val conversationStore = FreakyConversationStore(appContext)
    private val speaker = FreakySpeaker(appContext).apply {
        // Keep the wake listener deaf to Freaky's own voice.
        onSpeakingChanged = { speaking ->
            if (speaking) FreakyMicGate.hold(appContext, "speaking")
            else FreakyMicGate.release(appContext, "speaking", delayMs = 900L)
        }
    }

    // ---- Observable state -------------------------------------------------------------------

    val messages = mutableStateListOf<FreakyChatMessage>()
    val stepTrace = mutableStateListOf<String>()

    var isThinking by mutableStateOf(false)
        private set
    var progress by mutableStateOf("")
        private set
    var pending by mutableStateOf<FreakyPendingChoice?>(null)
        private set
    var isListening by mutableStateOf(false)
        private set
    var micLevel by mutableFloatStateOf(0f)
        private set
    var partialTranscript by mutableStateOf("")
        private set
    /** Short mic/status hint such as "I didn't catch that". Cleared on the next action. */
    var hint by mutableStateOf("")
        private set
    /** Set when the UI must ask for the microphone permission; the UI calls [onMicPermissionResult]. */
    var needsMicPermission by mutableStateOf(false)
        private set
    var conversationId by mutableLongStateOf(System.currentTimeMillis())
        private set
    var conversationTitle by mutableStateOf("")
        private set
    var networkSlow by mutableStateOf(false)
        private set

    /** Whether Freaky should speak replies aloud (the overlay always does; the app does too). */
    var speakReplies: Boolean = true

    /**
     * Called right before Freaky acts in another app (opening it, calling, automating it).
     * The power-button overlay uses this to get out of the way: its window sits above every
     * app, so it would otherwise hide the app and swallow the automation's taps.
     */
    var onExternalAction: (() -> Unit)? = null

    /** Host hook to bring up the unlock screen (an Activity can call requestDismissKeyguard). */
    var onNeedUnlock: (() -> Unit)? = null
    /** Host hook for Android's permission question; the answer comes back in the callback. */
    var onNeedPermission: ((String, (Boolean) -> Unit) -> Unit)? = null
    /** Freaky just asked "Which city?"; true when the question was about tomorrow. */
    private var cityAskedFor: Boolean? = null
    private var islandStop: (() -> Unit)? = null

    private fun isPhoneLocked(): Boolean =
        (appContext.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)?.isKeyguardLocked == true

    private var activeJob: Job? = null
    private var answerRetries = 0
    private var reAsks = 0
    private var nextMessageId = 1L
    private var aiTitled = false
    private var listenAfterPermission = false

    private val recognizer = FreakySpeechRecognizer(
        context = appContext,
        onResult = { spoken -> onMain { onSpoken(spoken) } },
        onStatus = { status ->
            onMain {
                when {
                    status.contains("Listening", true) || status.contains("Hearing", true) ||
                        status.contains("Starting", true) -> isListening = true
                    status == "Ready" || status == "Command received" -> isListening = false
                }
            }
        },
        onError = { error ->
            onMain {
                stopMicState()
                // Waiting for a yes/no and the mic missed it: listen once more instead of giving up.
                if (pending != null && answerRetries < 1) {
                    answerRetries++
                    mainHandler.postDelayed({ if (pending != null) startListening() }, 250L)
                } else {
                    hint = error
                }
            }
        },
        onLevel = { level -> micLevel = level },
        onPartial = { words -> onMain { partialTranscript = words } }
    )

    init {
        speaker.onNotice = { hint = it }
    }

    // ---- Input ------------------------------------------------------------------------------

    /** Handles a typed or spoken request. */
    fun submit(raw: String) {
        val text = raw.trim()
        if (text.isBlank()) return
        hint = ""
        speaker.stop() // a new request: the last answer has been heard

        val waiting = pending
        if (waiting != null && STOP_WORDS.matches(text)) {
            appendMessage(isUser = true, text = text)
            cancelPending()
            return
        }
        if (waiting != null) {
            val picked = FreakyChoiceResolver.resolve(text, waiting)
            if (picked != null) {
                appendMessage(isUser = true, text = text)
                runChoice(picked)
                return
            }
            // Not an answer to the question: if it is clearly a new request, drop the question.
            // A question in the middle of a task ("send it?") is asked again instead: the task is
            // paused on the answer, and dropping it would leave Freaky waiting forever.
            val looksNew = !waiting.holdsTask && (
                FreakyCommandHandler.detectCommand(text).type != FreakyCommandType.UNKNOWN ||
                    text.split(' ').size >= (if (waiting.isConfirmation && reAsks == 0) 9 else 5)
                )
            if (!looksNew) {
                reAsks++
                appendMessage(isUser = true, text = text)
                val options = waiting.choices.filter { it.action !is FreakyChoiceAction.Cancel }
                val ask = if (waiting.isConfirmation) {
                    "Sorry, was that a yes or a no?"
                } else {
                    "Sorry, which one? " + options.take(4).mapIndexed { i, c -> "${i + 1}. ${c.label}" }.joinToString(", ")
                }
                respond(ask, listenAfter = true)
                return
            }
            pending = null
        }
        reAsks = 0
        FreakyLanguage.lastInput = text

        if (isThinking && STOP_WORDS.matches(text)) {
            appendMessage(isUser = true, text = text)
            stop("asked")
            return
        }
        if (isThinking) {
            // Never swallow a request silently.
            hint = "Still on the last task. Stop it first, or wait."
            return
        }
        val history = messages.toList()
        appendMessage(isUser = true, text = text)

        val apiKey = preferenceManager.getGeminiApiKey()
        val backupKey = preferenceManager.getBackupAiKey()
        val cityFor = cityAskedFor
        cityAskedFor = null
        val local = FreakyCommandHandler.detectCommand(text).let { cmd ->
            if (cityFor != null && cmd.type == FreakyCommandType.UNKNOWN && FreakyWeather.looksLikeCity(text)) {
                return@let FreakyCommand(FreakyCommandType.WEB_ANSWER, target = "weather in ${text.trim().trimEnd('.', '?', '!', ',')}" + if (cityFor) " tomorrow" else "")
            }
            // "open mum contact", "open incognito mode", "open Notepad": not an installed app name,
            // so let the AI work out what was meant instead of replying "I couldn't find it".
            if (cmd.type == FreakyCommandType.OPEN_APP &&
                (apiKey.isNotBlank() || backupKey.isNotBlank()) &&
                appMatcher.match(cmd.appName).type == AppMatchType.NOT_FOUND
            ) {
                FreakyCommand(type = FreakyCommandType.UNKNOWN)
            } else if (cmd.type == FreakyCommandType.MEMORY_RECALL && cmd.target.isNotBlank() &&
                (apiKey.isNotBlank() || backupKey.isNotBlank()) && memoryStore.recall(cmd.target) == null
            ) {
                // "what is my next alarm" isn't something the user taught Freaky.
                FreakyCommand(type = FreakyCommandType.UNKNOWN)
            } else if (cmd.type == FreakyCommandType.DEVICE_INFO && cmd.target.startsWith("state:") &&
                (apiKey.isNotBlank() || backupKey.isNotBlank()) &&
                (!FreakyCommandHandler.isPlainStateQuestion(text) ||
                    FreakySystemActions.readToggleState(appContext, cmd.target.removePrefix("state:")) == null)
            ) {
                // "which bluetooth device is connected", "is the hotspot on": the AI looks it up.
                FreakyCommand(type = FreakyCommandType.UNKNOWN)
            } else {
                cmd
            }
        }

        if (local.type == FreakyCommandType.UNKNOWN && apiKey.isBlank() && backupKey.isBlank()) {
            respond("I need a free Gemini key to answer that. Add it in Settings, under API keys.", isError = true)
            return
        }

        startWork(if (local.type != FreakyCommandType.UNKNOWN) "Working on it..." else "Thinking...") {
            if (local.type != FreakyCommandType.UNKNOWN) {
                execute(local, apiKey, backupKey)
            } else {
                when (
                    val routed = FreakyGeminiClient.routeCommand(
                        userInput = text,
                        apiKey = apiKey,
                        history = history,
                        backupApiKey = backupKey,
                        memoryBlock = memoryStore.asPromptBlock()
                    )
                ) {
                    is GeminiRouteResult.Success -> execute(routed.command, apiKey, backupKey)
                    is GeminiRouteResult.Error -> respond(routed.message, isError = true)
                }
            }
        }
    }

    /** User tapped one of the choice buttons. */
    fun choose(choice: FreakyChoice) {
        if (pending == null) return
        speaker.stop() // answered: stop reading the question at once
        cancelListening()
        appendMessage(isUser = true, text = choice.label)
        runChoice(choice)
    }

    private fun runChoice(choice: FreakyChoice) {
        pending = null
        reAsks = 0
        when (val action = choice.action) {
            is FreakyChoiceAction.Resolve -> action.answer.complete(action.value)
            FreakyChoiceAction.Cancel -> respond("Okay, I won't do that.")
            is FreakyChoiceAction.LaunchApp -> {
                if (appManager.launchApp(action.app)) {
                    respond("Opening ${action.app.name}.")
                    onExternalAction?.invoke()
                } else {
                    respond("I couldn't open ${action.app.name}.", isError = true)
                }
            }
            is FreakyChoiceAction.Run -> {
                val apiKey = preferenceManager.getGeminiApiKey()
                val backupKey = preferenceManager.getBackupAiKey()
                startWork("Working on it...") { execute(action.command, apiKey, backupKey) }
            }
        }
    }

    private suspend fun execute(command: FreakyCommand, apiKey: String, backupKey: String) {
        // In-app automation needs the real screen, so the overlay must move away before it starts.
        val needsScreen = command.type == FreakyCommandType.UI_TASK ||
            command.type == FreakyCommandType.WHATSAPP_SELF ||
            command.type == FreakyCommandType.SCREEN_RECORD ||
            command.type == FreakyCommandType.READ_APP_UNREAD ||
            command.type == FreakyCommandType.SYSTEM_UPDATE_CHECK ||
            (command.type == FreakyCommandType.GLOBAL_ACTION && command.target == "screenshot")
        // Apps and other screens can't be used behind the lock screen: Freaky would tap blind and
        // its island can't show there. Ask for an unlock, wait for it, then carry on.
        val needsUnlock = needsScreen || command.type in setOf(
            FreakyCommandType.OPEN_APP, FreakyCommandType.OPEN_SETTINGS, FreakyCommandType.SAVE_CONTACT
        )
        if (needsUnlock && isPhoneLocked()) {
            respond("Unlock your phone and I'll do it.")
            onNeedUnlock?.invoke()
            val unlocked = kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                while (isPhoneLocked()) kotlinx.coroutines.delay(400L)
                true
            }
            if (unlocked == null) {
                respond("The phone stayed locked, so I stopped.")
                return
            }
            kotlinx.coroutines.delay(700L) // let the home screen settle after unlocking
        }
        if (needsScreen && FreakySafety.confirmationFor(command) == null) {
            onExternalAction?.invoke()
        }
        val outcome = FreakyActionExecutor.execute(
            context = appContext,
            command = command,
            appManager = appManager,
            appMatcher = appMatcher,
            apiKey = apiKey,
            backupApiKey = backupKey,
            onProgress = { line -> onMain { recordProgress(line) } },
            confirm = { question -> confirmMidTask(question) },
            askLocation = { askForLocation() }
        )
        when (outcome) {
            is FreakyExecutionOutcome.Completed -> {
                val isError = outcome.message.startsWith("Error", ignoreCase = true)
                var (display, speech) = if (outcome.spoken.isNotBlank()) {
                    outcome.message to outcome.spoken
                } else {
                    FreakyLanguage.split(outcome.message)
                }
                if (command.type == FreakyCommandType.WEB_ANSWER && FreakyWeather.asksForCity(display)) cityAskedFor = FreakyWeather.isTomorrow(command.target)
                val isWeather = FreakyWeather.isHere(command.target) || FreakyGeminiClient.weatherCity(command.target) != null
                // Freaky's own action messages are English; say them in Tamil / Thanglish too.
                if (!isError && FreakyLanguage.needsLocalizing && !FreakyLanguage.hasTamilScript(display) &&
                    command.type != FreakyCommandType.CHAT && (command.type != FreakyCommandType.WEB_ANSWER || isWeather)
                ) {
                    FreakyGeminiClient.localize(display, apiKey, backupKey)?.let { localized ->
                        val parts = FreakyLanguage.split(localized)
                        display = parts.first
                        speech = parts.second
                    }
                }
                if (!FreakyLanguage.hasTamilScript(speech) && (FreakyLanguage.looksThanglish(speech) ||
                        (FreakyLanguage.looksThanglish(FreakyLanguage.lastInput) && command.type == FreakyCommandType.WEB_ANSWER))
                ) {
                    FreakyGeminiClient.toTamilScript(speech, apiKey, backupKey)?.let { speech = it }
                }
                // Actions get a short result on screen too ("AC turned on."), not a step-by-step story.
                if (!isError) display = spokenFor(command, display)
                respond(display, isError = isError, spoken = spokenFor(command, speech))
                // Another app is now in front (opened, dialing, camera...): step aside so it is visible.
                if (!isError && command.type in externalTypes) onExternalAction?.invoke()
            }
            is FreakyExecutionOutcome.NeedsChoice -> {
                pending = outcome.pending
                answerRetries = 0
                var (display, speech) = outcome.pending.question to outcome.pending.question
                if (FreakyLanguage.needsLocalizing) {
                    FreakyGeminiClient.localize(display, apiKey, backupKey)?.let { localized ->
                        val parts = FreakyLanguage.split(localized)
                        display = parts.first
                        speech = parts.second
                    }
                }
                // Speak only the actual question so the mic opens quickly for the answer.
                val shortSpeech = speech.split(Regex("(?<=[.!?])\\s+")).lastOrNull { it.isNotBlank() } ?: speech
                respond(display, listenAfter = true, spoken = shortSpeech)
            }
        }
    }

    private fun startWork(label: String, block: suspend () -> Unit) {
        stepTrace.clear()
        progress = label
        isThinking = true
        val stopFromIsland: () -> Unit = { onMain { stop("island") } }
        islandStop = stopFromIsland
        FreakyAccessibilityService.onStopTapped = stopFromIsland
        lateinit var job: Job
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                block()
            } finally {
                // A stopped task can finish late (it waits for the network); by then a new one may run.
                if (activeJob === job) {
                    isThinking = false
                    stepTrace.clear()
                    activeJob = null
                }
                networkSlow = FreakyGeminiClient.lastNetworkSlow
            }
        }
        activeJob = job
        FreakyUpdater.useStarted() // never update in the middle of a task
        job.invokeOnCompletion { FreakyUpdater.useEnded() }
        job.start()
    }

    private fun recordProgress(line: String) {
        progress = line
        val stepPrefix = line.substringBefore(":").trim()
        if (stepPrefix.startsWith("Step ")) {
            val idx = stepTrace.indexOfFirst { it.startsWith("$stepPrefix:") }
            if (idx >= 0) stepTrace[idx] = line else stepTrace.add(line)
        }
    }

    /** Stops whatever Freaky is doing: a running task, speech, listening, a pending question. */
    fun stop(reason: String = "stop") {
        val wasBusy = activeJob != null
        activeJob?.cancel(kotlinx.coroutines.CancellationException("controller.stop: $reason"))
        activeJob = null
        isThinking = false
        stepTrace.clear()
        speaker.stop()
        cancelListening()
        if (wasBusy) {
            if (pending?.holdsTask == true) pending = null
            FreakyAccessibilityService.instance?.hideStatusOverlay()
            respond("Stopped.", speak = false)
        }
    }

    /** Silences Freaky without stopping what it is doing. */
    fun stopSpeaking() = speaker.stop()

    fun cancelPending() {
        val waiting = pending
        if (waiting != null) {
            speaker.stop()
            cancelListening()
            pending = null
            if (waiting.holdsTask) {
                waiting.decline() // the task itself answers "Okay, I didn't send it."
                return
            }
            respond("Okay, cancelled.", speak = false)
        }
    }

    // ---- Output -----------------------------------------------------------------------------

    private fun appendMessage(isUser: Boolean, text: String, isError: Boolean = false, imageUri: String = "") {
        messages.add(FreakyChatMessage(id = nextMessageId++, isUser = isUser, text = text, isError = isError, imageUri = imageUri))
        persist()
    }

    private fun respond(
        message: String,
        isError: Boolean = false,
        listenAfter: Boolean = false,
        speak: Boolean = true,
        spoken: String = message
    ) {
        val text = friendlyError(message)
        val spokenText = if (spoken == message) text else friendlyError(spoken)
        appendMessage(isUser = false, text = text, isError = isError)
        if (!speak || !speakReplies) {
            if (listenAfter) startListening()
            return
        }
        cancelListening()
        speaker.speak(spokenText, onDone = if (listenAfter) {
            {
                // Re-open the mic so the user can just say "yes" or a name.
                if (pending != null) startListening()
            }
        } else {
            null
        })
    }

    // ---- Voice ------------------------------------------------------------------------------

    private fun onSpoken(spoken: String) {
        stopMicState()
        submit(spoken)
    }

    fun toggleListening() {
        if (isListening || recognizer.isCurrentlyListening()) cancelListening() else startListening()
    }

    fun startListening() {
        if (isListening) return
        if (FreakySwitches.isOff(appContext, FreakySwitches.MICROPHONE)) {
            hint = FreakySwitches.offMessage(FreakySwitches.MICROPHONE)
            return
        }
        if (!FreakySystemActions.hasPermission(appContext, Manifest.permission.RECORD_AUDIO)) {
            listenAfterPermission = true
            needsMicPermission = true
            return
        }
        speaker.stop()
        hint = ""
        partialTranscript = ""
        isListening = true
        FreakyMicGate.hold(appContext, "listening")
        recognizer.startListening(FreakyLanguage.recognizerTag())
    }

    fun cancelListening() {
        if (isListening || recognizer.isCurrentlyListening()) recognizer.cancelListening()
        stopMicState()
    }

    private fun stopMicState() {
        isListening = false
        micLevel = 0f
        partialTranscript = ""
        FreakyMicGate.release(appContext, "listening", delayMs = 400L)
    }

    fun onMicPermissionResult(granted: Boolean) {
        needsMicPermission = false
        if (granted && listenAfterPermission) startListening()
        else if (!granted) hint = "Microphone permission is needed to talk to Freaky."
        listenAfterPermission = false
    }

    // ---- Conversations ----------------------------------------------------------------------

    /** Saves the current thread (if any) and starts an empty one. */
    /** Reads [text] aloud (message menu "Read aloud"). */
    fun speakText(text: String) {
        speaker.stop()
        speaker.speak(FreakyLanguage.split(text).second.ifBlank { text })
    }

    /** Asks again with the user message that led to [reply]. */
    fun retry(reply: FreakyChatMessage) {
        if (isThinking) return
        val idx = messages.indexOfFirst { it.id == reply.id }
        val asked = messages.take(if (idx < 0) messages.size else idx).lastOrNull { it.isUser } ?: return
        if (asked.imageUri.isNotBlank()) submitImage(asked.text, android.net.Uri.parse(asked.imageUri))
        else submit(asked.text)
    }

    fun renameConversation(id: Long, title: String) {
        conversationStore.rename(id, title, byUser = true)
        if (id == conversationId) conversationTitle = title.trim()
    }

    fun setPinned(id: Long, pinned: Boolean) = conversationStore.setPinned(id, pinned)

    /** Sends a picture from the gallery with an optional question, answered by Gemini vision. */
    fun submitImage(question: String, uri: android.net.Uri) {
        if (isThinking) {
            hint = "Still on the last task. Stop it first, or wait."
            return
        }
        hint = ""
        speaker.stop()
        val q = question.trim()
        val id = nextMessageId
        val chat = conversationId
        appendMessage(isUser = true, text = q, imageUri = uri.toString())
        // Keep our own copy: access to the gallery's picture ends when Freaky restarts.
        if (uri.scheme != "file" || uri.path.orEmpty().startsWith(appContext.cacheDir.path)) scope.launch {
            val saved = withContext(Dispatchers.IO) { savePicture(uri) } ?: return@launch
            val at = if (chat == conversationId) messages.indexOfFirst { it.id == id } else -1
            if (at >= 0) {
                messages[at] = messages[at].copy(imageUri = saved)
                persist()
            }
        }
        val backupKey = preferenceManager.getBackupAiKey()
        // A Groq key can't look at pictures; a second Gemini key can.
        val apiKey = preferenceManager.getGeminiApiKey().ifBlank { backupKey.takeUnless { it.startsWith("gsk_") }.orEmpty() }
        if (apiKey.isBlank()) {
            respond("Add a Gemini API key in Settings so I can look at pictures.", isError = true)
            return
        }
        startWork("Looking at the picture...") {
            val b64 = withContext(Dispatchers.IO) { loadImageBase64(uri) }
            if (b64 == null) {
                respond("I couldn't open that picture. Try another one.", isError = true)
                return@startWork
            }
            val answer = FreakyGeminiClient.askAboutImage(q, b64, apiKey, backupKey.takeUnless { it.startsWith("gsk_") || it == apiKey }.orEmpty())
            if (answer == null) respond("I couldn't read that picture right now. Try again in a moment.", isError = true)
            else {
                val (display, speech) = FreakyLanguage.split(answer)
                respond(display, spoken = speech.ifBlank { display })
            }
        }
    }

    private fun savePicture(uri: android.net.Uri): String? = try {
        val target = conversationStore.pictureFile()
        val bytes = loadImageBase64(uri)?.let { android.util.Base64.decode(it, android.util.Base64.NO_WRAP) }
        if (bytes == null) null else {
            target.writeBytes(bytes)
            android.net.Uri.fromFile(target).toString()
        }
    } catch (_: Exception) {
        null
    }

    private fun loadImageBase64(uri: android.net.Uri): String? = try {
        val resolver = appContext.contentResolver
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1280) sample *= 2
        val bmp = resolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        }
        bmp?.let {
            val out = java.io.ByteArrayOutputStream()
            it.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
            it.recycle()
            android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
        }
    } catch (_: Exception) {
        null
    }

    fun newConversation() {
        stop("newConversation")
        pending = null
        messages.clear()
        stepTrace.clear()
        hint = ""
        conversationId = System.currentTimeMillis()
        conversationTitle = ""
        aiTitled = false
        nextMessageId = 1L
    }

    fun openConversation(conversation: FreakyConversation) {
        stop("openConversation")
        pending = null
        messages.clear()
        messages.addAll(conversation.messages)
        conversationId = conversation.id
        conversationTitle = conversation.title
        aiTitled = true
        nextMessageId = (conversation.messages.maxOfOrNull { it.id } ?: 0L) + 1
    }

    fun listConversations(): List<FreakyConversation> = conversationStore.listConversations()

    fun deleteConversation(id: Long) {
        conversationStore.delete(id)
        if (id == conversationId) newConversation()
    }

    private fun persist() {
        val snapshot = messages.toList()
        if (snapshot.isEmpty()) return
        val saved = conversationStore.save(
            id = conversationId,
            messages = snapshot,
            existingTitle = if (aiTitled) conversationTitle else "",
            forceAutoTitle = !aiTitled
        )
        saved?.let { conversationTitle = it.title }

        // Ask the AI for a heading after the first exchange, then refresh it as the chat grows,
        // so the title describes the whole conversation rather than its first line.
        val n = snapshot.size
        if (n == 2 || n == 6 || (n >= 10 && n % 8 == 2)) {
            val id = conversationId
            scope.launch {
                val title = withContext(Dispatchers.IO) {
                    FreakyGeminiClient.summarizeConversationTitle(
                        snapshot,
                        preferenceManager.getGeminiApiKey(),
                        preferenceManager.getBackupAiKey()
                    )
                }
                if (!title.isNullOrBlank() && id == conversationId && conversationStore.load(id)?.userTitled != true) {
                    conversationTitle = title
                    aiTitled = true
                    conversationStore.rename(id, title)
                }
            }
        }
    }

    /**
     * Asks a yes/no in the middle of a running task (the agent calls this right before
     * tapping Send). Answerable from the floating card in the other app, the chat buttons,
     * or by voice. Suspends the task until answered.
     */
    private suspend fun confirmMidTask(question: String): Boolean {
        val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val (yes, no) = if (question.startsWith("Tap ")) "Tap it" to "Don't" else "Send" to "Don't send"
        onMain {
            pending = FreakyPendingChoice(
                question = question,
                isConfirmation = true,
                choices = listOf(
                    FreakyChoice(yes, action = FreakyChoiceAction.Resolve(answer, true), style = FreakyChoiceStyle.PRIMARY),
                    FreakyChoice(no, action = FreakyChoiceAction.Resolve(answer, false))
                )
            )
            FreakyAccessibilityService.instance?.showConfirmation(question, yes, no) { ok ->
                onMain {
                    if (pending?.question == question) {
                        speaker.stop()
                        cancelListening()
                        appendMessage(isUser = true, text = if (ok) yes else no)
                        pending = null
                    }
                    answer.complete(ok)
                }
            }
            respond(question, listenAfter = true)
        }
        answerRetries = 0
        return try {
            answer.await()
        } finally {
            FreakyAccessibilityService.instance?.clearConfirmation()
            onMain { if (pending?.question == question) pending = null }
        }
    }

    /**
     * What Freaky says aloud for a finished action. Answers to questions are read in full;
     * actions get a short confirmation ("Sent "Hi".", "Opening Instagram.") instead of
     * reading a whole paragraph.
     */
    private fun spokenFor(command: FreakyCommand, message: String): String {
        val informational = command.type in setOf(
            FreakyCommandType.CHAT, FreakyCommandType.WEB_ANSWER, FreakyCommandType.MEMORY_RECALL,
            FreakyCommandType.READ_NOTIFICATIONS, FreakyCommandType.WIFI_INFO, FreakyCommandType.MEDIA_COUNT,
            FreakyCommandType.READ_APP_UNREAD, FreakyCommandType.SYSTEM_UPDATE_CHECK,
            FreakyCommandType.DEVICE_INFO
        )
        if (informational) return message
        return shortResult(message)
    }

    private suspend fun askForLocation(): Boolean {
        val host = onNeedPermission ?: return false
        if (isPhoneLocked()) return false // Android can't ask over the lock screen; the next question asks again
        FreakyWeather.noteAsked(appContext)
        val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
        onMain { host(android.Manifest.permission.ACCESS_COARSE_LOCATION) { answer.complete(it) } }
        return kotlinx.coroutines.withTimeoutOrNull(120_000L) { answer.await() } ?: false
    }

    fun release() {
        activeJob?.cancel(kotlinx.coroutines.CancellationException("controller.release"))
        cancelListening()
        recognizer.destroy()
        speaker.shutdown()
        onNeedUnlock = null
        onNeedPermission = null
        onExternalAction = null
        // Only this screen's own Stop: another one may have started a task since.
        if (islandStop != null && FreakyAccessibilityService.onStopTapped === islandStop) FreakyAccessibilityService.onStopTapped = null
        islandStop = null
    }

    init {
        // Reopening the app shortly after leaving it continues the same chat, like a messenger.
        // Read from disk off the main thread so the first frame isn't held up by chat history.
        if (resumeRecent) {
            scope.launch {
                val recent = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    // the newest chat, not a pinned one that is listed first
                    conversationStore.listConversations().maxByOrNull { it.updatedAt }
                    ?.takeIf { System.currentTimeMillis() - it.updatedAt < 30 * 60_000L }
                }
                if (recent != null && messages.isEmpty()) openConversation(recent)
            }
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }
}

/** Whole sentences only, as many as stay short: half a sentence, or a lost "please check", misleads. */
internal fun shortResult(message: String): String {
    val sentences = message.trim().split(Regex("(?<=[.!?])\\s+"))
    var result = sentences.first()
    for (next in sentences.drop(1)) {
        if ("$result $next".split(' ').size > 26) break
        result = "$result $next"
    }
    val words = result.split(' ')
    return if (words.size <= 45) result else words.take(45).joinToString(" ").trimEnd(',', ';', ':') + "…"
}

private val externalTypes = setOf(
    FreakyCommandType.OPEN_APP, FreakyCommandType.WEB_SEARCH, FreakyCommandType.YOUTUBE_SEARCH,
    FreakyCommandType.OPEN_SETTINGS, FreakyCommandType.QR_SCANNER, FreakyCommandType.EMAIL,
    FreakyCommandType.CALENDAR_EVENT, FreakyCommandType.TAKE_PHOTO, FreakyCommandType.CALL,
    FreakyCommandType.SMS, FreakyCommandType.WHATSAPP_SELF, FreakyCommandType.UI_TASK,
    FreakyCommandType.SET_ALARM, FreakyCommandType.SET_TIMER, FreakyCommandType.WIFI_INFO
)

@Composable
fun rememberFreakyController(resumeRecent: Boolean = false): FreakyAssistantController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(context) { FreakyAssistantController(context, scope, resumeRecent) }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return controller

}

private val STOP_WORDS = Regex(
    """^(?:please\s+)?(?:stop|cancel|niruthu|nirutthu|நிறுத்து)(?:\s+(?:it|this|task|the task|that|now|please|da))*[.!]*$""", RegexOption.IGNORE_CASE
)

/** Internal "Error: ..." codes become a sentence a person would say; raw JSON is never shown. */
private fun friendlyError(text: String): String {
    if (!text.startsWith("Error", ignoreCase = true) && !text.contains("{")) return text
    val t = text.lowercase()
    return when {
        "invalid api key" in t || "api key required" in t || "no primary key" in t ->
            "My Gemini key isn't working. Check it in Settings."
        "daily limit" in t -> "Today's free AI limit is used up. It comes back at ${FreakyLimits.resetTime()}. Simple commands like calls, alarms and opening apps still work."
        "rate limit" in t -> "I've hit the AI usage limit. Try again in a minute."
        "busy" in t || "unavailable" in t -> "The AI is busy right now. Try again in a moment."
        "network" in t -> "I can't reach the internet right now."
        "permission" in t -> "I need a permission for that. You can allow it in Settings."
        "empty ai response" in t -> "I didn't get an answer back. Try asking again."
        text.contains("{") -> text.substringBefore("{").trim().trimEnd(':').ifBlank { "Something went wrong. Try again." }
        else -> "That didn't work. Try again."
    }
}
