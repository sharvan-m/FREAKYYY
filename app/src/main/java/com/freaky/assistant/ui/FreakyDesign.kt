package com.freaky.assistant.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.freaky.assistant.FreakyChoice
import com.freaky.assistant.FreakyChoiceAction
import com.freaky.assistant.FreakyChoiceStyle
import com.freaky.assistant.FreakyPendingChoice
import kotlinx.coroutines.flow.first
import kotlin.math.cos
import kotlin.math.sin

/** Freaky's visual language: deep night background, frosted glass, an ice-blue to violet accent. */
object FreakyColors {
    val Night = Color(0xFF03050C)
    val NightRaised = Color(0xFF080D1C)
    val Glass = Color(0x14FFFFFF)
    val GlassStrong = Color(0x1FFFFFFF)
    val Stroke = Color(0x1AFFFFFF)
    val StrokeStrong = Color(0x33FFFFFF)
    val TextPrimary = Color(0xFFF4F7FF)
    val TextSecondary = Color(0xFFA4B0CC)
    val TextTertiary = Color(0xFF6B7794)
    val Blue = Color(0xFF3D8BFF)
    val Cyan = Color(0xFF5CE1FF)
    val Violet = Color(0xFF8E7CFF)
    val Ice = Color(0xFFBDEBFF)
    val Success = Color(0xFF4ADE9A)
    val Warning = Color(0xFFFFC266)
    val Danger = Color(0xFFFF6B7A)

    val AccentBrush = Brush.linearGradient(listOf(Cyan, Blue, Violet))
    val UserBubble = Brush.linearGradient(listOf(Color(0xFF2F6FE0), Color(0xFF5B4FE0)))
}

/**
 * Slow, living background: three soft colour blobs drifting over the night colour.
 * Each blob is drawn once into its own layer and only moved with a GPU transform, so the
 * background costs almost nothing per frame (redrawing gradients every frame made typing lag).
 */
@Composable
fun AuroraBackground(
    modifier: Modifier = Modifier,
    intensity: Float = 1f,
    content: @Composable BoxScope.() -> Unit
) {
    // When the app already draws one shared aurora behind every screen, screens draw only content,
    // so a screen transition never paints two animated backgrounds at once.
    if (LocalAuroraShared.current) {
        Box(modifier.fillMaxSize(), content = content)
        return
    }
    SharedAurora(modifier, intensity, content)
}

/** Whether someone is using Freaky right now; idle decoration rests a few seconds after the last touch. */
internal object Awake {
    private const val REST_AFTER_MS = 6_000L
    private var lastTouch = 0L
    val on = androidx.compose.runtime.mutableStateOf(true)

    fun touch() {
        lastTouch = android.os.SystemClock.uptimeMillis()
        if (!on.value) on.value = true
    }

    fun rest() {
        if (on.value && android.os.SystemClock.uptimeMillis() - lastTouch > REST_AFTER_MS) on.value = false
    }
}

/** Set to true by a parent that draws one [SharedAurora] for all screens beneath it. */
val LocalAuroraShared = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
fun SharedAurora(
    modifier: Modifier = Modifier,
    intensity: Float = 1f,
    content: @Composable BoxScope.() -> Unit
) {
    // Moves while Freaky is being used, then eases to a stop: drawing forever on an untouched
    // screen kept the processor busy for nothing. Read only inside graphicsLayer.
    val phase = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        Awake.touch()
        onPauseOrDispose { }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            androidx.compose.runtime.snapshotFlow { Awake.on.value }.first { it }
            // Animations are switched off on this phone: the glow stays still.
            if (kotlin.coroutines.coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
            var last = 0L
            var speed = 0f
            while (Awake.on.value || speed > 0.02f) {
                androidx.compose.runtime.withFrameNanos { now ->
                    val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
                    last = now
                    Awake.rest()
                    speed += ((if (Awake.on.value) 1f else 0f) - speed) * (dt * 1.6f).coerceAtMost(1f)
                    if (pagesMoving.intValue == 0) phase.floatValue += dt * speed * (2 * Math.PI / 26).toFloat()
                }
            }
        }
    }
    Box(
        modifier
            .fillMaxSize()
            .background(FreakyColors.Night)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        Awake.touch()
                    }
                }
            }
    ) {
        AuroraBlob(phase, FreakyColors.Blue, 0.22f * intensity, 0.15f, 0.12f) { p -> Offset(0.10f * cos(p), 0.05f * sin(p)) }
        AuroraBlob(phase, FreakyColors.Violet, 0.16f * intensity, 0.90f, 0.45f) { p -> Offset(0.08f * sin(p * 1.3f), 0.08f * cos(p)) }
        AuroraBlob(phase, FreakyColors.Cyan, 0.12f * intensity, 0.40f, 1.02f) { p -> Offset(0.12f * cos(p * 0.7f), 0.03f * sin(p)) }
        content()
    }
}

