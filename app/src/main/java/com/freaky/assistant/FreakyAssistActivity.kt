package com.freaky.assistant

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.ime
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.freaky.assistant.ui.ChoicePanel
import com.freaky.assistant.ui.FreakyColors
import com.freaky.assistant.ui.FreakyIcon
import com.freaky.assistant.ui.FreakyIconView
import com.freaky.assistant.ui.ThinkingDots
import com.freaky.assistant.ui.pressable
import com.freaky.assistant.ui.rememberShimmer
import com.freaky.assistant.ui.theme.FreakyTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Translucent floating assistant activity, used by the "Hey Freaky" wake word and by
 * ASSIST / VOICE_COMMAND intents. The power button uses the same overlay inside
 * [FreakyVoiceInteractionSession].
 */
class FreakyAssistActivity : ComponentActivity() {

    private val wakeCommand = mutableStateOf<String?>(null)
    private val voiceTrigger = mutableStateOf(false)
    private val openTick = mutableIntStateOf(0)
    private val visible = mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) consumeWakeIntent(intent)
        setContent {
            FreakyTheme {
                FreakyAssistOverlay(
                    openTick = openTick.intValue,
                    visible = visible.value,
                    wakeCommand = wakeCommand.value,
                    voiceTrigger = voiceTrigger.value,
                    onConsumeWake = {
                        wakeCommand.value = null
                        voiceTrigger.value = false
                    },
                    onOpenFullApp = {
                        startActivity(
                            Intent(this, MainActivity::class.java).addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            )
                        )
                        finish()
                    },
                    // Another app is coming to the front: stay alive behind it so a running task
                    // continues, instead of finishing and cancelling it.
                    onStepAside = { moveTaskToBack(true) },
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

    override fun onStart() {
        super.onStart()
        FreakyUpdater.useStarted()
        visible.value = true
    }

    override fun onStop() {
        super.onStop()
        FreakyUpdater.useEnded()
        visible.value = false
    }

    private fun consumeWakeIntent(intent: Intent?) {
        intent ?: return
        // Other apps can open this screen too, so the command never travels in the intent.
        val cmd = FreakyWakeWordService.takeCommand()
        val assist = intent.action == Intent.ACTION_ASSIST ||
            intent.action == Intent.ACTION_VOICE_COMMAND ||
            intent.action == MainActivity.ACTION_ASSIST_WAKE ||
            intent.getBooleanExtra(MainActivity.EXTRA_VOICE_TRIGGER, false)
        if (!cmd.isNullOrBlank()) {
            wakeCommand.value = cmd
            voiceTrigger.value = false
        } else {
            wakeCommand.value = null
            voiceTrigger.value = assist
        }
        openTick.intValue++
    }
}

/**
 * Freaky's floating assistant: a luminous edge that rises around the screen (reacting to the
 * user's voice), a glass reply card and the input capsule. Every opening is a fresh session.
 */
@Composable
fun FreakyAssistOverlay(
    openTick: Int,
    visible: Boolean,
    wakeCommand: String?,
    voiceTrigger: Boolean,
    onConsumeWake: () -> Unit,
    onOpenFullApp: () -> Unit,
    onDismiss: () -> Unit,
    onStepAside: () -> Unit = onDismiss
) {
    val controller = rememberFreakyController()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var input by remember { mutableStateOf("") }
    val reveal = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }

    // A VoiceInteractionSession has no ActivityResultRegistry, so permission prompts can only be
    // shown from the activity host. In the session, hand off to the full app instead.
    if (LocalActivityResultRegistryOwner.current != null) {
        val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            controller.onMicPermissionResult(it)
        }
        LaunchedEffect(controller.needsMicPermission) {
            if (controller.needsMicPermission) micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    } else {
        LaunchedEffect(controller.needsMicPermission) {
            if (controller.needsMicPermission) {
                controller.onMicPermissionResult(false)
                onOpenFullApp()
            }
        }
    }

    fun close() {
        if (leaving) return
        leaving = true
        controller.cancelListening()
        controller.stopSpeaking()
        scope.launch {
            reveal.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
            onDismiss()
        }
    }

    // Step aside (without cancelling the running task) when Freaky acts in another app.
    var permissionAnswer by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val askPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { allowed -> permissionAnswer?.invoke(allowed); permissionAnswer = null }
    LaunchedEffect(controller) {
        controller.onNeedPermission = { permission, answer ->
            permissionAnswer = answer
            askPermission.launch(permission)
        }
        controller.onExternalAction = {
            controller.cancelListening()
            onStepAside()
        }
        controller.onNeedUnlock = {
            controller.cancelListening()
            onStepAside() // move out of the way so the lock screen can be unlocked
        }
    }

    // Each opening starts clean: no leftover conversation from last time.
    LaunchedEffect(openTick) {
        if (openTick == 0) return@LaunchedEffect
        leaving = false
        focusManager.clearFocus()
        keyboard?.hide()
        if (!controller.isThinking) {
            controller.newConversation()
            input = ""
        }
        reveal.snapTo(0f)
        launch { reveal.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
        val cmd = wakeCommand?.trim()
        if (!cmd.isNullOrBlank()) {
            onConsumeWake()
            controller.submit(cmd)
        } else if (voiceTrigger) {
            onConsumeWake()
            delay(180) // let the glow start before the mic opens
            controller.startListening()
        }
    }

    val gateContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(visible) {
        if (visible) {
            FreakyMicGate.hold(gateContext, "overlay")
        } else {
            controller.cancelListening()
            FreakyMicGate.release(gateContext, "overlay", delayMs = 1500L)
        }
    }

    BackHandler {
        when {
            controller.pending != null -> controller.cancelPending()
            else -> close() // also stops listening, like Siri closing on Back
        }
    }

    val level by animateFloatAsState(controller.micLevel, spring(stiffness = Spring.StiffnessLow), label = "lvl")
    val busy = controller.isThinking
    val listening = controller.isListening

    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close() },
        contentAlignment = Alignment.BottomCenter
    ) {
        // Dim the app behind, more strongly near the bottom where the card sits.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = reveal.value }
                .background(Brush.verticalGradient(listOf(Color(0x33000000), Color(0x66000000), Color(0xCC02040C))))
        )

        EdgeGlow(
            reveal = { reveal.value },
            energy = when {
                listening -> 0.65f + level * 0.9f
                busy -> 0.75f
                else -> 0.45f
            },
            fast = busy
        )

        Column(
            Modifier
                .navigationBarsPadding()
                .displayCutoutPadding()
                .keyboardLift()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 22.dp)
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val r = reveal.value
                    alpha = r
                    translationY = (1f - r) * 160f
                    scaleX = 0.94f + 0.06f * r
                    scaleY = 0.94f + 0.06f * r
                }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val lastUser = controller.messages.lastOrNull { it.isUser }
            val lastReply = controller.messages.lastOrNull()?.takeIf { !it.isUser }
            val showCard = lastUser != null || lastReply != null || busy || controller.pending != null ||
                controller.partialTranscript.isNotBlank() || controller.hint.isNotBlank()

            AnimatedVisibility(
                visible = showCard,
                enter = fadeIn(tween(220)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)) { it / 3 },
                exit = fadeOut(tween(150))
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                        .clip(RoundedCornerShape(28.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xF00B1328), Color(0xF5050913))))
                        .border(1.dp, Brush.verticalGradient(listOf(Color(0x40FFFFFF), Color(0x14FFFFFF))), RoundedCornerShape(28.dp))
                        .padding(18.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VoiceOrb(size = 26.dp, energy = if (listening) 0.5f + level else if (busy) 0.6f else 0.2f, spinning = busy || listening)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            when {
                                listening -> "Listening"
                                busy -> "Working"
                                controller.pending != null -> "Your call"
                                else -> "Freaky"
                            },
                            color = FreakyColors.Ice,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.2.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            Modifier.size(32.dp).pressable(onClick = onOpenFullApp).clip(CircleShape).background(FreakyColors.Glass)
                                .semantics { contentDescription = "Open Freaky" },
                            contentAlignment = Alignment.Center
                        ) { FreakyIconView(FreakyIcon.ChevronRight, FreakyColors.TextSecondary, 14.dp, Modifier.graphicsLayer { rotationZ = -90f }) }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier.size(32.dp).pressable { close() }.clip(CircleShape).background(FreakyColors.Glass)
                                .semantics { contentDescription = "Close" },
                            contentAlignment = Alignment.Center
                        ) { FreakyIconView(FreakyIcon.Close, FreakyColors.TextSecondary, 14.dp) }
                    }

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(top = 12.dp)
                    ) {
                        val heard = controller.partialTranscript.ifBlank { lastUser?.text.orEmpty() }
                        if (heard.isNotBlank()) {
                            val shimmer = if (listening) rememberShimmer() else null
                            Text(
                                heard,
                                Modifier.graphicsLayer { alpha = shimmer?.value ?: 1f },
                                color = if (listening) FreakyColors.Ice else FreakyColors.TextSecondary,
                                fontSize = if (listening) 19.sp else 14.sp,
                                lineHeight = if (listening) 25.sp else 19.sp,
                                fontWeight = if (listening) FontWeight.Medium else FontWeight.Normal
                            )
                        }
                        AnimatedContent(
                            targetState = when {
                                busy -> "\u0000busy"
                                lastReply != null && !listening -> lastReply.text
                                else -> ""
                            },
                            transitionSpec = { (fadeIn(tween(260)) + slideInVertically { it / 4 }) togetherWith fadeOut(tween(120)) },
                            label = "reply"
                        ) { state ->
                            when {
                                state == "\u0000busy" -> Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    ThinkingDots()
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        controller.progress.substringAfter(": ", controller.progress),
                                        color = FreakyColors.TextSecondary,
                                        fontSize = 13.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    com.freaky.assistant.ui.FreakyButton("Stop", com.freaky.assistant.ui.FreakyButtonStyle.Danger) { controller.stop("overlay Stop button") }
                                }
                                state.isNotBlank() -> Text(
                                    state,
                                    color = if (lastReply?.isError == true) Color(0xFFFFC2C8) else FreakyColors.TextPrimary,
                                    fontSize = 18.sp,
                                    lineHeight = 25.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(top = 10.dp)
                                )
                                else -> Spacer(Modifier.size(0.dp))
                            }
                        }
                        if (controller.hint.isNotBlank() && !listening && !busy) {
                            Text(controller.hint, color = FreakyColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        }
                    }

                    ChoicePanel(
                        pending = controller.pending,
                        listening = listening,
                        onChoose = { controller.choose(it) },
                        modifier = Modifier.padding(top = 14.dp)
                    )
                }
            }

            // Input capsule
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(30.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xF00E1A33), Color(0xF6060B18))))
                    .border(
                        1.2.dp,
                        Brush.linearGradient(listOf(FreakyColors.Cyan.copy(alpha = 0.7f), FreakyColors.Blue.copy(alpha = 0.6f), FreakyColors.Violet.copy(alpha = 0.7f))),
                        RoundedCornerShape(30.dp)
                    )
                    .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.pressable(onClick = onOpenFullApp)) {
                    VoiceOrb(size = 40.dp, energy = if (listening) 0.5f + level else if (busy) 0.6f else 0.25f, spinning = busy || listening)
                }
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    maxLines = 3,
                    textStyle = TextStyle(color = FreakyColors.TextPrimary, fontSize = 15.sp),
                    cursorBrush = SolidColor(FreakyColors.Ice),
                    // Enter adds a new line; the round button sends.
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (input.isEmpty()) {
                                Text(
                                    if (listening) "Listening…" else "Ask Freaky…",
                                    color = FreakyColors.Ice.copy(alpha = 0.55f),
                                    fontSize = 15.sp
                                )
                            }
                            inner()
                        }
                    }
                )
                Spacer(Modifier.width(6.dp))
                val canSend = input.isNotBlank() && (!busy || controller.pending != null)
                Box(
                    Modifier
                        .size(42.dp)
                        .pressable {
                            if (canSend) {
                                val t = input.trim()
                                input = ""
                                focusManager.clearFocus()
                                controller.submit(t)
                            } else {
                                focusManager.clearFocus()
                                controller.toggleListening()
                            }
                        }
                        .clip(CircleShape)
                        .background(
                            when {
                                canSend -> FreakyColors.AccentBrush
                                listening -> Brush.linearGradient(listOf(Color(0x66FF5A5A), Color(0x44FF5A8A)))
                                else -> Brush.linearGradient(listOf(FreakyColors.GlassStrong, FreakyColors.Glass))
                            }
                        )
                        .semantics { contentDescription = if (canSend) "Send" else if (listening) "Stop listening" else "Speak" },
                    contentAlignment = Alignment.Center
                ) {
                    if (canSend) FreakyIconView(FreakyIcon.Send, Color.White, 19.dp)
                    else FreakyIconView(if (listening) FreakyIcon.Close else FreakyIcon.Mic, Color.White, 18.dp)
                }
            }
        }
    }
}

