package com.freaky.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.freaky.assistant.ui.theme.FreakyTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Translucent floating assistant activity triggered by silent "Hey Freaky" hotword
 * or ASSIST/VOICE_COMMAND intents when outside the VoiceInteractionSession.
 */
class FreakyAssistActivity : ComponentActivity() {

    private val incomingWakeCommand = mutableStateOf<String?>(null)
    private val incomingVoiceTrigger = mutableStateOf(false)
    private val incomingWakeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeWakeIntent(intent)

        setContent {
            FreakyTheme {
                FreakyEdgeGlowAssistantOverlay(
                    wakeTick = incomingWakeTick.intValue,
                    wakeCommand = incomingWakeCommand.value,
                    voiceTrigger = incomingVoiceTrigger.value,
                    onConsumeWake = {
                        incomingWakeCommand.value = null
                        incomingVoiceTrigger.value = false
                    },
                    onOpenFullApp = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                        )
                        finish()
                    },
                    onDismiss = { finish() }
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
        val cmd = intent.getStringExtra(MainActivity.EXTRA_WAKE_COMMAND)?.trim()
        val assist = intent.action == Intent.ACTION_ASSIST ||
            intent.action == Intent.ACTION_VOICE_COMMAND ||
            intent.action == MainActivity.ACTION_ASSIST_WAKE ||
            intent.getBooleanExtra(MainActivity.EXTRA_VOICE_TRIGGER, false)
        if (!cmd.isNullOrBlank()) {
            incomingWakeCommand.value = cmd
            incomingVoiceTrigger.value = false
            incomingWakeTick.intValue++
        } else if (assist) {
            incomingVoiceTrigger.value = true
            incomingWakeCommand.value = null
            incomingWakeTick.intValue++
        }
    }
}

/**
 * Google-Assistant-style bottom luminous edge glow + liquid-glass floating Freaky bar.
 * Shared between FreakyVoiceInteractionSession (power button / corner swipe) and FreakyAssistActivity.
 */
