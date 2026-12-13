package com.freaky.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.freaky.assistant.ui.theme.FreakyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Black = Color(0xFF02040A)
private val Blue = Color(0xFF238CFF)
private val Ice = Color(0xFFBDEBFF)
private val White = Color(0xFFF8FAFF)
private val CardBg = Color(0xFF0D1B30)
private val AccentGreen = Color(0xFF65DDAA)

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_ASSIST_WAKE = "com.freaky.assistant.ACTION_ASSIST_WAKE"
        const val EXTRA_VOICE_TRIGGER = "extra_voice_trigger"
        const val EXTRA_WAKE_COMMAND = "extra_wake_command"
    }

    private val incomingWakeCommand = mutableStateOf<String?>(null)
    private val incomingVoiceTrigger = mutableStateOf(false)
    private val incomingWakeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeWakeIntent(intent)

        setContent {
            FreakyTheme {
                FreakyHome(
                    wakeTick = incomingWakeTick.intValue,
                    wakeCommand = incomingWakeCommand.value,
                    voiceTrigger = incomingVoiceTrigger.value,
                    onConsumeWake = {
                        incomingWakeCommand.value = null
                        incomingVoiceTrigger.value = false
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeWakeIntent(intent)
    }

    private fun consumeWakeIntent(intent: Intent?) {
        intent ?: return
        val wakeCmd = intent.getStringExtra(EXTRA_WAKE_COMMAND)?.trim()
        val isAssistAction = intent.action == Intent.ACTION_ASSIST ||
            intent.action == Intent.ACTION_VOICE_COMMAND ||
            intent.action == ACTION_ASSIST_WAKE ||
            intent.getBooleanExtra(EXTRA_VOICE_TRIGGER, false)
        if (!wakeCmd.isNullOrBlank()) {
            incomingWakeCommand.value = wakeCmd
            incomingVoiceTrigger.value = false
            incomingWakeTick.intValue++
        } else if (isAssistAction) {
            incomingVoiceTrigger.value = true
            incomingWakeCommand.value = null
            incomingWakeTick.intValue++
        }
    }
}

private const val SCREEN_HOME = "home"
private const val SCREEN_APPS = "settings"
private const val SCREEN_HISTORY = "history"

@Composable
private fun FreakyPillButton(
    label: String,
    textColor: Color = Ice,
    bgColor: Color = Color(0xFF0E203D),
    borderColor: Color = Blue.copy(alpha = 0.35f),
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp
        )
    }
}

@Composable
fun FreakyHistoryScreen(
    conversations: List<FreakyConversation>,
    currentId: Long,
    onOpen: (FreakyConversation) -> Unit,
    onDelete: (FreakyConversation) -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF020611), Black, Color(0xFF030D20), Color(0xFF071D3D))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FreakyPillButton(label = "← BACK", onClick = onBack)
                Text(
                    "CHAT HISTORY",
                    color = White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )
                Spacer(Modifier.width(64.dp))
            }

            Spacer(Modifier.height(14.dp))

            if (conversations.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "No saved chats yet.",
                        color = Ice.copy(alpha = 0.6f),
                        fontSize = 13.sp
                    )
                }
                return@Box
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(conversations, key = { it.id }) { convo ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (convo.id == currentId) {
                                    Color(0xFF123A6B).copy(alpha = 0.55f)
                                } else {
                                    Color(0xFF0A1830).copy(alpha = 0.75f)
                                }
                            )
                            .clickable { onOpen(convo) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                convo.title,
                                color = White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "${convo.messages.size} messages · ${relativeTime(convo.updatedAt)}",
                                color = Ice.copy(alpha = 0.6f),
                                fontSize = 11.sp
                            )
                        }
                        FreakyPillButton(
                            label = "DELETE",
                            textColor = Color(0xFFFF8E8E),
                            bgColor = Color(0x28FF5A5A),
                            borderColor = Color(0x55FF6B6B),
                            onClick = { onDelete(convo) }
                        )
                    }
                }
            }
        }
    }
}

private fun relativeTime(millis: Long): String {
    val diff = System.currentTimeMillis() - millis
    val minutes = diff / 60_000
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        days < 7 -> "${days}d ago"
        else -> java.text.SimpleDateFormat("d MMM", java.util.Locale.US)
            .format(java.util.Date(millis))
    }
}