/** One cached radial blob centred at ([cx],[cy]) (fractions of the screen), drifting by [drift]. */
@Composable
private fun AuroraBlob(
    phase: androidx.compose.runtime.State<Float>,
    color: Color,
    alpha: Float,
    cx: Float,
    cy: Float,
    drift: (Float) -> Offset
) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val d = drift(phase.value)
                translationX = (cx - 0.5f + d.x) * size.width
                translationY = (cy - 0.5f + d.y) * size.height
            }
            .drawWithCache {
                val r = size.width * 0.85f
                val c = Offset(size.width / 2f, size.height / 2f)
                val brush = Brush.radialGradient(listOf(color.copy(alpha = alpha), Color.Transparent), center = c, radius = r)
                onDrawBehind { drawCircle(brush, radius = r, center = c) }
            }
    )
}

/** Scales a little when pressed - every tappable thing in Freaky uses this for tactile feedback. */
@Composable
fun Modifier.pressable(
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "pressScale"
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick
        )
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 22.dp,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(corner)
    Column(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0x17FFFFFF), Color(0x0AFFFFFF))))
            .border(1.dp, Brush.verticalGradient(listOf(FreakyColors.StrokeStrong, FreakyColors.Stroke)), shape)
            .padding(padding),
        content = content
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier.padding(start = 6.dp, bottom = 8.dp),
        color = FreakyColors.TextTertiary,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.4.sp
    )
}

// ---------------------------------------------------------------------------------------------
// Icons: drawn with Canvas so they stay crisp and match the stroke weight of the rest of the UI.
// ---------------------------------------------------------------------------------------------

enum class FreakyIcon { NewChat, History, Settings, Back, Close, Trash, ChevronRight, Search, Check, Mic, Key, Shield, Apps, Logo, Music, Send, Bell, Phone, Bolt }

@Composable
fun FreakyIconView(icon: FreakyIcon, tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { drawFreakyIcon(icon, tint) }
}

