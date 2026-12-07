package com.troit.assistant

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.troit.assistant.ui.theme.TroitTheme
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            TroitTheme {
                TroitHome()
            }
        }
    }
}

private const val SCREEN_HOME = "home"
private const val SCREEN_APPS = "apps"
private const val SCREEN_HISTORY = "history"

@Composable
fun TroitHistoryScreen(
    conversations: List<TroitConversation>,
    currentId: Long,
    onOpen: (TroitConversation) -> Unit,
    onDelete: (TroitConversation) -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF020611), Black, Color(0xFF030D20), Color(0xFF071D3D))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text("← BACK", color = Ice, fontSize = 11.sp)
            }
            Text(
                "CHAT HISTORY",
                color = White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )
            Spacer(Modifier.width(48.dp))
        }

        Spacer(Modifier.height(12.dp))

        if (conversations.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No saved chats yet.",
                    color = Ice.copy(alpha = 0.6f),
                    fontSize = 13.sp
                )
            }
            return@Column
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
                    TextButton(onClick = { onDelete(convo) }) {
                        Text("DELETE", color = Color(0xFFFF7A7A), fontSize = 10.sp)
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
fun TroitHome() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val troitSpeaker = remember(context) {
        TroitSpeaker(context.applicationContext)
    }

    val appManager = remember(context) {
        TroitAppManager(context.applicationContext)
    }

    val preferenceManager = remember(context) {
        TroitPreferenceManager(context.applicationContext)
    }

    val appMatcher = remember(appManager, preferenceManager) {
        TroitAppMatcher(appManager, preferenceManager)
    }

    val memoryStore = remember(context) { TroitMemoryStore(context.applicationContext) }
    val conversationStore = remember(context) { TroitConversationStore(context.applicationContext) }

    var currentScreen by remember { mutableStateOf(SCREEN_HOME) }
    var conversationId by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var conversationTitle by remember { mutableStateOf("") }
    var historyItems by remember { mutableStateOf<List<TroitConversation>>(emptyList()) }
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
    var pendingApp by remember { mutableStateOf<TroitApp?>(null) }
    var awaitingConfirmation by remember { mutableStateOf(false) }
    var multipleMatchApps by remember { mutableStateOf<List<TroitApp>>(emptyList()) }
    val messages = remember { mutableStateListOf<TroitChatMessage>() }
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
            TroitChatMessage(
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
        troitSpeaker.speak(message)
    }

    fun launchConfirmedApp(app: TroitApp?) {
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

    fun handleCommandOutcome(outcome: TroitExecutionOutcome) {
        when (outcome) {
            is TroitExecutionOutcome.Completed -> {
                pendingApp = null
                awaitingConfirmation = false
                multipleMatchApps = emptyList()
                respond(outcome.message)
            }
            is TroitExecutionOutcome.NeedsConfirmation -> {
                pendingApp = outcome.app
                awaitingConfirmation = true
                multipleMatchApps = emptyList()
                respond(outcome.message)
            }
            is TroitExecutionOutcome.NeedsSelection -> {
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
        val localCommand = TroitCommandHandler.detectCommand(trimmed)

        if (awaitingConfirmation && localCommand.type == TroitCommandType.UNKNOWN) {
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

        if (localCommand.type != TroitCommandType.UNKNOWN) {
            val apiKey = preferenceManager.getGeminiApiKey()
            val backupKey = preferenceManager.getBackupAiKey()
            stepTrace.clear()
            progressStatus = "Executing..."
            isThinking = true
            activeJob = scope.launch {
                try {
                    val outcome = TroitActionExecutor.execute(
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
                "I didn't understand that. Add a Gemini API key in Apps to enable AI replies.",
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
                val routed = TroitGeminiClient.routeCommand(
                    userInput = trimmed,
                    apiKey = apiKey,
                    history = historySnapshot,
                    backupApiKey = backupKey,
                    memoryBlock = memoryStore.asPromptBlock()
                )
                when (val routeResult = routed) {
                    is GeminiRouteResult.Success -> {
                        val outcome = TroitActionExecutor.execute(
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

    val speechRecognizer = remember(context) {
        TroitSpeechRecognizer(
            context = context.applicationContext,
            onResult = { spokenText ->
                handleUserInput(spokenText)
            },
            onStatus = { status ->
                if (!isThinking) {
                    speechStatus = status
                }
            },
            onError = { error ->
                if (!isThinking) {
                    speechStatus = error
                }
            }
        )
    }

    DisposableEffect(speechRecognizer, troitSpeaker) {
        onDispose {
            speechRecognizer.destroy()
            troitSpeaker.shutdown()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            speechRecognizer.startListening("en-IN")
        } else {
            speechStatus = "Microphone permission denied"
        }
    }

    fun startVoiceInput() {
        val permissionGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (permissionGranted) {
            speechRecognizer.startListening("en-IN")
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    var preloadedApps by remember { mutableStateOf<List<TroitApp>>(emptyList()) }
    LaunchedEffect(appManager) {
        preloadedApps = withContext(Dispatchers.IO) {
            appManager.getInstalledApps().sortedBy { it.name.lowercase() }
        }
    }

    // Persist the thread whenever it changes, so nothing is lost on exit.
    LaunchedEffect(messages.size, conversationId) {
        if (messages.isNotEmpty()) {
            conversationStore.save(conversationId, messages.toList(), conversationTitle)
                ?.let { conversationTitle = it.title }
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
            TroitPreferencesScreen(
                appManager = appManager,
                preferenceManager = preferenceManager,
                initialApps = preloadedApps,
                onBack = { currentScreen = SCREEN_HOME }
            )
        } else if (screen == SCREEN_HISTORY) {
            TroitHistoryScreen(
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
    val isKeyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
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
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // HEADER
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "TROIT",
                color = White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 5.sp
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (messages.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            // Keep the thread in history instead of discarding it.
                            conversationStore.save(conversationId, messages.toList(), conversationTitle)
                            messages.clear()
                            conversationId = System.currentTimeMillis()
                            conversationTitle = ""
                            pendingApp = null
                            awaitingConfirmation = false
                            multipleMatchApps = emptyList()
                            speechStatus = "Tap to speak"
                            troitSpeaker.stop()
                        }
                    ) {
                        Text("NEW", color = Ice.copy(alpha = 0.85f), fontSize = 11.sp)
                    }
                }
                TextButton(
                    onClick = {
                        if (messages.isNotEmpty()) {
                            conversationStore.save(conversationId, messages.toList(), conversationTitle)
                        }
                        historyItems = conversationStore.listConversations()
                        currentScreen = SCREEN_HISTORY
                    }
                ) {
                    Text("CHATS", color = Ice.copy(alpha = 0.85f), fontSize = 11.sp)
                }
                TextButton(onClick = { currentScreen = SCREEN_APPS }) {
                    Text("APPS", color = Ice, fontSize = 11.sp)
                }
            }
        }

        if (messages.isEmpty() && !isThinking) {
            Spacer(Modifier.weight(0.5f))

            // LIQUID GLASS AI ORB (smoothly animated when keyboard opens/closes)
        val orbOuterSize by animateDpAsState(
            targetValue = if (isKeyboardOpen) 118.dp else 230.dp,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbOuter"
        )
        val orbInnerCircleSize by animateDpAsState(
            targetValue = if (isKeyboardOpen) 92.dp else 180.dp,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbCircle"
        )
        val orbSquircleSize by animateDpAsState(
            targetValue = if (isKeyboardOpen) 76.dp else 150.dp,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbSquircle"
        )
        val orbCorner by animateDpAsState(
            targetValue = if (isKeyboardOpen) 22.dp else 42.dp,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbCorner"
        )
        val orbGlowSize by animateDpAsState(
            targetValue = if (isKeyboardOpen) 52.dp else 100.dp,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbGlow"
        )
        val orbLetterScale by animateFloatAsState(
            targetValue = if (isKeyboardOpen) 0.52f else 1f,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "orbLetterScale"
        )

        Box(
            modifier = Modifier.size(orbOuterSize),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .rotate(rotation)
            ) {
                val center = this.center
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF55BFFF).copy(alpha = 0.25f),
                            Color(0xFF126BFF).copy(alpha = 0.10f),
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
                    style = Stroke(width = 3.5f)
                )

                drawArc(
                    color = Color(0xFF70D9FF).copy(alpha = 0.8f),
                    startAngle = 190f,
                    sweepAngle = 85f,
                    useCenter = false,
                    style = Stroke(width = 2f)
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
                                Color(0xFF6DD9FF).copy(alpha = 0.55f),
                                Color(0xFF176DFF).copy(alpha = 0.15f),
                                Color.Transparent
                            )
                        ),
                        CircleShape
                    )
            )

            Text(
                "T",
                color = White,
                fontSize = (58f * orbLetterScale).sp,
                fontWeight = FontWeight.ExtraLight
            )
        }

        AnimatedVisibility(
            visible = !isKeyboardOpen,
            enter = fadeIn(tween(220)) + expandVertically(tween(240, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(200, easing = FastOutSlowInEasing))
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(28.dp))

                Text(
                    "HELLO, I'M TROIT",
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

            Spacer(Modifier.weight(0.5f))
        } else {
            // CONVERSATION FEED (ChatGPT / Gemini style)
            LazyColumn(
                state = chatListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(items = messages, key = { it.id }) { msg ->
                    TroitChatBubble(msg)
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                TroitChatBubble(
                                    TroitChatMessage(
                                        id = -1L,
                                        isUser = false,
                                        text = timelineText
                                    )
                                )
                            }
                            TextButton(
                                onClick = {
                                    activeJob?.cancel()
                                    activeJob = null
                                    isThinking = false
                                    stepTrace.clear()
                                    respond("Stopped.")
                                }
                            ) {
                                Text("STOP", color = Color(0xFFFF8A8A), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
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

        // UNIFIED GLASS INPUT CAPSULE (ChatGPT / Gemini style, centered on 1 line, grows downward)
        Row(
            modifier = Modifier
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
                    enabled = !isThinking,
                    singleLine = false,
                    maxLines = 5,
                    textStyle = TextStyle(color = White, fontSize = 15.sp, lineHeight = 21.sp),
                    cursorBrush = SolidColor(Ice),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitTypedCommand() }),
                    decorationBox = { innerTextField ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (inputText.isEmpty()) {
                                Text(
                                    text = if (isThinking) "Thinking..." else "Ask Troit...",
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

            Spacer(Modifier.width(10.dp))

            if (inputText.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Blue)
                        .semantics { contentDescription = "Send command" }
                        .clickable(enabled = !isThinking) { submitTypedCommand() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "↑",
                        color = White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .semantics { contentDescription = "Speak command" }
                        .clickable(enabled = !isThinking) {
                            focusManager.clearFocus()
                            startVoiceInput()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(10, 18, 26, 15, 22, 11).forEach { height ->
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height((height * pulse).dp)
                                    .clip(CircleShape)
                                    .background(Ice)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun TroitChatBubble(message: TroitChatMessage) {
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
                Text("T", color = White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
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
private fun troitTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = White,
    unfocusedTextColor = White,
    focusedBorderColor = Blue,
    unfocusedBorderColor = Ice.copy(alpha = 0.35f),
    cursorColor = Ice,
    focusedContainerColor = CardBg.copy(alpha = 0.6f),
    unfocusedContainerColor = CardBg.copy(alpha = 0.4f)
)

// =====================================================
// TROIT APP HUB & SETTINGS
// =====================================================

@Composable
fun TroitPreferencesScreen(
    appManager: TroitAppManager,
    preferenceManager: TroitPreferenceManager,
    initialApps: List<TroitApp> = emptyList(),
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

    val accessibilityEnabled = remember(permRefreshTick) {
        TroitSystemActions.isAccessibilityEnabled()
    }
    val contactsGranted = remember(permRefreshTick) {
        TroitSystemActions.hasPermission(context, Manifest.permission.READ_CONTACTS)
    }
    val callPhoneGranted = remember(permRefreshTick) {
        TroitSystemActions.hasPermission(context, Manifest.permission.CALL_PHONE)
    }
    val bluetoothConnectGranted = remember(permRefreshTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            TroitSystemActions.hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
    }
    val writeSettingsGranted = remember(permRefreshTick) {
        TroitSystemActions.canWriteSystemSettings(context)
    }
    val dndAccessGranted = remember(permRefreshTick) {
        TroitSystemActions.hasDndAccess(context)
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
        TroitSystemActions.hasPermission(context, perm)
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        TextButton(
            onClick = {
                if (activeCategory != null) {
                    activeCategory = null
                    searchQuery = ""
                } else {
                    onBack()
                }
            }
        ) {
            Text("← BACK", color = Ice)
        }

        Spacer(Modifier.height(10.dp))

        if (selectedCategory == null) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "App Hub",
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

                Spacer(Modifier.height(20.dp))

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
                        colors = troitTextFieldColors()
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
                                    val (ok, msg) = TroitGeminiClient.verifyApiKey(candidate)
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
                                        val (ok, msg) = TroitGeminiClient.verifyApiKey(activeApiKey)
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
                        colors = troitTextFieldColors()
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
                    PermissionIntegrationRow(
                        title = "Device Control (Accessibility)",
                        subtitle = "Auto-toggle Bluetooth, Wi-Fi, Data & run cross-app UI tasks",
                        granted = accessibilityEnabled,
                        onEnableClick = { TroitSystemActions.openAccessibilitySettings(context) }
                    )
                    PermissionIntegrationRow(
                        title = "Contacts Lookup",
                        subtitle = "Call or message people by name from Contacts",
                        granted = contactsGranted,
                        onEnableClick = {
                            runtimePermLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                        }
                    )
                    PermissionIntegrationRow(
                        title = "Direct Phone Calls",
                        subtitle = "Place calls directly instead of opening the dialer",
                        granted = callPhoneGranted,
                        onEnableClick = {
                            runtimePermLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE))
                        }
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PermissionIntegrationRow(
                            title = "Bluetooth Status Access",
                            subtitle = "Check Bluetooth on/off state instantaneously",
                            granted = bluetoothConnectGranted,
                            onEnableClick = {
                                runtimePermLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
                            }
                        )
                    }
                    PermissionIntegrationRow(
                        title = "Modify System Settings",
                        subtitle = "Change screen brightness & auto-rotate directly",
                        granted = writeSettingsGranted,
                        onEnableClick = { TroitSystemActions.openWriteSettingsPermission(context) }
                    )
                    PermissionIntegrationRow(
                        title = "Do Not Disturb & Silent Mode",
                        subtitle = "Toggle DND or switch ringer to Silent",
                        granted = dndAccessGranted,
                        onEnableClick = { TroitSystemActions.openNotificationPolicySettings(context) }
                    )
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

                Spacer(Modifier.height(24.dp))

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
                        .clip(RoundedCornerShape(20.dp))
                        .background(CardBg)
                        .border(1.dp, Blue.copy(alpha = 0.25f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    categories.forEachIndexed { idx, (category, categoryName, _) ->
                        val preferredPackage = remember(prefRefreshVersion, category) {
                            preferenceManager.getPreferredPackage(category)
                        }
                        val preferredApp = installedApps.firstOrNull {
                            it.packageName == preferredPackage
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    activeCategory = category
                                    searchQuery = ""
                                }
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (preferredApp != null) Blue.copy(alpha = 0.24f)
                                        else Color(0xFF152844)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = (preferredApp?.name ?: categoryName).first().uppercase(),
                                    color = if (preferredApp != null) Ice else White.copy(alpha = 0.7f),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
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
                                    maxLines = 1
                                )
                            }
                            Text(
                                text = "›",
                                color = Ice.copy(alpha = 0.7f),
                                fontSize = 20.sp
                            )
                        }
                        if (idx < categories.lastIndex) {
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
        } else {
            val categoryName = categories.firstOrNull { it.first == selectedCategory }?.second
                ?: selectedCategory.replaceFirstChar { it.uppercase() }

            val currentPreferred = remember(prefRefreshVersion, selectedCategory) {
                preferenceManager.getPreferredPackage(selectedCategory)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Choose $categoryName",
                    color = White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
                if (currentPreferred != null) {
                    TextButton(
                        onClick = {
                            preferenceManager.clearPreference(selectedCategory)
                            prefRefreshVersion++
                            activeCategory = null
                            searchQuery = ""
                        }
                    ) {
                        Text("Clear", color = Ice)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            Text(
                "Find any installed app on your device.",
                color = Ice.copy(alpha = 0.7f),
                fontSize = 13.sp
            )

            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search apps...", color = Color.Gray) },
                leadingIcon = { Text("⌕", color = Ice, fontSize = 22.sp) },
                colors = troitTextFieldColors()
            )

            Spacer(Modifier.height(14.dp))

            Text(
                if (isLoadingApps) "LOADING APPS..." else "${filteredApps.size} APPS FOUND",
                color = Ice,
                fontSize = 11.sp,
                letterSpacing = 1.5.sp
            )

            Spacer(Modifier.height(10.dp))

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
                    items(items = filteredApps, key = { it.packageName }) { app ->
                        val isPreferred = currentPreferred == app.packageName

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(17.dp))
                                .background(CardBg)
                                .border(
                                    1.dp,
                                    if (isPreferred) Blue.copy(alpha = 0.8f) else Ice.copy(alpha = 0.12f),
                                    RoundedCornerShape(17.dp)
                                )
                                .clickable {
                                    preferenceManager.setPreferredApp(selectedCategory, app)
                                    prefRefreshVersion++
                                    activeCategory = null
                                    searchQuery = ""
                                }
                                .padding(15.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(Color(0xFF174B83)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    app.name.firstOrNull()?.uppercase() ?: "?",
                                    color = White,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(Modifier.width(13.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.name, color = White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    if (isPreferred) "Currently selected" else "Installed app",
                                    color = if (isPreferred) AccentGreen else Color.Gray,
                                    fontSize = 11.sp
                                )
                            }

                            Text(
                                if (isPreferred) "✓" else "›",
                                color = if (isPreferred) AccentGreen else Ice,
                                fontSize = 22.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionIntegrationRow(
    title: String,
    subtitle: String,
    granted: Boolean,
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
                text = "ACTIVE",
                color = AccentGreen,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        } else {
            Button(
                onClick = onEnableClick,
                colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = White)
            ) {
                Text("Enable", fontSize = 12.sp)
            }
        }
    }
}