@Composable
fun FreakyHome(
    wakeTick: Int = 0,
    wakeCommand: String? = null,
    voiceTrigger: Boolean = false,
    onConsumeWake: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val freakySpeaker = remember(context) {
        FreakySpeaker(context.applicationContext)
    }

    val appManager = remember(context) {
        FreakyAppManager(context.applicationContext)
    }

    val preferenceManager = remember(context) {
        FreakyPreferenceManager(context.applicationContext)
    }

    val appMatcher = remember(appManager, preferenceManager) {
        FreakyAppMatcher(appManager, preferenceManager)
    }

    val memoryStore = remember(context) { FreakyMemoryStore(context.applicationContext) }
    val conversationStore = remember(context) { FreakyConversationStore(context.applicationContext) }

    var currentScreen by remember { mutableStateOf(SCREEN_HOME) }
    var conversationId by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var conversationTitle by remember { mutableStateOf("") }
    var historyItems by remember { mutableStateOf<List<FreakyConversation>>(emptyList()) }
    var inputText by remember { mutableStateOf("") }
    var speechStatus by remember { mutableStateOf("Tap to speak") }
    var isThinking by remember { mutableStateOf(false) }
    var progressStatus by remember { mutableStateOf("Thinking...") }
    val stepTrace = remember { mutableStateListOf<String>() }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun recordStepProgress(line: String) {
        progressStatus = line
        val stepPrefix = line.substringBefore(":").trim()
        if (stepPrefix.startsWith("Step ")) {
            val idx = stepTrace.indexOfFirst { it.startsWith("$stepPrefix:") }
            if (idx >= 0) {
                stepTrace[idx] = line
            } else {
                stepTrace.add(line)
            }
        }
    }
    var pendingApp by remember { mutableStateOf<FreakyApp?>(null) }
    var awaitingConfirmation by remember { mutableStateOf(false) }
    var multipleMatchApps by remember { mutableStateOf<List<FreakyApp>>(emptyList()) }
    val messages = remember { mutableStateListOf<FreakyChatMessage>() }
    var nextMessageId by remember { mutableLongStateOf(1L) }
    val chatListState = rememberLazyListState()

    LaunchedEffect(messages.size, isThinking) {
        val count = messages.size + if (isThinking) 1 else 0
        if (count > 0) {
            chatListState.animateScrollToItem(count - 1)
        }
    }

    fun appendMessage(isUser: Boolean, text: String, isError: Boolean = false) {
        messages.add(
            FreakyChatMessage(
                id = nextMessageId++,
                isUser = isUser,
                text = text,
                isError = isError
            )
        )
    }

    fun respond(message: String, isError: Boolean = false) {
        appendMessage(isUser = false, text = message, isError = isError)
        speechStatus = "Tap to speak"
        freakySpeaker.speak(message)
    }

    fun launchConfirmedApp(app: FreakyApp?) {
        pendingApp = null
        awaitingConfirmation = false
        multipleMatchApps = emptyList()
        if (app == null) {
            respond("I couldn't find the pending app.")
            return
        }
        if (appManager.launchApp(app)) {
            respond("Opening ${app.name}")
        } else {
            respond("Unable to open ${app.name}.")
        }
    }

    fun handleCommandOutcome(outcome: FreakyExecutionOutcome) {
        when (outcome) {
            is FreakyExecutionOutcome.Completed -> {
                pendingApp = null
                awaitingConfirmation = false
                multipleMatchApps = emptyList()
                respond(outcome.message)
            }
            is FreakyExecutionOutcome.NeedsConfirmation -> {
                pendingApp = outcome.app
                awaitingConfirmation = true
                multipleMatchApps = emptyList()
                respond(outcome.message)
            }
            is FreakyExecutionOutcome.NeedsSelection -> {
                pendingApp = null
                awaitingConfirmation = false
                multipleMatchApps = outcome.apps
                respond(outcome.message)
            }
        }
    }

    fun handleUserInput(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank() || isThinking) return

        val historySnapshot = messages.toList()
        appendMessage(isUser = true, text = trimmed)
        val answer = trimmed.lowercase().replace(Regex("[.!?,]+$"), "").trim()
        val localCommand = FreakyCommandHandler.detectCommand(trimmed)

        if (awaitingConfirmation && localCommand.type == FreakyCommandType.UNKNOWN) {
            when (answer) {
                "yes", "yeah", "yep", "correct", "sure", "okay", "ok", "open it", "do it", "go ahead" -> {
                    launchConfirmedApp(pendingApp)
                }
                "no", "nope", "cancel", "don't", "dont", "stop", "not now" -> {
                    pendingApp = null
                    awaitingConfirmation = false
                    multipleMatchApps = emptyList()
                    respond("Okay, I cancelled that action.")
                }
                else -> respond("Please say yes or no.")
            }
            return
        }

        pendingApp = null
        awaitingConfirmation = false
        multipleMatchApps = emptyList()

        if (localCommand.type != FreakyCommandType.UNKNOWN) {
            val apiKey = preferenceManager.getGeminiApiKey()
            val backupKey = preferenceManager.getBackupAiKey()
            stepTrace.clear()
            progressStatus = "Executing..."
            isThinking = true
            activeJob = scope.launch {
                try {
                    val outcome = FreakyActionExecutor.execute(
                        context = context.applicationContext,
                        command = localCommand,
                        appManager = appManager,
                        appMatcher = appMatcher,
                        apiKey = apiKey,
                        backupApiKey = backupKey,
                        onProgress = ::recordStepProgress
                    )
                    handleCommandOutcome(outcome)
                } finally {
                    isThinking = false
                    stepTrace.clear()
                    activeJob = null
                }
            }
            return
        }

        val apiKey = preferenceManager.getGeminiApiKey()
        val backupKey = preferenceManager.getBackupAiKey()
        if (apiKey.isBlank() && backupKey.isBlank()) {
            respond(
                "I didn't understand that. Add a Gemini API key in Settings to enable AI replies.",
                isError = true
            )
            return
        }

        stepTrace.clear()
        progressStatus = "Thinking..."
        isThinking = true
        speechStatus = "Tap to speak"
        activeJob = scope.launch {
            try {
                val routed = FreakyGeminiClient.routeCommand(
                    userInput = trimmed,
                    apiKey = apiKey,
                    history = historySnapshot,
                    backupApiKey = backupKey,
                    memoryBlock = memoryStore.asPromptBlock()
                )
                when (val routeResult = routed) {
                    is GeminiRouteResult.Success -> {
                        val outcome = FreakyActionExecutor.execute(
                            context = context.applicationContext,
                            command = routeResult.command,
                            appManager = appManager,
                            appMatcher = appMatcher,
                            apiKey = apiKey,
                            backupApiKey = backupKey,
                            onProgress = ::recordStepProgress
                        )
                        handleCommandOutcome(outcome)
                    }
                    is GeminiRouteResult.Error -> {
                        respond(routeResult.message, isError = true)
                    }
                }
            } finally {
                isThinking = false
                stepTrace.clear()
                activeJob = null
            }
        }
    }

    var isListeningVoice by remember { mutableStateOf(false) }
    var networkQuality by remember { mutableStateOf(FreakySystemActions.checkNetworkQuality(context)) }
    var networkAlertDismissed by remember { mutableStateOf(false) }

    val homeLifecycle = LocalLifecycleOwner.current
    DisposableEffect(homeLifecycle) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val q = FreakySystemActions.checkNetworkQuality(context)
                networkQuality = q
                if (q != NetworkQuality.GOOD) networkAlertDismissed = false
            }
        }
        homeLifecycle.lifecycle.addObserver(obs)
        onDispose { homeLifecycle.lifecycle.removeObserver(obs) }
    }

    val speechRecognizer = remember(context) {
        FreakySpeechRecognizer(
            context = context.applicationContext,
            onResult = { spokenText ->
                isListeningVoice = false
                FreakyWakeWordService.setPausedForActiveMic(context, false)
                handleUserInput(spokenText)
            },
            onStatus = { status ->
                if (status.contains("Listening", true) || status.contains("Hearing", true) || status.contains("Starting", true)) {
                    isListeningVoice = true
                } else if (status == "Ready" || status == "Command received") {
                    isListeningVoice = false
                }
                if (!isThinking) {
                    speechStatus = status
                }
            },
            onError = { error ->
                isListeningVoice = false
                FreakyWakeWordService.setPausedForActiveMic(context, false)
                if (!isThinking) {
                    speechStatus = error
                }
            }
        )
    }

    DisposableEffect(speechRecognizer, freakySpeaker) {
        onDispose {
            isListeningVoice = false
            FreakyWakeWordService.setPausedForActiveMic(context, false)
            speechRecognizer.destroy()
            freakySpeaker.shutdown()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            isListeningVoice = true
            FreakyWakeWordService.setPausedForActiveMic(context, true)
            speechRecognizer.startListening("en-IN")
        } else {
            isListeningVoice = false
            speechStatus = "Microphone permission denied"
        }
    }

    fun startVoiceInput() {
        if (isListeningVoice || speechRecognizer.isCurrentlyListening()) {
            speechRecognizer.cancelListening()
            isListeningVoice = false
            speechStatus = "Tap to speak"
            FreakyWakeWordService.setPausedForActiveMic(context, false)
            return
        }
        val permissionGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (permissionGranted) {
            isListeningVoice = true
            FreakyWakeWordService.setPausedForActiveMic(context, true)
            speechRecognizer.startListening("en-IN")
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(Unit) {
        if (preferenceManager.isWakeWordEnabled() &&
            FreakySystemActions.hasPermission(context, Manifest.permission.RECORD_AUDIO)
        ) {
            FreakyWakeWordService.start(context)
        }
    }

    LaunchedEffect(wakeTick) {
        if (wakeTick > 0) {
            val cmd = wakeCommand?.trim()
            if (!cmd.isNullOrBlank()) {
                onConsumeWake()
                handleUserInput(cmd)
            } else if (voiceTrigger) {
                onConsumeWake()
                startVoiceInput()
            }
        }
    }

    var preloadedApps by remember { mutableStateOf<List<FreakyApp>>(emptyList()) }
    LaunchedEffect(appManager) {
        preloadedApps = withContext(Dispatchers.IO) {
            appManager.getInstalledApps().sortedBy { it.name.lowercase() }
        }
    }

    // Persist and summarize the whole thread whenever it grows.
    LaunchedEffect(messages.size, conversationId) {
        if (messages.isNotEmpty()) {
            val snapshot = messages.toList()
            val saved = conversationStore.save(
                id = conversationId,
                messages = snapshot,
                existingTitle = conversationTitle,
                forceAutoTitle = true
            )
            saved?.let { conversationTitle = it.title }
            val currentNetwork = FreakySystemActions.checkNetworkQuality(context)
            val latest = snapshot.lastOrNull()
            networkQuality = when {
                currentNetwork != NetworkQuality.GOOD -> currentNetwork
                FreakyGeminiClient.lastNetworkSlow -> NetworkQuality.LOW
                latest?.isError == true && latest.text.contains("network", ignoreCase = true) -> NetworkQuality.LOW
                else -> NetworkQuality.GOOD
            }
            if (networkQuality != NetworkQuality.GOOD) {
                networkAlertDismissed = false
            }
            if (snapshot.size >= 2 && snapshot.size % 2 == 0) {
                val key = preferenceManager.getGeminiApiKey()
                val backup = preferenceManager.getBackupAiKey()
                val aiTitle = FreakyGeminiClient.summarizeConversationTitle(snapshot, key, backup)
                if (!aiTitle.isNullOrBlank()) {
                    conversationTitle = aiTitle
                    conversationStore.rename(conversationId, aiTitle)
                }
            }
        }
    }

    AnimatedContent(
        targetState = currentScreen,
        transitionSpec = {
            if (targetState != SCREEN_HOME) {
                (fadeIn(tween(220)) + slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { it / 6 })
                    .togetherWith(fadeOut(tween(180)))
            } else {
                (fadeIn(tween(220)) + slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it / 6 })
                    .togetherWith(fadeOut(tween(180)) + slideOutHorizontally(tween(200)) { it / 8 })
            }
        },
        label = "home_apps_transition"
    ) { screen ->
        if (screen == SCREEN_APPS) {
            FreakyPreferencesScreen(
                appManager = appManager,
                preferenceManager = preferenceManager,
                initialApps = preloadedApps,
                onBack = { currentScreen = SCREEN_HOME }
            )
        } else if (screen == SCREEN_HISTORY) {
            FreakyHistoryScreen(
                conversations = historyItems,
                currentId = conversationId,
                onOpen = { convo ->
                    messages.clear()
                    messages.addAll(convo.messages)
                    conversationId = convo.id
                    conversationTitle = convo.title
                    nextMessageId = (convo.messages.maxOfOrNull { it.id } ?: 0L) + 1
                    currentScreen = SCREEN_HOME
                },
                onDelete = { convo ->
                    conversationStore.delete(convo.id)
                    historyItems = conversationStore.listConversations()
                },
                onBack = { currentScreen = SCREEN_HOME }
            )
        } else {

    val focusManager = LocalFocusManager.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        configuration.screenHeightDp < 500
    val isKeyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    BackHandler(enabled = awaitingConfirmation || multipleMatchApps.isNotEmpty() || isThinking) {
        when {
            awaitingConfirmation || multipleMatchApps.isNotEmpty() -> {
                pendingApp = null
                awaitingConfirmation = false
                multipleMatchApps = emptyList()
            }
            isThinking -> {
                activeJob?.cancel()
                activeJob = null
                isThinking = false
                stepTrace.clear()
                respond("Stopped.")
            }
        }
    }

    val transition = rememberInfiniteTransition(label = "liquid")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(16000, easing = LinearEasing)),
        label = "rotation"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            tween(2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val voiceWavePulse by transition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1.38f,
        animationSpec = infiniteRepeatable(
            tween(420, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "voiceWave"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF020611),
                        Black,
                        Color(0xFF030D20),
                        Color(0xFF071D3D)
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding()
            .imePadding()
            .padding(horizontal = if (isLandscape) 28.dp else 20.dp, vertical = if (isLandscape) 10.dp else 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // HEADER
        Row(
            modifier = Modifier
                .widthIn(max = 860.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "FREAKY",
                color = White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 5.sp
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (messages.isNotEmpty()) {
                    FreakyPillButton(
                        label = "NEW",
                        onClick = {
                            conversationStore.save(
                                id = conversationId,
                                messages = messages.toList(),
                                existingTitle = conversationTitle,
                                forceAutoTitle = true
                            )
                            messages.clear()
                            conversationId = System.currentTimeMillis()
                            conversationTitle = ""
                            pendingApp = null
                            awaitingConfirmation = false
                            multipleMatchApps = emptyList()
                            speechStatus = "Tap to speak"
                            freakySpeaker.stop()
                        }
                    )
                }
                FreakyPillButton(
                    label = "CHATS",
                    onClick = {
                        if (messages.isNotEmpty()) {
                            conversationStore.save(
                                id = conversationId,
                                messages = messages.toList(),
                                existingTitle = conversationTitle,
                                forceAutoTitle = true
                            )
                        }
                        historyItems = conversationStore.listConversations()
                        currentScreen = SCREEN_HISTORY
                    }
                )
                FreakyPillButton(
                    label = "SETTINGS",
                    textColor = White,
                    bgColor = Blue.copy(alpha = 0.22f),
                    borderColor = Ice.copy(alpha = 0.4f),
                    onClick = { currentScreen = SCREEN_APPS }
                )
            }
        }

        // LOW NETWORK / OFFLINE ALERT BANNER
        if (networkQuality != NetworkQuality.GOOD && !networkAlertDismissed) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .widthIn(max = 860.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (networkQuality == NetworkQuality.OFFLINE) Color(0x44FF5A5A)
                        else Color(0x3DFFAA2B)
                    )
                    .border(
                        1.dp,
                        if (networkQuality == NetworkQuality.OFFLINE) Color(0x88FF7A7A)
                        else Color(0x88FFC25A),
                        RoundedCornerShape(14.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (networkQuality == NetworkQuality.OFFLINE) {
                        "No internet connection — AI & web replies unavailable."
                    } else if (FreakyGeminiClient.lastLatencyMs > 3_800L) {
                        "Low network (${FreakyGeminiClient.lastLatencyMs} ms) — responses may be slow."
                    } else {
                        "Low network detected — AI & search responses may be slow."
                    },
                    color = Color(0xFFFFE7C2),
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "✕",
                    color = Color(0xFFFFD1A1),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { networkAlertDismissed = true }
                        .padding(horizontal = 4.dp)
                )
            }
        }

        if (messages.isEmpty() && !isThinking) {
            Spacer(Modifier.weight(0.5f))

            // LIQUID GLASS AI ORB (adapts cleanly to portrait, keyboard-open, and landscape)
        val orbOuterSize by animateDpAsState(
            targetValue = when {
                isLandscape -> 112.dp
                isKeyboardOpen -> 118.dp
                isListeningVoice -> 244.dp
                else -> 230.dp
            },
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbOuter"
        )
        val orbInnerCircleSize by animateDpAsState(
            targetValue = when {
                isLandscape -> 88.dp
                isKeyboardOpen -> 92.dp
                isListeningVoice -> 192.dp
                else -> 180.dp
            },
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbCircle"
        )
        val orbSquircleSize by animateDpAsState(
            targetValue = when {
                isLandscape -> 72.dp
                isKeyboardOpen -> 76.dp
                isListeningVoice -> 160.dp
                else -> 150.dp
            },
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbSquircle"
        )
        val orbCorner by animateDpAsState(
            targetValue = if (isKeyboardOpen || isLandscape) 22.dp else 42.dp,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbCorner"
        )
        val orbGlowSize by animateDpAsState(
            targetValue = if (isKeyboardOpen || isLandscape) 52.dp else 100.dp,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbGlow"
        )
        val orbLetterScale by animateFloatAsState(
            targetValue = if (isKeyboardOpen || isLandscape) 0.52f else 1f,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbLetterScale"
        )

        val orbComposable: @Composable () -> Unit = {
            Box(
                modifier = Modifier.size(orbOuterSize),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .rotate(if (isListeningVoice) rotation * 3f else rotation)
                ) {
                    val center = this.center
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF55BFFF).copy(alpha = if (isListeningVoice) 0.42f else 0.25f),
                                Color(0xFF126BFF).copy(alpha = 0.12f),
                                Color.Transparent
                            ),
                            center = center,
                            radius = size.minDimension * 0.5f
                        ),
                        radius = size.minDimension * 0.5f
                    )

                    drawArc(
                        brush = Brush.sweepGradient(
                            listOf(
                                Color.Transparent,
                                Color(0xFF248CFF),
                                Color(0xFFC5F4FF),
                                Color(0xFF356DFF),
                                Color.Transparent
                            )
                        ),
                        startAngle = 25f,
                        sweepAngle = 285f,
                        useCenter = false,
                        style = Stroke(width = if (isListeningVoice) 5.5f else 3.5f)
                    )

                    drawArc(
                        color = Color(0xFF70D9FF).copy(alpha = 0.8f),
                        startAngle = 190f,
                        sweepAngle = 85f,
                        useCenter = false,
                        style = Stroke(width = if (isListeningVoice) 3.5f else 2f)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(orbInnerCircleSize)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF103C79),
                                    Color(0xFF071B3C),
                                    Color(0xFF030B1B)
                                )
                            ),
                            CircleShape
                        )
                )

                Box(
                    modifier = Modifier
                        .size(orbSquircleSize)
                        .rotate(rotation * -0.65f)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFFB5EDFF).copy(alpha = 0.35f),
                                    Color(0xFF278CFF).copy(alpha = 0.10f),
                                    Color(0xFF7D8DFF).copy(alpha = 0.30f)
                                )
                            ),
                            RoundedCornerShape(orbCorner)
                        )
                        .border(
                            1.5.dp,
                            Brush.linearGradient(
                                listOf(Ice, Color.Transparent, Blue, Color.Transparent, Ice)
                            ),
                            RoundedCornerShape(orbCorner)
                        )
                )

                Box(
                    modifier = Modifier
                        .size(orbGlowSize)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    Color(0xFF6DD9FF).copy(alpha = if (isListeningVoice) 0.8f else 0.55f),
                                    Color(0xFF176DFF).copy(alpha = 0.15f),
                                    Color.Transparent
                                )
                            ),
                            CircleShape
                        )
                )

                Text(
                    "F",
                    color = White,
                    fontSize = (58f * orbLetterScale).sp,
                    fontWeight = FontWeight.ExtraLight
                )
            }
        }

        if (isLandscape) {
            Row(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                orbComposable()
                Spacer(Modifier.width(28.dp))
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        "HELLO, I'M FREAKY",
                        color = Ice.copy(alpha = 0.75f),
                        fontSize = 12.sp,
                        letterSpacing = 3.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "How can I help you today?",
                        color = White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.5).sp
                    )
                }
            }
        } else {
            orbComposable()
            AnimatedVisibility(
                visible = !isKeyboardOpen,
                enter = fadeIn(tween(220)) + expandVertically(tween(240, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(200, easing = FastOutSlowInEasing))
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(28.dp))

                    Text(
                        "HELLO, I'M FREAKY",
                        color = Ice.copy(alpha = 0.75f),
                        fontSize = 13.sp,
                        letterSpacing = 3.sp
                    )

                    Spacer(Modifier.height(12.dp))

                    Text(
                        "How can I help\nyou today?",
                        color = White,
                        fontSize = 32.sp,
                        lineHeight = 40.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        letterSpacing = (-1).sp
                    )
                }
            }
        }

            Spacer(Modifier.weight(0.5f))
        } else {
            // CONVERSATION FEED (ChatGPT / Gemini style)
            LazyColumn(
                state = chatListState,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 860.dp)
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(items = messages, key = { it.id }) { msg ->
                    FreakyChatBubble(msg)
                }
                if (isThinking) {
                    item(key = "thinking") {
                        val timelineText = if (stepTrace.isNotEmpty()) {
                            stepTrace.joinToString("\n") { "• $it" }
                        } else {
                            progressStatus
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                FreakyChatBubble(
                                    FreakyChatMessage(
                                        id = -1L,
                                        isUser = false,
                                        text = timelineText
                                    )
                                )
                            }
                            FreakyPillButton(
                                label = "STOP",
                                textColor = Color(0xFFFFB4B4),
                                bgColor = Color(0x45FF4D4D),
                                borderColor = Color(0xAAFF6B6B),
                                onClick = {
                                    activeJob?.cancel()
                                    activeJob = null
                                    isThinking = false
                                    stepTrace.clear()
                                    respond("Stopped.")
                                }
                            )
                        }
                    }
                }
            }
        }

        // CONFIRMATION QUICK ACTIONS
        if (awaitingConfirmation && pendingApp != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
            ) {
                Button(
                    onClick = { launchConfirmedApp(pendingApp) },
                    colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = White)
                ) {
                    Text("Open ${pendingApp?.name}")
                }
                Button(
                    onClick = {
                        pendingApp = null
                        awaitingConfirmation = false
                        respond("Okay, I cancelled that action.")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Ice)
                ) {
                    Text("Cancel")
                }
            }
        }

        // MULTIPLE MATCH APP PICKER
        if (multipleMatchApps.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 190.dp)
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items = multipleMatchApps, key = { it.packageName }) { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(CardBg)
                            .border(1.dp, Blue.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                            .clickable { launchConfirmedApp(app) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(app.name, color = White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Open ›", color = Ice, fontSize = 13.sp)
                    }
                }
            }
        }

        fun submitTypedCommand() {
            val toSend = inputText.trim()
            if (toSend.isBlank() || isThinking) return
            inputText = ""
            focusManager.clearFocus()
            handleUserInput(toSend)
        }

        val micStatusBanner = if (speechStatus != "Tap to speak" && speechStatus != "Command received" && !isThinking) {
            speechStatus
        } else {
            ""
        }

        if (micStatusBanner.isNotBlank()) {
            Text(
                text = micStatusBanner,
                color = Ice.copy(alpha = 0.85f),
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }

        // UNIFIED GLASS INPUT CAPSULE (typing enabled while thinking; separate Voice + Send buttons)
        Row(
            modifier = Modifier
                .widthIn(max = 860.dp)
                .fillMaxWidth()
                .heightIn(min = 66.dp, max = 166.dp)
                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                .clip(RoundedCornerShape(30.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.09f),
                            Color(0xFF278BFF).copy(alpha = 0.19f),
                            Color.White.copy(alpha = 0.07f)
                        )
                    )
                )
                .border(
                    1.dp,
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.42f),
                            Blue.copy(alpha = 0.35f),
                            Ice.copy(alpha = 0.15f)
                        )
                    ),
                    RoundedCornerShape(30.dp)
                )
                .padding(start = 20.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 46.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = true,
                    singleLine = false,
                    maxLines = 5,
                    textStyle = TextStyle(color = White, fontSize = 15.sp, lineHeight = 21.sp),
                    cursorBrush = SolidColor(Ice),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (!isThinking) submitTypedCommand()
                        }
                    ),
                    decorationBox = { innerTextField ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (inputText.isEmpty()) {
                                Text(
                                    text = if (isThinking) "Type next command..." else "Ask Freaky...",
                                    color = Ice.copy(alpha = 0.55f),
                                    fontSize = 15.sp,
                                    maxLines = 1
                                )
                            }
                            innerTextField()
                        }
                    }
                )
            }

            Spacer(Modifier.width(8.dp))

            // Voice start/stop toggle button (always visible, lively equalizer + stop state when listening)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(
                        if (isListeningVoice) Color(0x55FF5A5A)
                        else Color.White.copy(alpha = 0.07f)
                    )
                    .border(
                        1.dp,
                        if (isListeningVoice) Color(0xFFFF8A8A) else Color.Transparent,
                        CircleShape
                    )
                    .semantics {
                        contentDescription = if (isListeningVoice) "Stop voice input" else "Speak command"
                    }
                    .clickable(enabled = !isThinking || isListeningVoice) {
                        focusManager.clearFocus()
                        startVoiceInput()
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val heights = if (isListeningVoice) {
                        listOf(10, 20, 14, 24, 12)
                    } else {
                        listOf(9, 16, 22, 14, 10)
                    }
                    val activePulse = if (isListeningVoice) voiceWavePulse else pulse
                    heights.forEachIndexed { idx, height ->
                        val offsetFactor = if (isListeningVoice && idx % 2 == 1) (2.05f - activePulse) else activePulse
                        Box(
                            modifier = Modifier
                                .width(2.8.dp)
                                .height((height * offsetFactor).coerceIn(5f, 28f).dp)
                                .clip(CircleShape)
                                .background(if (isListeningVoice) White else Ice)
                        )
                    }
                }
            }

            Spacer(Modifier.width(6.dp))

            // Separate Send button (always visible; sends only after execution finishes)
            val canSend = !isThinking && inputText.isNotBlank()
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (canSend) Blue else Color(0xFF162C4E))
                    .border(
                        1.dp,
                        if (canSend) Ice.copy(alpha = 0.55f) else Ice.copy(alpha = 0.14f),
                        CircleShape
                    )
                    .semantics { contentDescription = "Send command" }
                    .clickable(enabled = canSend) { submitTypedCommand() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "↑",
                    color = if (canSend) White else Ice.copy(alpha = 0.35f),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun FreakyChatBubble(message: FreakyChatMessage) {
    if (message.isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                    .background(Color(0xFF153A6E))
                    .border(
                        1.dp,
                        Blue.copy(alpha = 0.45f),
                        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
                    )
                    .padding(horizontal = 16.dp, vertical = 11.dp)
            ) {
                Text(
                    text = message.text,
                    color = White,
                    fontSize = 15.sp,
                    lineHeight = 21.sp
                )
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            listOf(Color(0xFF2B7CE9), Color(0xFF0E2954))
                        )
                    )
                    .border(1.dp, Ice.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("F", color = White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }

            Spacer(Modifier.width(10.dp))

            Box(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                    .background(CardBg.copy(alpha = 0.88f))
                    .border(
                        1.dp,
                        if (message.isError) Color(0xFFFF6B6B).copy(alpha = 0.4f) else Ice.copy(alpha = 0.14f),
                        RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
                    )
                    .padding(horizontal = 15.dp, vertical = 11.dp)
            ) {
                Text(
                    text = message.text,
                    color = if (message.isError) Color(0xFFFFB4B4) else White.copy(alpha = 0.95f),
                    fontSize = 15.sp,
                    lineHeight = 22.sp
                )
            }
        }
    }
}