fun DrawScope.drawFreakyIcon(icon: FreakyIcon, tint: Color) {
    val s = size.minDimension
    val sw = s * 0.085f
    val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun p(x: Float, y: Float) = Offset(x * s, y * s)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
        drawLine(tint, p(x1, y1), p(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)

    when (icon) {
        FreakyIcon.NewChat -> {
            val box = Path().apply {
                moveTo(0.52f * s, 0.16f * s); lineTo(0.24f * s, 0.16f * s)
                quadraticTo(0.14f * s, 0.16f * s, 0.14f * s, 0.26f * s)
                lineTo(0.14f * s, 0.76f * s)
                quadraticTo(0.14f * s, 0.86f * s, 0.24f * s, 0.86f * s)
                lineTo(0.74f * s, 0.86f * s)
                quadraticTo(0.84f * s, 0.86f * s, 0.84f * s, 0.76f * s)
                lineTo(0.84f * s, 0.50f * s)
            }
            drawPath(box, tint, style = stroke)
            val pen = Path().apply {
                moveTo(0.76f * s, 0.12f * s); lineTo(0.88f * s, 0.24f * s)
                lineTo(0.52f * s, 0.60f * s); lineTo(0.38f * s, 0.62f * s)
                lineTo(0.40f * s, 0.48f * s); close()
            }
            drawPath(pen, tint, style = stroke)
        }
        FreakyIcon.History -> {
            drawCircle(tint, radius = 0.36f * s, center = p(0.5f, 0.5f), style = stroke)
            line(0.5f, 0.30f, 0.5f, 0.52f)
            line(0.5f, 0.52f, 0.64f, 0.62f)
        }
        FreakyIcon.Settings -> {
            val c = p(0.5f, 0.5f)
            for (i in 0 until 8) {
                rotate(i * 45f, c) {
                    drawRoundRect(
                        tint,
                        topLeft = Offset(c.x - 0.065f * s, c.y - 0.44f * s),
                        size = Size(0.13f * s, 0.16f * s),
                        cornerRadius = CornerRadius(0.03f * s)
                    )
                }
            }
            drawCircle(tint, radius = 0.29f * s, center = c, style = stroke)
            drawCircle(tint, radius = 0.11f * s, center = c, style = stroke)
        }
        FreakyIcon.Back -> { line(0.62f, 0.2f, 0.32f, 0.5f); line(0.32f, 0.5f, 0.62f, 0.8f) }
        FreakyIcon.ChevronRight -> { line(0.40f, 0.22f, 0.66f, 0.5f); line(0.66f, 0.5f, 0.40f, 0.78f) }
        FreakyIcon.Close -> { line(0.26f, 0.26f, 0.74f, 0.74f); line(0.74f, 0.26f, 0.26f, 0.74f) }
        FreakyIcon.Check -> { line(0.22f, 0.52f, 0.42f, 0.72f); line(0.42f, 0.72f, 0.80f, 0.30f) }
        FreakyIcon.Trash -> {
            line(0.18f, 0.26f, 0.82f, 0.26f)
            line(0.40f, 0.26f, 0.42f, 0.14f); line(0.42f, 0.14f, 0.58f, 0.14f); line(0.58f, 0.14f, 0.60f, 0.26f)
            val bin = Path().apply {
                moveTo(0.26f * s, 0.30f * s); lineTo(0.31f * s, 0.84f * s)
                lineTo(0.69f * s, 0.84f * s); lineTo(0.74f * s, 0.30f * s)
            }
            drawPath(bin, tint, style = stroke)
            line(0.44f, 0.42f, 0.45f, 0.72f); line(0.56f, 0.42f, 0.55f, 0.72f)
        }
        FreakyIcon.Search -> {
            drawCircle(tint, radius = 0.25f * s, center = p(0.44f, 0.44f), style = stroke)
            line(0.62f, 0.62f, 0.82f, 0.82f)
        }
        FreakyIcon.Mic -> {
            drawRoundRect(
                tint, topLeft = p(0.37f, 0.12f), size = Size(0.26f * s, 0.46f * s),
                cornerRadius = CornerRadius(0.13f * s), style = stroke
            )
            drawArc(tint, 0f, 180f, false, topLeft = p(0.24f, 0.30f), size = Size(0.52f * s, 0.42f * s), style = stroke)
            line(0.5f, 0.72f, 0.5f, 0.88f)
        }
        FreakyIcon.Key -> {
            drawCircle(tint, radius = 0.16f * s, center = p(0.32f, 0.5f), style = stroke)
            line(0.48f, 0.5f, 0.86f, 0.5f); line(0.74f, 0.5f, 0.74f, 0.64f); line(0.84f, 0.5f, 0.84f, 0.60f)
        }
        FreakyIcon.Shield -> {
            val sh = Path().apply {
                moveTo(0.5f * s, 0.12f * s); lineTo(0.80f * s, 0.24f * s)
                lineTo(0.78f * s, 0.52f * s)
                quadraticTo(0.72f * s, 0.78f * s, 0.5f * s, 0.88f * s)
                quadraticTo(0.28f * s, 0.78f * s, 0.22f * s, 0.52f * s)
                lineTo(0.20f * s, 0.24f * s); close()
            }
            drawPath(sh, tint, style = stroke)
            line(0.38f, 0.50f, 0.47f, 0.60f); line(0.47f, 0.60f, 0.64f, 0.40f)
        }
        FreakyIcon.Apps -> {
            listOf(0.18f to 0.18f, 0.56f to 0.18f, 0.18f to 0.56f, 0.56f to 0.56f).forEach { (x, y) ->
                drawRoundRect(tint, topLeft = p(x, y), size = Size(0.26f * s, 0.26f * s), cornerRadius = CornerRadius(0.07f * s), style = stroke)
            }
        }
        FreakyIcon.Logo -> {
            // Freaky's mark: a geometric F whose middle arm is a voice waveform.
            fun x(v: Float) = (v - 30f) / 48f * s
            val f = Path().apply {
                moveTo(x(42f), x(34f)); lineTo(x(68f), x(34f))
                quadraticTo(x(72f), x(34f), x(72f), x(38f)); quadraticTo(x(72f), x(42f), x(68f), x(42f))
                lineTo(x(46f), x(42f)); lineTo(x(46f), x(70f))
                quadraticTo(x(46f), x(74f), x(42f), x(74f)); quadraticTo(x(38f), x(74f), x(38f), x(70f))
                lineTo(x(38f), x(38f)); quadraticTo(x(38f), x(34f), x(42f), x(34f)); close()
            }
            drawPath(f, tint)
            listOf(Triple(53f, 46f, 62f), Triple(59f, 43f, 65f), Triple(65f, 47f, 61f), Triple(71f, 49f, 59f)).forEach { (cx, top, bottom) ->
                drawRoundRect(
                    tint,
                    topLeft = Offset(x(cx - 2f), x(top)),
                    size = Size(4f / 48f * s, (bottom - top) / 48f * s),
                    cornerRadius = CornerRadius(2f / 48f * s)
                )
            }
        }
        FreakyIcon.Music -> {
            line(0.40f, 0.70f, 0.40f, 0.20f); line(0.40f, 0.20f, 0.78f, 0.14f); line(0.78f, 0.14f, 0.78f, 0.62f)
            drawCircle(tint, radius = 0.11f * s, center = p(0.30f, 0.72f))
            drawCircle(tint, radius = 0.11f * s, center = p(0.68f, 0.64f))
        }
        FreakyIcon.Send -> {
            line(0.5f, 0.80f, 0.5f, 0.22f)
            line(0.26f, 0.44f, 0.5f, 0.20f); line(0.5f, 0.20f, 0.74f, 0.44f)
        }
        FreakyIcon.Bell -> {
            val bell = Path().apply {
                moveTo(0.22f * s, 0.72f * s); lineTo(0.78f * s, 0.72f * s)
                lineTo(0.70f * s, 0.60f * s); lineTo(0.70f * s, 0.42f * s)
                quadraticTo(0.70f * s, 0.20f * s, 0.5f * s, 0.20f * s)
                quadraticTo(0.30f * s, 0.20f * s, 0.30f * s, 0.42f * s)
                lineTo(0.30f * s, 0.60f * s); close()
            }
            drawPath(bell, tint, style = stroke)
            line(0.44f, 0.84f, 0.56f, 0.84f)
        }
        FreakyIcon.Phone -> {
            val ph = Path().apply {
                moveTo(0.28f * s, 0.14f * s); lineTo(0.40f * s, 0.30f * s); lineTo(0.33f * s, 0.42f * s)
                quadraticTo(0.42f * s, 0.60f * s, 0.58f * s, 0.67f * s)
                lineTo(0.70f * s, 0.60f * s); lineTo(0.86f * s, 0.72f * s); lineTo(0.78f * s, 0.86f * s)
                quadraticTo(0.30f * s, 0.80f * s, 0.14f * s, 0.24f * s); close()
            }
            drawPath(ph, tint, style = stroke)
        }
        FreakyIcon.Bolt -> {
            val b = Path().apply {
                moveTo(0.56f * s, 0.10f * s); lineTo(0.24f * s, 0.56f * s); lineTo(0.48f * s, 0.56f * s)
                lineTo(0.42f * s, 0.90f * s); lineTo(0.76f * s, 0.42f * s); lineTo(0.52f * s, 0.42f * s); close()
            }
            drawPath(b, tint, style = stroke)
        }
    }
}

/** Round frosted icon button used in headers. */
@Composable
fun GlassIconButton(
    icon: FreakyIcon,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    tint: Color = FreakyColors.TextPrimary,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier
            .size(size)
            .pressable(onClick = onClick)
            .clip(CircleShape)
            .background(if (highlighted) FreakyColors.Blue.copy(alpha = 0.28f) else FreakyColors.Glass)
            .border(1.dp, if (highlighted) FreakyColors.Blue.copy(alpha = 0.6f) else FreakyColors.Stroke, CircleShape)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        FreakyIconView(icon, tint, size = size * 0.46f)
    }
}

