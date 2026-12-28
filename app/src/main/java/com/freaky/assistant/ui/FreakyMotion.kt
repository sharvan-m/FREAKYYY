package com.freaky.assistant.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Freaky's page motion. A page grows out of the thing that was tapped and shrinks back into it,
 * and the back gesture drags that same animation with the finger, so screens feel like one
 * continuous surface instead of separate sections being swapped.
 */
private const val MOVE_MS = 400
private val MoveEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

@OptIn(ExperimentalSharedTransitionApi::class)
private val LocalMorphScope = compositionLocalOf<SharedTransitionScope?> { null }
private val LocalMorphActive = compositionLocalOf<Set<String>> { emptySet() }
private val LocalMorphVisibility = compositionLocalOf<AnimatedVisibilityScope?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
private val morphBounds = BoundsTransform { _, _ -> tween(MOVE_MS, easing = MoveEasing) }

/** How many page animations are running right now. */
internal val pagesMoving = mutableIntStateOf(0)

/** False while a page is still opening, so what lies below the first screen is built after the motion. */
@Composable
fun rememberPageSettled(): Boolean {
    var settled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!settled) {
            snapshotFlow { pagesMoving.intValue }.first { it == 0 }
            settled = true
        }
    }
    return settled
}

/** Marks the button, row or card that the page with the same [key] opens from. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.morphSource(key: String, shape: Shape = RoundedCornerShape(20.dp)): Modifier {
    val scope = LocalMorphScope.current ?: return this
    val visibility = LocalMorphVisibility.current ?: return this
    return with(scope) {
        this@morphSource.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = visibility,
            enter = fadeIn(tween(180, delayMillis = MOVE_MS - 200)),
            exit = fadeOut(tween(130)),
            boundsTransform = morphBounds,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
            // Only the item being opened or closed floats above the pages.
            renderInOverlayDuringTransition = key in LocalMorphActive.current,
            clipInOverlayDuringTransition = OverlayClip(shape)
        )
    }
}

/**
 * Shows the page for [target]. [backTo] says where Back leads (null = not handled here) and
 * [originKey] names the [morphSource] a page opens from. Pages keep their scroll position while
 * something is open on top of them.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MorphNavHost(
    target: String,
    depth: (String) -> Int,
    backTo: (String) -> String?,
    originKey: (String) -> String?,
    onBack: () -> Unit,
    onSettled: () -> Unit = {},
    content: @Composable (String) -> Unit
) {
    val seek = remember { SeekableTransitionState(target) }
    val transition = rememberTransition(seek, label = "pages")
    val holder = rememberSaveableStateHolder()
    val visited = remember { mutableSetOf<String>() }
    val scope = rememberCoroutineScope()
    val latestTarget by rememberUpdatedState(target)
    val latestOnBack by rememberUpdatedState(onBack)
    val latestSettled by rememberUpdatedState(onSettled)

    // The background holds still while a page moves, which leaves the whole frame to the page.
    val moving = seek.currentState != seek.targetState
    DisposableEffect(moving) {
        if (moving) pagesMoving.intValue++
        onDispose { if (moving) pagesMoving.intValue-- }
    }

    LaunchedEffect(target) {
        visited += target
        if (seek.currentState != target || seek.targetState != target) {
            if (seek.currentState == seek.targetState) {
                // Build the new page before moving, so its first (slow) frame doesn't eat the motion.
                seek.seekTo(0f, target)
                repeat(2) { withFrameNanos { } }
            }
            seek.animateTo(target)
        }
        // A page that was closed starts fresh next time; pages underneath keep their place.
        visited.filter { it != target && depth(it) >= depth(target) }.forEach {
            holder.removeState(it)
            visited -= it
        }
        latestSettled()
    }

    val back = backTo(target)
    PredictiveBackHandler(enabled = back != null) { events ->
        val destination = backTo(latestTarget)
        try {
            events.collect { e -> if (destination != null) seek.seekTo(e.progress * 0.45f, destination) }
            latestOnBack()
        } catch (e: CancellationException) {
            // Finger went back to the edge: let the page settle where it was.
            scope.launch {
                val stay = latestTarget
                if (destination != null && seek.targetState == destination) {
                    animate(seek.fraction, 0f, animationSpec = tween(200)) { v, _ ->
                        scope.launch { if (seek.targetState == destination && latestTarget == stay) seek.seekTo(v, destination) }
                    }
                    if (latestTarget == stay) seek.snapTo(stay)
                }
            }
            throw e
        }
    }

    val active = setOfNotNull(originKey(seek.currentState), originKey(seek.targetState))
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        transition.AnimatedContent(
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val forward = depth(targetState) >= depth(initialState)
                val z = depth(targetState).toFloat()
                if (forward) ContentTransform(
                    fadeIn(tween(260, delayMillis = 40)),
                    fadeOut(tween(240)) + scaleOut(tween(MOVE_MS, easing = MoveEasing), targetScale = 0.94f),
                    z, null
                ) else ContentTransform(
                    fadeIn(tween(260), initialAlpha = 0.45f) + scaleIn(tween(MOVE_MS, easing = MoveEasing), initialScale = 0.94f),
                    fadeOut(tween(260)),
                    z, null
                )
            }
        ) { page ->
            val visibility = this
            val origin = originKey(page)
            // The page carries a solid surface while it travels, dissolving into the aurora on arrival.
            val surface = this.transition.animateFloat(
                transitionSpec = {
                    if (targetState == EnterExitState.Visible) tween(200, delayMillis = MOVE_MS - 200)
                    else tween(24) // solid almost at once, or a slow back swipe shows both pages' text
                },
                label = "surface"
            ) { if (it == EnterExitState.Visible) 0f else 1f }
            CompositionLocalProvider(LocalMorphScope provides this@SharedTransitionLayout, LocalMorphVisibility provides visibility, LocalMorphActive provides active) {
                Box(
                    Modifier
                        .sharedBounds(
                            sharedContentState = rememberSharedContentState(origin ?: "none:$page"),
                            animatedVisibilityScope = visibility,
                            enter = fadeIn(tween(160)),
                            exit = fadeOut(tween(170, delayMillis = MOVE_MS - 190)),
                            boundsTransform = morphBounds,
                            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
                            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(30.dp))
                        )
                        .fillMaxSize()
                        .drawBehind { if (origin != null) drawRect(Color(0xFF0C1328), alpha = surface.value) }
                ) {
                    holder.SaveableStateProvider(page) { content(page) }
                }
            }
        }
    }
}

/** Keeps the last non-null value so content doesn't go blank while it is animating out. */
@Composable
fun <T : Any> rememberLast(value: T?): T? {
    var last by remember { mutableStateOf(value) }
    if (value != null && value != last) last = value
    return value ?: last
}

/** Round selection mark whose tick springs in and out. */
@Composable
fun SelectDot(selected: Boolean) {
    val on by animateFloatAsState(if (selected) 1f else 0f, spring(dampingRatio = 0.65f, stiffness = 500f), label = "selectDot")
    Box(
        Modifier.size(22.dp).border(1.5.dp, FreakyColors.StrokeStrong, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(22.dp)
                .graphicsLayer {
                    alpha = on.coerceIn(0f, 1f)
                    scaleX = 0.4f + 0.6f * on
                    scaleY = 0.4f + 0.6f * on
                }
                .clip(CircleShape)
                .background(FreakyColors.AccentBrush),
            contentAlignment = Alignment.Center
        ) { FreakyIconView(FreakyIcon.Check, Color.White, 12.dp) }
    }
}