/**
 * Luminous gradient border around the whole screen. It rises from the bottom edge up the
 * sides as [reveal] goes 0 -> 1, slowly rotates its colours, and swells with [energy].
 *
 * Performance: the sweep shader is built once and only its matrix changes per frame, and
 * the soft halo uses the GPU blur (RenderEffect) instead of a CPU BlurMaskFilter, which
 * made the overlay stutter as it opened.
 */
@Composable
private fun EdgeGlow(reveal: () -> Float, energy: Float, fast: Boolean) {
    val t = rememberInfiniteTransition(label = "edge")
    val spin = t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (fast) 2600 else 7000, easing = LinearEasing)), label = "edgeSpin")
    val breathe = t.animateFloat(
        0.85f, 1.15f,
        infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "edgeBreathe"
    )
    val e = animateFloatAsState(energy, spring(stiffness = Spring.StiffnessLow), label = "edgeEnergy")

    fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEdge(widthPx: Float, alpha: Float, matrix: android.graphics.Matrix, shader: android.graphics.SweepGradient) {
        val r = reveal()
        if (r <= 0f) return
        shader.setLocalMatrix(matrix)
        val strength = (e.value * breathe.value).coerceIn(0.2f, 1.8f)
        val corner = 44.dp.toPx()
        drawRoundRect(
            brush = ShaderBrush(shader),
            topLeft = Offset(widthPx / 2f, widthPx / 2f),
            size = Size(size.width - widthPx, size.height - widthPx),
            cornerRadius = CornerRadius(corner),
            style = Stroke(width = widthPx),
            alpha = (alpha * strength).coerceIn(0f, 1f)
        )
        // Light climbs from the bottom edge to the top as the overlay opens.
        val top = size.height * (1f - r * 1.15f)
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                ((top / size.height).coerceIn(0f, 1f)) to Color.Transparent,
                (((top + size.height * 0.25f) / size.height).coerceIn(0f, 1f)) to Color.Black,
                1f to Color.Black
            ),
            blendMode = BlendMode.DstIn
        )
    }

    val colors = remember {
        listOf(FreakyColors.Cyan, FreakyColors.Blue, FreakyColors.Violet, Color(0xFFFF7AD9), FreakyColors.Ice, FreakyColors.Cyan)
            .map { it.toArgb() }.toIntArray()
    }

    // Soft halo (GPU-blurred layer).
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    renderEffect = androidx.compose.ui.graphics.BlurEffect(20.dp.toPx(), 20.dp.toPx())
                }
            }
            .drawWithCache {
                val shader = android.graphics.SweepGradient(size.width / 2f, size.height / 2f, colors, null)
                val m = android.graphics.Matrix()
                onDrawBehind {
                    m.setRotate(spin.value, size.width / 2f, size.height / 2f)
                    drawEdge(16.dp.toPx(), 0.55f, m, shader)
                }
            }
    ) {}

    // Crisp edge line.
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val shader = android.graphics.SweepGradient(size.width / 2f, size.height / 2f, colors, null)
                val m = android.graphics.Matrix()
                onDrawBehind {
                    m.setRotate(spin.value, size.width / 2f, size.height / 2f)
                    drawEdge(3.dp.toPx(), 0.95f, m, shader)
                }
            }
    ) {}
}

