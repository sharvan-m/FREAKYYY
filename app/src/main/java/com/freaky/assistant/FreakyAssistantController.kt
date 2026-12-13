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
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val appManager = FreakyAppManager(appContext)
    private val preferenceManager = FreakyPreferenceManager(appContext)
    private val appMatcher = FreakyAppMatcher(appManager, preferenceManager)
    private val memoryStore = FreakyMemoryStore(appContext)
    private val conversationStore = FreakyConversationStore(appContext)
    private val speaker = FreakySpeaker(appContext)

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

    private var activeJob: Job? = null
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
                hint = error
            }
        },
        onLevel = { level -> micLevel = level },
        onPartial = { words -> onMain { partialTranscript = words } }
    )

    // ---- Input ------------------------------------------------------------------------------

    /** Handles a typed or spoken request. */
    fun submit(raw: String) {
        val text = raw.trim()
        if (text.isBlank()) return
        hint = ""

        val waiting = pending
        if (waiting != null) {
            val picked = FreakyChoiceResolver.resolve(text, waiting)
            if (picked != null) {
                appendMessage(isUser = true, text = text)
                runChoice(picked)
                return
            }
            // Not an answer to the question: if it is clearly a new request, drop the question.
            val looksNew = FreakyCommandHandler.detectCommand(text).type != FreakyCommandType.UNKNOWN ||
                text.split(' ').size >= 5
            if (!looksNew) {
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

        if (isThinking) return
        val history = messages.toList()
        appendMessage(isUser = true, text = text)

        val local = FreakyCommandHandler.detectCommand(text)
        val apiKey = preferenceManager.getGeminiApiKey()
        val backupKey = preferenceManager.getBackupAiKey()

        if (local.type == FreakyCommandType.UNKNOWN && apiKey.isBlank() && backupKey.isBlank()) {
            respond("I didn't understand that. Add a Gemini API key in Settings to enable AI replies.", isError = true)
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
        cancelListening()
        appendMessage(isUser = true, text = choice.label)
        runChoice(choice)
    }

    private fun runChoice(choice: FreakyChoice) {
        pending = null
        when (val action = choice.action) {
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
        val needsScreen = command.type == FreakyCommandType.UI_TASK || command.type == FreakyCommandType.WHATSAPP_SELF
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
            onProgress = { line -> onMain { recordProgress(line) } }
        )
        when (outcome) {
            is FreakyExecutionOutcome.Completed -> {
                val isError = outcome.message.startsWith("Error", ignoreCase = true)
                respond(outcome.message, isError = isError)
                // Another app is now in front (opened, dialing, camera...): step aside so it is visible.
                if (!isError && command.type in externalTypes) onExternalAction?.invoke()
            }
            is FreakyExecutionOutcome.NeedsChoice -> {
                pending = outcome.pending
                respond(outcome.pending.question, listenAfter = true)
            }
        }
    }

    private fun startWork(label: String, block: suspend () -> Unit) {
        stepTrace.clear()
        progress = label
        isThinking = true
        activeJob = scope.launch {
            try {
                block()
            } finally {
                isThinking = false
                stepTrace.clear()
                activeJob = null
                networkSlow = FreakyGeminiClient.lastNetworkSlow
            }
        }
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
    fun stop() {
        val wasBusy = activeJob != null
        activeJob?.cancel()
        activeJob = null
        isThinking = false
        stepTrace.clear()
        speaker.stop()
        cancelListening()
        if (wasBusy) respond("Stopped.", speak = false)
    }

    fun cancelPending() {
        if (pending != null) {
            pending = null
            respond("Okay, cancelled.", speak = false)
        }
    }

    // ---- Output -----------------------------------------------------------------------------

    private fun appendMessage(isUser: Boolean, text: String, isError: Boolean = false) {
        messages.add(FreakyChatMessage(id = nextMessageId++, isUser = isUser, text = text, isError = isError))
        persist()
    }

    private fun respond(text: String, isError: Boolean = false, listenAfter: Boolean = false, speak: Boolean = true) {
        appendMessage(isUser = false, text = text, isError = isError)
        if (!speak || !speakReplies) {
            if (listenAfter) startListening()
            return
        }
        cancelListening()
        speaker.speak(text, onDone = if (listenAfter) {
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
        if (!FreakySystemActions.hasPermission(appContext, Manifest.permission.RECORD_AUDIO)) {
            listenAfterPermission = true
            needsMicPermission = true
            return
        }
        speaker.stop()
        hint = ""
        partialTranscript = ""
        isListening = true
        FreakyWakeWordService.setPausedForActiveMic(appContext, true)
        recognizer.startListening("en-IN")
    }

    fun cancelListening() {
        if (isListening || recognizer.isCurrentlyListening()) recognizer.cancelListening()
        stopMicState()
    }

    private fun stopMicState() {
        isListening = false
        micLevel = 0f
        partialTranscript = ""
        FreakyWakeWordService.setPausedForActiveMic(appContext, false)
    }

    fun onMicPermissionResult(granted: Boolean) {
        needsMicPermission = false
        if (granted && listenAfterPermission) startListening()
        else if (!granted) hint = "Microphone permission is needed to talk to Freaky."
        listenAfterPermission = false
    }

    // ---- Conversations ----------------------------------------------------------------------

    /** Saves the current thread (if any) and starts an empty one. */
    fun newConversation() {
        stop()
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
        stop()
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
                if (!title.isNullOrBlank() && id == conversationId) {
                    conversationTitle = title
                    aiTitled = true
                    conversationStore.rename(id, title)
                }
            }
        }
    }

    fun release() {
        activeJob?.cancel()
        cancelListening()
        recognizer.destroy()
        speaker.shutdown()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }
}

private val externalTypes = setOf(
    FreakyCommandType.OPEN_APP, FreakyCommandType.WEB_SEARCH, FreakyCommandType.YOUTUBE_SEARCH,
    FreakyCommandType.OPEN_SETTINGS, FreakyCommandType.QR_SCANNER, FreakyCommandType.EMAIL,
    FreakyCommandType.CALENDAR_EVENT, FreakyCommandType.TAKE_PHOTO, FreakyCommandType.CALL,
    FreakyCommandType.SMS, FreakyCommandType.WHATSAPP_SELF, FreakyCommandType.UI_TASK,
    FreakyCommandType.SET_ALARM, FreakyCommandType.SET_TIMER, FreakyCommandType.WIFI_INFO
)

@Composable
fun rememberFreakyController(): FreakyAssistantController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(context) { FreakyAssistantController(context, scope) }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return controller
}