@Composable
private fun freakyTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = White,
    unfocusedTextColor = White,
    focusedBorderColor = Blue,
    unfocusedBorderColor = Ice.copy(alpha = 0.35f),
    cursorColor = Ice,
    focusedContainerColor = CardBg.copy(alpha = 0.6f),
    unfocusedContainerColor = CardBg.copy(alpha = 0.4f)
)

// =====================================================
// FREAKY APP HUB & SETTINGS
// =====================================================

@Composable
fun FreakyPreferencesScreen(
    appManager: FreakyAppManager,
    preferenceManager: FreakyPreferenceManager,
    initialApps: List<FreakyApp> = emptyList(),
    onBack: () -> Unit
) {
    val categories = listOf(
        Triple("gallery", "Gallery", "▧"),
        Triple("browser", "Browser", "◎"),
        Triple("music", "Music", "♫"),
        Triple("messaging", "Messaging", "✉"),
        Triple("video", "Video", "▷"),
        Triple("camera", "Camera", "◉"),
        Triple("maps", "Maps", "⌖")
    )

    var installedApps by remember { mutableStateOf(initialApps) }
    var isLoadingApps by remember { mutableStateOf(initialApps.isEmpty()) }

    LaunchedEffect(appManager, initialApps) {
        if (initialApps.isNotEmpty()) {
            installedApps = initialApps
            isLoadingApps = false
        } else {
            installedApps = withContext(Dispatchers.IO) {
                appManager.getInstalledApps().sortedBy { it.name.lowercase() }
            }
            isLoadingApps = false
        }
    }

    var activeCategory by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var prefRefreshVersion by remember { mutableIntStateOf(0) }
    var permRefreshTick by remember { mutableIntStateOf(0) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permRefreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val runtimePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permRefreshTick++
    }

    val assistantRoleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        permRefreshTick++
    }

    val accessibilityEnabled = remember(permRefreshTick) {
        FreakySystemActions.isAccessibilityEnabled(context)
    }
    val notificationAccessGranted = remember(permRefreshTick) {
        FreakyNotificationListenerService.hasNotificationAccess(context)
    }
    val wakeWordEnabled = remember(permRefreshTick) {
        preferenceManager.isWakeWordEnabled() && FreakyWakeWordService.isRunning
    }
    var voskDownloadPct by remember { mutableStateOf<Int?>(null) }
    val voskReady = remember(permRefreshTick, voskDownloadPct) {
        FreakyVoskModelManager.isModelReady(context)
    }
    val defaultAssistantGranted = remember(permRefreshTick) {
        FreakySystemActions.isDefaultAssistant(context)
    }
    val shizukuGranted = remember(permRefreshTick) {
        FreakyShizukuOffscreen.hasPermission()
    }
    val shizukuRunning = remember(permRefreshTick) {
        FreakyShizukuOffscreen.isShizukuRunning()
    }
    val shizukuInstalled = remember(permRefreshTick) {
        FreakyShizukuOffscreen.isShizukuInstalled(context)
    }
    var integrationFeedback by remember { mutableStateOf<String?>(null) }
    var settingsSearchQuery by remember { mutableStateOf("") }
    val settingsFilter = settingsSearchQuery.trim().lowercase()
    fun matchesSettingsFilter(vararg terms: String): Boolean {
        if (settingsFilter.isBlank()) return true
        return terms.any { it.lowercase().contains(settingsFilter) }
    }
    val contactsGranted = remember(permRefreshTick) {
        FreakySystemActions.hasPermission(context, Manifest.permission.READ_CONTACTS)
    }
    val callPhoneGranted = remember(permRefreshTick) {
        FreakySystemActions.hasPermission(context, Manifest.permission.CALL_PHONE)
    }
    val bluetoothConnectGranted = remember(permRefreshTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            FreakySystemActions.hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
    }
    val writeSettingsGranted = remember(permRefreshTick) {
        FreakySystemActions.canWriteSystemSettings(context)
    }
    val dndAccessGranted = remember(permRefreshTick) {
        FreakySystemActions.hasDndAccess(context)
    }

    val prefScope = rememberCoroutineScope()
    var apiKeyInput by remember { mutableStateOf("") }
    var apiKeyFeedback by remember { mutableStateOf<String?>(null) }
    var apiKeyFeedbackError by remember { mutableStateOf(false) }
    var isVerifyingKey by remember { mutableStateOf(false) }
    val activeApiKey = remember(prefRefreshVersion) { preferenceManager.getGeminiApiKey() }
    val hasCustomKey = remember(prefRefreshVersion) { preferenceManager.hasCustomGeminiApiKey() }
    val photosGranted = remember(permRefreshTick) {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        FreakySystemActions.hasPermission(context, perm)
    }

    val selectedCategory = activeCategory

    BackHandler {
        if (activeCategory != null) {
            activeCategory = null
            searchQuery = ""
        } else {
            onBack()
        }
    }

    val filteredApps = remember(installedApps, searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) installedApps else installedApps.filter { it.name.contains(q, ignoreCase = true) }
    }

    val backgroundBrush = Brush.verticalGradient(
        listOf(Color(0xFF020611), Black, Color(0xFF071D3D))
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
    Column(
        modifier = Modifier
            .widthIn(max = 760.dp)
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        FreakyPillButton(
            label = "← BACK",
            onClick = {
                if (activeCategory != null) {
                    activeCategory = null
                    searchQuery = ""
                } else {
                    onBack()
                }
            }
        )

        Spacer(Modifier.height(10.dp))

        if (selectedCategory == null) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "Settings",
                    color = White,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    "Configure Gemini AI and preferred apps.",
                    color = Ice.copy(alpha = 0.7f),
                    fontSize = 14.sp
                )

                Spacer(Modifier.height(14.dp))

                OutlinedTextField(
                    value = settingsSearchQuery,
                    onValueChange = { settingsSearchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search inside Settings...", color = Color.Gray) },
                    leadingIcon = { Text("⌕", color = Ice, fontSize = 20.sp) },
                    trailingIcon = {
                        if (settingsSearchQuery.isNotEmpty()) {
                            Text(
                                "✕",
                                color = Ice,
                                modifier = Modifier
                                    .clickable { settingsSearchQuery = "" }
                                    .padding(8.dp)
                            )
                        }
                    },
                    colors = freakyTextFieldColors()
                )

                Spacer(Modifier.height(18.dp))

                if (matchesSettingsFilter("gemini", "api", "key", "groq", "backup", "brain", "ai")) {
                // GEMINI API KEY SETTINGS CARD
                Text(
                    "GEMINI AI BRAIN (gemini-3.5-flash-lite)",
                    color = Ice,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(CardBg)
                        .border(1.dp, Blue.copy(alpha = 0.3f), RoundedCornerShape(20.dp))
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val masked = if (activeApiKey.length > 8) {
                            "${activeApiKey.take(4)}••••${activeApiKey.takeLast(4)}"
                        } else if (activeApiKey.isNotBlank()) {
                            "••••"
                        } else {
                            "No key configured"
                        }
                        Column {
                            Text(
                                text = if (hasCustomKey) "Personal API Key" else if (activeApiKey.isNotBlank()) "Build Key" else "Gemini Key Required",
                                color = White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = masked,
                                color = Ice.copy(alpha = 0.65f),
                                fontSize = 12.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (activeApiKey.isNotBlank()) AccentGreen.copy(alpha = 0.16f)
                                    else Color(0xFFFF6B6B).copy(alpha = 0.16f)
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (activeApiKey.isNotBlank()) "CONFIGURED" else "MISSING",
                                color = if (activeApiKey.isNotBlank()) AccentGreen else Color(0xFFFF8A8A),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = {
                            apiKeyInput = it
                            apiKeyFeedback = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        placeholder = { Text("Paste Gemini API key (AIza...)", color = Color.Gray) },
                        colors = freakyTextFieldColors()
                    )

                    Spacer(Modifier.height(10.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                val candidate = apiKeyInput.trim()
                                isVerifyingKey = true
                                apiKeyFeedback = "Verifying with Google Gemini..."
                                apiKeyFeedbackError = false
                                prefScope.launch {
                                    val (ok, msg) = FreakyGeminiClient.verifyApiKey(candidate)
                                    isVerifyingKey = false
                                    if (ok) {
                                        preferenceManager.setGeminiApiKey(candidate)
                                        apiKeyInput = ""
                                        prefRefreshVersion++
                                        apiKeyFeedback = msg
                                        apiKeyFeedbackError = false
                                    } else {
                                        apiKeyFeedback = msg
                                        apiKeyFeedbackError = true
                                    }
                                }
                            },
                            enabled = apiKeyInput.isNotBlank() && !isVerifyingKey,
                            colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = White)
                        ) {
                            Text(if (isVerifyingKey) "Checking..." else "Verify & Save")
                        }
                        if (activeApiKey.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    isVerifyingKey = true
                                    apiKeyFeedback = "Testing active key..."
                                    apiKeyFeedbackError = false
                                    prefScope.launch {
                                        val (ok, msg) = FreakyGeminiClient.verifyApiKey(activeApiKey)
                                        isVerifyingKey = false
                                        apiKeyFeedback = msg
                                        apiKeyFeedbackError = !ok
                                    }
                                },
                                enabled = !isVerifyingKey
                            ) {
                                Text("Test", color = Ice)
                            }
                        }
                        if (hasCustomKey) {
                            TextButton(
                                onClick = {
                                    preferenceManager.clearGeminiApiKey()
                                    prefRefreshVersion++
                                    apiKeyFeedback = "Saved key removed."
                                    apiKeyFeedbackError = false
                                },
                                enabled = !isVerifyingKey
                            ) {
                                Text("Clear", color = Color(0xFFFF8A8A))
                            }
                        }
                    }

                    apiKeyFeedback?.let { feedback ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = feedback,
                            color = if (apiKeyFeedbackError) Color(0xFFFF8A8A) else AccentGreen,
                            fontSize = 12.sp
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(Ice.copy(alpha = 0.10f))
                    )
                    Spacer(Modifier.height(12.dp))

                    val activeBackupKey = remember(prefRefreshVersion) { preferenceManager.getBackupAiKey() }
                    var backupKeyInput by remember { mutableStateOf("") }
                    var backupFeedback by remember { mutableStateOf<String?>(null) }

                    Text(
                        text = "Backup AI Key (Optional Failover)",
                        color = White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (activeBackupKey.isNotBlank()) {
                            val kind = if (activeBackupKey.startsWith("gsk_", true)) "Groq" else "Gemini"
                            "$kind backup active (${activeBackupKey.take(4)}••••${activeBackupKey.takeLast(4)})"
                        } else {
                            "Paste a free Groq key (gsk_...) or 2nd Gemini key to auto-failover on rate limits"
                        },
                        color = if (activeBackupKey.isNotBlank()) AccentGreen else Ice.copy(alpha = 0.6f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )

                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = backupKeyInput,
                        onValueChange = {
                            backupKeyInput = it
                            backupFeedback = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        placeholder = { Text("Paste Groq (gsk_...) or 2nd Gemini key", color = Color.Gray) },
                        colors = freakyTextFieldColors()
                    )

                    Spacer(Modifier.height(8.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                preferenceManager.setBackupAiKey(backupKeyInput)
                                backupKeyInput = ""
                                prefRefreshVersion++
                                backupFeedback = "Backup key saved."
                            },
                            enabled = backupKeyInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = White)
                        ) {
                            Text("Save Backup", fontSize = 12.sp)
                        }
                        if (activeBackupKey.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    preferenceManager.clearBackupAiKey()
                                    prefRefreshVersion++
                                    backupFeedback = "Backup key removed."
                                }
                            ) {
                                Text("Clear", color = Color(0xFFFF8A8A), fontSize = 12.sp)
                            }
                        }
                    }

                    backupFeedback?.let { msg ->
                        Spacer(Modifier.height(4.dp))
                        Text(msg, color = AccentGreen, fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(24.dp))
                }

                val showAccessibilityRow = matchesSettingsFilter("device control", "accessibility", "bluetooth", "wifi", "ui")
                val showNotifRow = matchesSettingsFilter("notification", "message", "reply", "unread")
                val showWakeRow = matchesSettingsFilter("hey freaky", "wake word", "voice", "listening")
                val showAssistRow = matchesSettingsFilter("default assistant", "power button", "corner", "role")
                val showShizukuRow = matchesSettingsFilter("shizuku", "shizuku-next", "off-screen", "virtual display")
                val showContactsRow = matchesSettingsFilter("contacts", "call", "message")
                val showCallsRow = matchesSettingsFilter("phone calls", "call", "dialer")
                val showBtStatusRow = matchesSettingsFilter("bluetooth", "status")
                val showWriteSettingsRow = matchesSettingsFilter("modify system", "brightness", "auto-rotate")
                val showDndRow = matchesSettingsFilter("do not disturb", "dnd", "silent")
                val showPhotosRow = matchesSettingsFilter("photos", "images", "gallery")
                val anyIntegrationVisible = showAccessibilityRow || showNotifRow || showWakeRow ||
                    showAssistRow || showShizukuRow || showContactsRow || showCallsRow ||
                    showBtStatusRow || showWriteSettingsRow || showDndRow || showPhotosRow

                if (anyIntegrationVisible) {
                Text(
                    "MOBILE INTEGRATIONS & PERMISSIONS",
                    color = Ice,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(CardBg)
                        .border(1.dp, Blue.copy(alpha = 0.25f), RoundedCornerShape(20.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (showAccessibilityRow) {
                    PermissionIntegrationRow(
                        title = "Device Control (Accessibility)",
                        subtitle = "Auto-toggle Bluetooth, Wi-Fi, Data & run cross-app UI tasks",
                        granted = accessibilityEnabled,
                        onEnableClick = { FreakySystemActions.openAccessibilitySettings(context) }
                    )
                    }
                    if (showNotifRow) {
                    PermissionIntegrationRow(
                        title = "Notification Reading & Reply",
                        subtitle = "Read unread messages & send inline replies in background",
                        granted = notificationAccessGranted,
                        onEnableClick = { FreakyNotificationListenerService.openNotificationAccessSettings(context) }
                    )
                    }
                    if (showWakeRow) {
                    PermissionIntegrationRow(
                        title = "Hey Freaky Wake Word (Option B)",
                        subtitle = when {
                            voskDownloadPct != null -> "Downloading silent offline model (${voskDownloadPct}%)..."
                            wakeWordEnabled -> "Silent Vosk offline listener active (0 chimes)"
                            voskReady -> "Silent offline listener ready (or use Power Button for Option A)"
                            else -> "Tap Enable to download 36 MB offline Vosk model for chime-free \"Hey Freaky\""
                        },
                        granted = false,
                        actionLabel = when {
                            voskDownloadPct != null -> "Downloading..."
                            wakeWordEnabled -> "Turn Off"
                            else -> "Enable"
                        },
                        statusOverride = if (wakeWordEnabled) "ACTIVE" else null,
                        onEnableClick = {
                            if (voskDownloadPct != null) return@PermissionIntegrationRow
                            if (wakeWordEnabled) {
                                FreakySystemActions.setWakeWordListening(context, false)
                                permRefreshTick++
                            } else {
                                val needed = buildList {
                                    if (!FreakySystemActions.hasPermission(context, Manifest.permission.RECORD_AUDIO)) {
                                        add(Manifest.permission.RECORD_AUDIO)
                                    }
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !FreakySystemActions.hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                                    ) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }
                                if (needed.isNotEmpty()) {
                                    runtimePermLauncher.launch(needed.toTypedArray())
                                } else if (FreakyVoskModelManager.isModelReady(context)) {
                                    FreakySystemActions.setWakeWordListening(context, true)
                                    permRefreshTick++
                                } else {
                                    voskDownloadPct = 0
                                    prefScope.launch {
                                        val dir = FreakyVoskModelManager.ensureModelReady(context) { pct ->
                                            voskDownloadPct = pct
                                        }
                                        voskDownloadPct = null
                                        if (dir != null) {
                                            FreakySystemActions.setWakeWordListening(context, true)
                                            integrationFeedback = "Silent \"Hey Freaky\" wake word is active."
                                        } else {
                                            integrationFeedback = "Could not download offline wake model. Check internet and try again."
                                        }
                                        permRefreshTick++
                                    }
                                }
                            }
                        }
                    )
                    }
                    if (showAssistRow) {
                    PermissionIntegrationRow(
                        title = "Default Assistant App",
                        subtitle = "Trigger Freaky via power button or corner swipe",
                        granted = defaultAssistantGranted,
                        onEnableClick = {
                            val opened = FreakySystemActions.openDefaultAssistantSettings(context)
                            if (!opened) {
                                integrationFeedback = "Could not open Default Assistant settings on this ROM."
                            }
                        }
                    )
                    }
                    if (showShizukuRow) {
                    PermissionIntegrationRow(
                        title = "Off-Screen Automation (Shizuku-Next)",
                        subtitle = when {
                            shizukuRunning -> "VirtualDisplay + Shizuku-Next input without taking over screen"
                            shizukuInstalled -> "Start Shizuku-Next app for Tier 3 background screen tasks"
                            else -> "Install Shizuku-Next for Tier 3 off-screen VirtualDisplay tasks"
                        },
                        granted = shizukuGranted,
                        actionLabel = when {
                            shizukuRunning -> "Authorize"
                            shizukuInstalled -> "Open Shizuku-Next"
                            else -> "Get Shizuku-Next"
                        },
                        onEnableClick = {
                            if (shizukuRunning) {
                                FreakyShizukuOffscreen.requestPermission()
                                permRefreshTick++
                            } else {
                                val (_, msg) = FreakyShizukuOffscreen.openShizukuOrDownload(context)
                                integrationFeedback = msg
                            }
                        }
                    )
                    }
                    integrationFeedback?.let { note ->
                        Text(
                            text = note,
                            color = Ice.copy(alpha = 0.85f),
                            fontSize = 11.sp
                        )
                    }
                    if (showContactsRow) {
                    PermissionIntegrationRow(
                        title = "Contacts Lookup",
                        subtitle = "Call or message people by name from Contacts",
                        granted = contactsGranted,
                        onEnableClick = {
                            runtimePermLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                        }
                    )
                    }
                    if (showCallsRow) {
                    PermissionIntegrationRow(
                        title = "Direct Phone Calls",
                        subtitle = "Place calls directly instead of opening the dialer",
                        granted = callPhoneGranted,
                        onEnableClick = {
                            runtimePermLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE))
                        }
                    )
                    }
                    if (showBtStatusRow && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PermissionIntegrationRow(
                            title = "Bluetooth Status Access",
                            subtitle = "Check Bluetooth on/off state instantaneously",
                            granted = bluetoothConnectGranted,
                            onEnableClick = {
                                runtimePermLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
                            }
                        )
                    }
                    if (showWriteSettingsRow) {
                    PermissionIntegrationRow(
                        title = "Modify System Settings",
                        subtitle = "Change screen brightness & auto-rotate directly",
                        granted = writeSettingsGranted,
                        onEnableClick = { FreakySystemActions.openWriteSettingsPermission(context) }
                    )
                    }
                    if (showDndRow) {
                    PermissionIntegrationRow(
                        title = "Do Not Disturb & Silent Mode",
                        subtitle = "Toggle DND or switch ringer to Silent",
                        granted = dndAccessGranted,
                        onEnableClick = { FreakySystemActions.openNotificationPolicySettings(context) }
                    )
                    }
                    if (showPhotosRow) {
                    PermissionIntegrationRow(
                        title = "Photos & Images Access",
                        subtitle = "Count & inspect local gallery images",
                        granted = photosGranted,
                        onEnableClick = {
                            val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                Manifest.permission.READ_MEDIA_IMAGES
                            } else {
                                Manifest.permission.READ_EXTERNAL_STORAGE
                            }
                            runtimePermLauncher.launch(arrayOf(perm))
                        }
                    )
                    }
                }

                Spacer(Modifier.height(24.dp))
                }

                val filteredCategories = categories.filter { (cat, catName, _) ->
                    val prefPkg = preferenceManager.getPreferredPackage(cat)
                    val prefName = installedApps.firstOrNull { it.packageName == prefPkg }?.name.orEmpty()
                    matchesSettingsFilter(cat, catName, prefName, "default apps")
                }

                if (filteredCategories.isNotEmpty()) {
                Text(
                    "DEFAULT APPS",
                    color = Ice,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(CardBg)
                        .border(1.dp, Blue.copy(alpha = 0.25f), RoundedCornerShape(22.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    filteredCategories.forEachIndexed { idx, (category, categoryName, symbol) ->
                        val preferredPackage = remember(prefRefreshVersion, category) {
                            preferenceManager.getPreferredPackage(category)
                        }
                        val preferredApp = installedApps.firstOrNull {
                            it.packageName == preferredPackage
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    activeCategory = category
                                    searchQuery = ""
                                }
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FreakyAppIconBadge(
                                appManager = appManager,
                                packageName = preferredApp?.packageName,
                                fallbackText = symbol,
                                sizeDp = 42,
                                highlight = preferredApp != null
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = categoryName,
                                    color = White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = preferredApp?.name
                                        ?: if (isLoadingApps) "Loading apps..." else "System default",
                                    color = if (preferredApp != null) AccentGreen else Ice.copy(alpha = 0.55f),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (preferredApp != null) Blue.copy(alpha = 0.18f)
                                        else Color.White.copy(alpha = 0.05f)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = if (preferredApp != null) "Change" else "Choose",
                                    color = Ice,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        if (idx < filteredCategories.lastIndex) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(Ice.copy(alpha = 0.08f))
                            )
                        }
                    }
                }
                }
            }
        } else {
            val categoryName = categories.firstOrNull { it.first == selectedCategory }?.second
                ?: selectedCategory.replaceFirstChar { it.uppercase() }

            val currentPreferred = remember(prefRefreshVersion, selectedCategory) {
                preferenceManager.getPreferredPackage(selectedCategory)
            }
            val recommendedApps = remember(filteredApps, selectedCategory) {
                filteredApps.filter { appManager.isRecommendedForCategory(it, selectedCategory) }
            }
            val otherApps = remember(filteredApps, selectedCategory) {
                filteredApps.filterNot { appManager.isRecommendedForCategory(it, selectedCategory) }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "Default $categoryName",
                        color = White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "${filteredApps.size} installed apps",
                        color = Ice.copy(alpha = 0.65f),
                        fontSize = 12.sp
                    )
                }
                if (currentPreferred != null) {
                    FreakyPillButton(
                        label = "USE SYSTEM DEFAULT",
                        textColor = Color(0xFFFFB4B4),
                        bgColor = Color(0x28FF5A5A),
                        borderColor = Color(0x55FF6B6B),
                        onClick = {
                            preferenceManager.clearPreference(selectedCategory)
                            prefRefreshVersion++
                            activeCategory = null
                            searchQuery = ""
                        }
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search apps by name...", color = Color.Gray) },
                leadingIcon = { Text("⌕", color = Ice, fontSize = 22.sp) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        Text(
                            "✕",
                            color = Ice,
                            modifier = Modifier
                                .clickable { searchQuery = "" }
                                .padding(8.dp)
                        )
                    }
                },
                colors = freakyTextFieldColors()
            )

            Spacer(Modifier.height(14.dp))

            if (!isLoadingApps && filteredApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No apps found", color = White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(7.dp))
                        Text("Try another app name.", color = Color.Gray, fontSize = 13.sp)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    if (recommendedApps.isNotEmpty()) {
                        item(key = "header_recommended") {
                            Text(
                                "RECOMMENDED FOR ${categoryName.uppercase()}",
                                color = Ice,
                                fontSize = 11.sp,
                                letterSpacing = 1.6.sp,
                                modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
                            )
                        }
                        items(items = recommendedApps, key = { "rec_${it.packageName}" }) { app ->
                            FreakyAppPickerRow(
                                app = app,
                                appManager = appManager,
                                isPreferred = currentPreferred == app.packageName,
                                onClick = {
                                    preferenceManager.setPreferredApp(selectedCategory, app)
                                    prefRefreshVersion++
                                    activeCategory = null
                                    searchQuery = ""
                                }
                            )
                        }
                    }
                    if (otherApps.isNotEmpty()) {
                        item(key = "header_all") {
                            Text(
                                if (recommendedApps.isNotEmpty()) "ALL INSTALLED APPS" else "INSTALLED APPS",
                                color = Ice.copy(alpha = 0.7f),
                                fontSize = 11.sp,
                                letterSpacing = 1.6.sp,
                                modifier = Modifier.padding(top = if (recommendedApps.isNotEmpty()) 8.dp else 2.dp, bottom = 2.dp)
                            )
                        }
                        items(items = otherApps, key = { "all_${it.packageName}" }) { app ->
                            FreakyAppPickerRow(
                                app = app,
                                appManager = appManager,
                                isPreferred = currentPreferred == app.packageName,
                                onClick = {
                                    preferenceManager.setPreferredApp(selectedCategory, app)
                                    prefRefreshVersion++
                                    activeCategory = null
                                    searchQuery = ""
                                }
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun FreakyAppIconBadge(
    appManager: FreakyAppManager,
    packageName: String?,
    fallbackText: String,
    sizeDp: Int = 42,
    highlight: Boolean = false
) {
    var iconBitmap by remember(packageName) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(packageName) {
        iconBitmap = if (!packageName.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                appManager.loadAppIcon(packageName)
            }
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(
                if (highlight) Blue.copy(alpha = 0.25f) else Color(0xFF152A4A)
            )
            .border(
                1.dp,
                if (highlight) Blue.copy(alpha = 0.55f) else Ice.copy(alpha = 0.14f),
                RoundedCornerShape(13.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        val bmp = iconBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .clip(RoundedCornerShape(9.dp))
            )
        } else {
            Text(
                text = fallbackText,
                color = if (highlight) Ice else White.copy(alpha = 0.85f),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun FreakyAppPickerRow(
    app: FreakyApp,
    appManager: FreakyAppManager,
    isPreferred: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (isPreferred) Color(0xFF122C54) else CardBg)
            .border(
                1.dp,
                if (isPreferred) Blue.copy(alpha = 0.85f) else Ice.copy(alpha = 0.12f),
                RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FreakyAppIconBadge(
            appManager = appManager,
            packageName = app.packageName,
            fallbackText = app.name.firstOrNull()?.uppercase() ?: "?",
            sizeDp = 44,
            highlight = isPreferred
        )

        Spacer(Modifier.width(13.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.name,
                color = White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = app.packageName,
                color = Ice.copy(alpha = 0.45f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(
                    if (isPreferred) AccentGreen.copy(alpha = 0.18f)
                    else Blue.copy(alpha = 0.16f)
                )
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(
                text = if (isPreferred) "SELECTED ✓" else "Select",
                color = if (isPreferred) AccentGreen else Ice,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun PermissionIntegrationRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String = "Enable",
    statusOverride: String? = null,
    onEnableClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = Ice.copy(alpha = 0.65f),
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
        if (granted) {
            Text(
                text = statusOverride ?: "ACTIVE",
                color = AccentGreen,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        } else {
            Column(horizontalAlignment = Alignment.End) {
                if (statusOverride != null) {
                    Text(
                        text = statusOverride,
                        color = AccentGreen,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Button(
                    onClick = onEnableClick,
                    colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = White)
                ) {
                    Text(actionLabel, fontSize = 12.sp)
                }
            }
        }
    }
}