/** A small living orb: a rotating colour gradient that swells with the voice. */
@Composable
fun VoiceOrb(size: androidx.compose.ui.unit.Dp, energy: Float, spinning: Boolean) {
    val t = rememberInfiniteTransition(label = "orb")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (spinning) 1800 else 6000, easing = LinearEasing)), label = "orbSpin")
    val e by animateFloatAsState(energy.coerceIn(0f, 1.6f), spring(stiffness = Spring.StiffnessMediumLow), label = "orbEnergy")
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2f
        val c = center
        drawCircle(
            Brush.radialGradient(listOf(FreakyColors.Cyan.copy(alpha = 0.45f * e.coerceAtMost(1f)), Color.Transparent), c, r * 1.0f),
            radius = r,
            center = c
        )
        rotate(spin, c) {
            drawCircle(
                Brush.sweepGradient(listOf(FreakyColors.Cyan, FreakyColors.Blue, FreakyColors.Violet, Color(0xFFFF7AD9), FreakyColors.Cyan), c),
                radius = r * (0.62f + 0.16f * e.coerceAtMost(1.2f)),
                center = c
            )
        }
        drawCircle(
            Brush.radialGradient(listOf(Color.White.copy(alpha = 0.85f), Color.White.copy(alpha = 0f)), Offset(c.x - r * 0.18f, c.y - r * 0.2f), r * 0.5f),
            radius = r * 0.5f,
            center = Offset(c.x - r * 0.18f, c.y - r * 0.2f)
        )
    }
}

/**
 * Lifts content above the keyboard by exactly the part of the keyboard that covers this window.
 * Some windows (the power-button session) are resized by Android when the keyboard opens and some
 * are not; plain imePadding lifted the resized one twice, to the top of the screen.
 */
@Composable
private fun Modifier.keyboardLift(): Modifier {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val view = androidx.compose.ui.platform.LocalView.current
    val ime = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(density)
    var bottomGap by remember { mutableIntStateOf(0) }
    return this
        .onGloballyPositioned {
            val root = view.rootView
            val loc = IntArray(2)
            root.getLocationOnScreen(loc)
            val wm = view.context.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager
            val screenH = if (android.os.Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.height()
            else view.resources.displayMetrics.heightPixels
            bottomGap = (screenH - (loc[1] + root.height)).coerceAtLeast(0)
        }
        .padding(bottom = with(density) { (ime - bottomGap).coerceAtLeast(0).toDp() })
}