/** Three dots that breathe while Freaky thinks. */
@Composable
fun ThinkingDots(color: Color = FreakyColors.Ice, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "dots")
    val phase = t.animateFloat(
        0f, 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "dotsPhase"
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            Box(
                Modifier
                    .size(7.dp)
                    .graphicsLayer { // read here, so only the dots move and nothing is rebuilt
                        val local = ((phase.value - i * 0.18f) % 1f + 1f) % 1f
                        val lift = sin(local * Math.PI).toFloat().coerceAtLeast(0f)
                        translationY = -lift * 6f
                        alpha = 0.35f + 0.65f * lift
                    }
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

/** Subtle shimmering line used for "working..." progress text. */
@Composable
fun rememberShimmer(): androidx.compose.runtime.State<Float> {
    val t = rememberInfiniteTransition(label = "shimmer")
    return t.animateFloat(
        0.55f, 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "shimmerAlpha"
    )
}

/**
 * The answer panel for a question Freaky asked: Yes/No buttons for confirmations, a tappable
 * list for "which one?". The same question can be answered by voice at the same time.
 */
@Composable
fun ChoicePanel(
    pending: FreakyPendingChoice?,
    listening: Boolean,
    onChoose: (FreakyChoice) -> Unit,
    modifier: Modifier = Modifier
) {
    // The last question stays drawn while the panel closes, instead of blinking away.
    val shown = rememberLast(pending)
    AnimatedVisibility(
        visible = pending != null,
        modifier = modifier,
        enter = fadeIn(tween(220)) + expandVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)),
        exit = fadeOut(tween(150)) + shrinkVertically(tween(200))
    ) {
        val p = shown ?: return@AnimatedVisibility
        Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)) {
                FreakyIconView(if (listening) FreakyIcon.Mic else FreakyIcon.Logo, FreakyColors.Cyan, 14.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (listening) "Listening for your answer…" else if (p.isConfirmation) "Say yes or no, or tap" else "Say a name or number, or tap",
                    color = FreakyColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
            if (p.isConfirmation) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    p.choices.forEach { choice ->
                        ChoiceButton(choice, Modifier.weight(1f)) { if (pending != null) onChoose(choice) }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    p.choices.forEachIndexed { index, choice ->
                        if (choice.action is FreakyChoiceAction.Cancel) {
                            ChoiceButton(choice, Modifier.fillMaxWidth()) { if (pending != null) onChoose(choice) }
                        } else {
                            OptionRow(index + 1, choice) { if (pending != null) onChoose(choice) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceButton(choice: FreakyChoice, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val (bg, border, fg) = when (choice.style) {
        FreakyChoiceStyle.PRIMARY -> Triple(FreakyColors.AccentBrush, FreakyColors.Ice.copy(alpha = 0.5f), Color.White)
        FreakyChoiceStyle.DANGER -> Triple(
            Brush.linearGradient(listOf(Color(0xFFE5485D), Color(0xFFB8325F))),
            FreakyColors.Danger.copy(alpha = 0.6f),
            Color.White
        )
        FreakyChoiceStyle.NEUTRAL -> Triple(
            Brush.linearGradient(listOf(FreakyColors.GlassStrong, FreakyColors.Glass)),
            FreakyColors.StrokeStrong,
            FreakyColors.TextPrimary
        )
    }
    Box(
        modifier
            .height(50.dp)
            .pressable(onClick = onClick)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape),
        contentAlignment = Alignment.Center
    ) {
        Text(choice.label, color = fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun OptionRow(number: Int, choice: FreakyChoice, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .clip(shape)
            .background(FreakyColors.Glass)
            .border(1.dp, FreakyColors.Stroke, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(FreakyColors.AccentBrush),
            contentAlignment = Alignment.Center
        ) {
            Text("$number", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(choice.label, color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (choice.detail.isNotBlank()) {
                Text(choice.detail, color = FreakyColors.TextSecondary, fontSize = 12.sp, maxLines = 1)
            }
        }
        FreakyIconView(FreakyIcon.ChevronRight, FreakyColors.TextTertiary, 16.dp)
    }
}

enum class FreakyButtonStyle { Primary, Secondary, Danger }

/**
 * Freaky's one button. Solid fills, no outlines: white for the main action, dark grey for
 * secondary, red with white text for Stop / Delete / Remove.
 */
@Composable
fun FreakyButton(
    label: String,
    style: FreakyButtonStyle = FreakyButtonStyle.Secondary,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val (bg, fg) = when (style) {
        FreakyButtonStyle.Primary -> Color.White to Color(0xFF0A0D16)
        FreakyButtonStyle.Secondary -> Color(0xFF262A35) to FreakyColors.TextPrimary
        FreakyButtonStyle.Danger -> Color(0xFFE5484D) to Color.White
    }
    Box(
        modifier
            .height(36.dp)
            .pressable(enabled = enabled, onClick = onClick)
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
    }
}