@Composable
fun FreakyEdgeGlowAssistantOverlay(
    wakeTick: Int,
    wakeCommand: String?,
    voiceTrigger: Boolean,
    onConsumeWake: () -> Unit,
    onOpenFullApp: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    val freakySpeaker = remember(context) { FreakySpeaker(context.applicationContext) }
    val appManager = remember(context) { FreakyAppManager(context.applicationContext) }
    val preferenceManager = remember(context) { FreakyPreferenceManager(context.applicationContext) }
    val appMatcher = remember(appManager, preferenceManager) { FreakyAppMatcher(appManager, preferenceManager) }
    val memoryStore = remember(context) { FreakyMemoryStore(context.applicationContext) }

    var inputText by remember { mutableStateOf("") }
    var userQuery by remember { mutableStateOf("") }
    var replyText by remember { mutableStateOf("") }
    var isThinking by remember { mutableStateOf(false) }
    var isListening by remember { mutableStateOf(false) }
    var networkSlowAlert by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    BackHandler {
        activeJob?.cancel()
        onDismiss()
    }

    fun executeCommand(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || isThinking) return
        userQuery = trimmed
        replyText = "Thinking..."
        isThinking = true
        networkSlowAlert = FreakySystemActions.checkNetworkQuality(context) != NetworkQuality.GOOD

        val apiKey = preferenceManager.getGeminiApiKey()
        val backupKey = preferenceManager.getBackupAiKey()
        val localCmd = FreakyCommandHandler.detectCommand(trimmed)

        activeJob = scope.launch {
            try {
                if (localCmd.type != FreakyCommandType.UNKNOWN) {
                    val outcome = FreakyActionExecutor.execute(
                        context = context.applicationContext,
                        command = localCmd,
                        appManager = appManager,
                        appMatcher = appMatcher,
                        apiKey = apiKey,
                        backupApiKey = backupKey,
                        onProgress = { replyText = it }
                    )
                    val msg = when (outcome) {
                        is FreakyExecutionOutcome.Completed -> outcome.message
                        is FreakyExecutionOutcome.NeedsConfirmation -> outcome.message
                        is FreakyExecutionOutcome.NeedsSelection -> outcome.message
                    }
                    replyText = msg
                    freakySpeaker.speak(msg)
                } else {
                    when (
                        val routed = FreakyGeminiClient.routeCommand(
                            userInput = trimmed,
                            apiKey = apiKey,
                            backupApiKey = backupKey,
                            memoryBlock = memoryStore.asPromptBlock()
                        )
                    ) {
                        is GeminiRouteResult.Success -> {
                            val outcome = FreakyActionExecutor.execute(
                                context = context.applicationContext,
                                command = routed.command,
                                appManager = appManager,
                                appMatcher = appMatcher,
                                apiKey = apiKey,
                                backupApiKey = backupKey,
                                onProgress = { replyText = it }
                            )
                            val msg = when (outcome) {
                                is FreakyExecutionOutcome.Completed -> outcome.message
                                is FreakyExecutionOutcome.NeedsConfirmation -> outcome.message
                                is FreakyExecutionOutcome.NeedsSelection -> outcome.message
                            }
                            replyText = msg
                            freakySpeaker.speak(msg)
                        }
                        is GeminiRouteResult.Error -> {
                            replyText = routed.message
                            freakySpeaker.speak(routed.message)
                        }
                    }
                }
                if (FreakyGeminiClient.lastNetworkSlow) {
                    networkSlowAlert = true
                }
            } finally {
                isThinking = false
                activeJob = null
            }
        }
    }

    val recognizer = remember(context) {
        FreakySpeechRecognizer(
            context = context.applicationContext,
            onResult = { spoken ->
                isListening = false
                FreakyWakeWordService.setPausedForActiveMic(context, false)
                executeCommand(spoken)
            },
            onStatus = { status ->
                if (status.contains("Listening", true) || status.contains("Hearing", true) || status.contains("Starting", true)) {
                    isListening = true
                } else if (status == "Ready" || status == "Command received") {
                    isListening = false
                }
            },
            onError = { err ->
                isListening = false
                FreakyWakeWordService.setPausedForActiveMic(context, false)
                if (!isThinking) replyText = err
            }
        )
    }

    DisposableEffect(recognizer, freakySpeaker) {
        onDispose {
            isListening = false
            FreakyWakeWordService.setPausedForActiveMic(context, false)
            recognizer.destroy()
            freakySpeaker.shutdown()
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            isListening = true
            FreakyWakeWordService.setPausedForActiveMic(context, true)
            recognizer.startListening("en-IN")
        } else {
            replyText = "Microphone permission required."
        }
    }

    fun toggleMic() {
        if (isListening) {
            recognizer.cancelListening()
            isListening = false
            FreakyWakeWordService.setPausedForActiveMic(context, false)
            return
        }
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (ok) {
            isListening = true
            FreakyWakeWordService.setPausedForActiveMic(context, true)
            recognizer.startListening("en-IN")
        } else {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(wakeTick) {
        val cmd = wakeCommand?.trim()
        if (!cmd.isNullOrBlank()) {
            onConsumeWake()
            executeCommand(cmd)
        } else if (voiceTrigger) {
            onConsumeWake()
            if (!isListening) toggleMic()
        }
    }

    val transition = rememberInfiniteTransition(label = "edgeGlow")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(4500, easing = LinearEasing)),
        label = "spin"
    )
    val glowAlpha by transition.animateFloat(
        initialValue = 0.48f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            tween(950, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowAlpha"
    )
    val voicePulse by transition.animateFloat(
        initialValue = 0.68f,
        targetValue = 1.32f,
        animationSpec = infiniteRepeatable(
            tween(420, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "voicePulse"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    if (isListening) recognizer.cancelListening()
                    activeJob?.cancel()
                    onDismiss()
                }
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        // Luminous Google-Assistant-style bottom & corner sapphire-cyan edge aura
        Canvas(modifier = Modifier.fillMaxSize()) {
            val intensity = if (isListening || isThinking) glowAlpha else 0.42f
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color(0xFF1558D6).copy(alpha = 0.14f * intensity),
                        Color(0xFF238CFF).copy(alpha = 0.42f * intensity),
                        Color(0xFF8BE5FF).copy(alpha = 0.72f * intensity)
                    ),
                    startY = size.height * 0.64f,
                    endY = size.height
                )
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF5AD2FF).copy(alpha = 0.48f * intensity),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.98f),
                    radius = size.width * 0.75f
                ),
                center = Offset(size.width * 0.5f, size.height * 0.98f),
                radius = size.width * 0.75f
            )
        }

        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .displayCutoutPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (userQuery.isNotBlank() || replyText.isNotBlank() || networkSlowAlert) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xF2081832), Color(0xF5030B1A))
                            )
                        )
                        .border(1.dp, Color(0x66BDEBFF), RoundedCornerShape(24.dp))
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .rotate(if (isListening || isThinking) spin else 0f)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.radialGradient(listOf(Color(0xFF3FA4FF), Color(0xFF0A244D)))
                                    )
                                    .border(1.dp, Color(0xFFBDEBFF), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("F", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when {
                                    isListening -> "Listening..."
                                    isThinking -> "Working..."
                                    else -> "FREAKY"
                                },
                                color = Color(0xFFBDEBFF),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.6.sp
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0xFF142E57))
                                    .border(1.dp, Color(0x55238CFF), RoundedCornerShape(999.dp))
                                    .clickable { onOpenFullApp() }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text("FULL APP", color = Color(0xFFBDEBFF), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x33FF5A5A))
                                    .border(1.dp, Color(0x66FF6B6B), RoundedCornerShape(999.dp))
                                    .clickable {
                                        if (isListening) recognizer.cancelListening()
                                        activeJob?.cancel()
                                        onDismiss()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text("✕", color = Color(0xFFFFB4B4), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (networkSlowAlert) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Slow or weak network detected.",
                            color = Color(0xFFFFD88A),
                            fontSize = 11.sp
                        )
                    }

                    if (userQuery.isNotBlank() || replyText.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 190.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            if (userQuery.isNotBlank()) {
                                Text(
                                    text = userQuery,
                                    color = Color(0xFFBDEBFF).copy(alpha = 0.78f),
                                    fontSize = 13.sp
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                            if (replyText.isNotBlank()) {
                                Text(
                                    text = replyText,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    lineHeight = 21.sp
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            // Floating bottom input capsule anchored directly above the luminous edge glow
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xF50B1C38), Color(0xF8040C1D))
                        )
                    )
                    .border(
                        1.4.dp,
                        Brush.linearGradient(
                            listOf(Color(0xAA70D9FF), Color(0xAA238CFF), Color(0xAABDEBFF))
                        ),
                        RoundedCornerShape(28.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .rotate(if (isListening || isThinking) spin else 0f)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(listOf(Color(0xFF3FA4FF), Color(0xFF0A244D)))
                        )
                        .border(1.dp, Color(0xFFBDEBFF), CircleShape)
                        .clickable { onOpenFullApp() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("F", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                Spacer(Modifier.width(10.dp))

                BasicTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    modifier = Modifier.weight(1f),
                    enabled = true,
                    maxLines = 3,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(Color(0xFFBDEBFF)),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (!isThinking && inputText.isNotBlank()) {
                                val txt = inputText.trim()
                                inputText = ""
                                focusManager.clearFocus()
                                executeCommand(txt)
                            }
                        }
                    ),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (inputText.isEmpty()) {
                                Text(
                                    when {
                                        isListening -> "Listening... tap mic to stop"
                                        isThinking -> "Type next command..."
                                        else -> "Ask Freaky..."
                                    },
                                    color = Color(0xFFBDEBFF).copy(alpha = 0.62f),
                                    fontSize = 14.sp
                                )
                            }
                            inner()
                        }
                    }
                )

                Spacer(Modifier.width(6.dp))

                if (isThinking) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x44FF5A5A))
                            .border(1.dp, Color(0x99FF6B6B), RoundedCornerShape(999.dp))
                            .clickable {
                                activeJob?.cancel()
                                activeJob = null
                                isThinking = false
                                replyText = "Stopped."
                            }
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    ) {
                        Text("STOP", color = Color(0xFFFFB4B4), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(6.dp))
                }

                // Voice start/stop toggle button
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (isListening) Color(0x55FF5A5A) else Color(0xFF142E57)
                        )
                        .border(
                            1.dp,
                            if (isListening) Color(0xFFFF8A8A) else Color(0x55BDEBFF),
                            CircleShape
                        )
                        .clickable(enabled = !isThinking) {
                            focusManager.clearFocus()
                            toggleMic()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (isListening) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(9, 16, 11, 15).forEach { h ->
                                Box(
                                    modifier = Modifier
                                        .width(2.5.dp)
                                        .height((h * voicePulse).coerceAtMost(22f).dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(8, 15, 10, 14).forEach { h ->
                                Box(
                                    modifier = Modifier
                                        .width(2.5.dp)
                                        .height(h.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFBDEBFF))
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.width(6.dp))

                // Separate Send button
                val canSend = !isThinking && inputText.isNotBlank()
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (canSend) Color(0xFF238CFF) else Color(0xFF1A2D4A))
                        .clickable(enabled = canSend) {
                            val txt = inputText.trim()
                            inputText = ""
                            focusManager.clearFocus()
                            executeCommand(txt)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "↑",
                        color = if (canSend) Color.White else Color.White.copy(alpha = 0.38f),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
