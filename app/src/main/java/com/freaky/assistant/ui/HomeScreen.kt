package com.freaky.assistant.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.withLink
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.freaky.assistant.FreakyAssistantController
import com.freaky.assistant.FreakyChatMessage

private val suggestions = listOf(
    "Read my new messages",
    "Which Wi-Fi am I on?",
    "Open my WhatsApp chat",
    "Set an alarm for 6 am"
)

@Composable
fun FreakyHomeScreen(
    controller: FreakyAssistantController,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var inputFocused by remember { mutableStateOf(false) }
    var inputText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val messages = controller.messages
    var scrolledFor by rememberSaveable { mutableStateOf("") }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.onMicPermissionResult(granted)
    }
    LaunchedEffect(controller.needsMicPermission) {
        if (controller.needsMicPermission) micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    BackHandler(enabled = controller.isThinking || controller.pending != null || controller.isListening) {
        when {
            controller.pending != null -> controller.cancelPending()
            else -> controller.stop("back key")
        }
    }

    val extraItems = (if (controller.isThinking) 1 else 0) + (if (controller.isListening && controller.partialTranscript.isNotBlank()) 1 else 0)
    LaunchedEffect(messages.size, controller.isThinking, controller.partialTranscript.isNotBlank()) {
        val count = messages.size + extraItems
        val now = "${controller.conversationId}:$count"
        val before = scrolledFor
        scrolledFor = now
        when {
            count == 0 || before == now -> Unit // came back from another page: stay where the user was
            before.substringBefore(':') != "${controller.conversationId}" -> listState.scrollToItem(count - 1)
            else -> listState.animateScrollToItem(count - 1)
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingImage by remember { mutableStateOf<android.net.Uri?>(null) }
    val openControl = rememberControlOpener()
    var gallery by remember { mutableStateOf(false) }
    // Sideways or in split screen there is no room for it under the message box.
    val galleryFits = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp >= 600
    LaunchedEffect(galleryFits) { if (!galleryFits) gallery = false }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { gallery = false }
    LaunchedEffect(controller.isThinking, controller.isListening) { if (controller.isThinking || controller.isListening) gallery = false }
    BackHandler(enabled = gallery) { gallery = false }
    LaunchedEffect(inputFocused) { if (inputFocused) gallery = false } // the keyboard takes its place
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(1400); toast = null } }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            // Keep access after restarts where the picker allows it, so the thumbnail stays in history.
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            pendingImage = uri
        }
    }

    fun pickOutside() = picker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))

    fun send() {
        val text = inputText.trim()
        val image = pendingImage
        if (text.isBlank() && image == null) return
        if (controller.isThinking && controller.pending == null) {
            // Keeps what was typed; "stop" still works, and anything else gets a hint.
            if (image == null) { controller.submit(text); if (!controller.isThinking) inputText = "" } else controller.submitImage(text, image)
            return
        }
        gallery = false
        inputText = ""
        pendingImage = null
        focusManager.clearFocus()
        if (image != null) controller.submitImage(text, image) else controller.submit(text)
    }

    fun onMessageAction(msg: FreakyChatMessage, action: MessageAction) {
        when (action) {
            MessageAction.Copy -> {
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Freaky", msg.text))
                toast = "Copied"
            }
            MessageAction.Share -> runCatching {
                context.startActivity(
                    android.content.Intent.createChooser(
                        android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, msg.text),
                        null
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            MessageAction.ReadAloud -> controller.speakText(msg.text)
            MessageAction.Retry -> controller.retry(msg)
            MessageAction.Edit -> inputText = msg.text
        }
    }

    AuroraBackground(intensity = if (controller.isListening) 1.4f else 1f) {
        // Small "Copied" confirmation that drops in under the header and fades away.
        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(tween(160)) + androidx.compose.animation.slideInVertically(tween(220)) { -it },
            exit = fadeOut(tween(220)),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 70.dp).zIndex(10f)
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFF1B2338)).border(1.dp, FreakyColors.Stroke, RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FreakyIconView(FreakyIcon.Check, FreakyColors.Success, 14.dp)
                Spacer(Modifier.width(8.dp))
                Text(rememberLast(toast).orEmpty(), color = FreakyColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .imePadding()
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            HomeHeader(
                title = controller.conversationTitle,
                hasChat = messages.isNotEmpty(),
                onNew = {
                    inputText = ""
                    controller.newConversation()
                },
                onHistory = { gallery = false; onOpenHistory() },
                onSettings = { gallery = false; onOpenSettings() }
            )

            AnimatedVisibility(
                visible = controller.networkSlow,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                // A quiet status chip, not a banner.
                Row(
                    Modifier
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x14FFFFFF))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(FreakyColors.Warning))
                    Spacer(Modifier.width(8.dp))
                    Text("Slow connection", color = FreakyColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            Box(Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth()) {
                AnimatedContent(
                    targetState = messages.isEmpty() && !controller.isThinking,
                    transitionSpec = { fadeIn(tween(320)) togetherWith fadeOut(tween(180)) },
                    label = "homeContent"
                ) { empty ->
                    if (empty) {
                        EmptyState(
                            typing = inputFocused || inputText.isNotEmpty(),
                            onSuggestion = { controller.submit(it) }
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .fadingEdges(),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 14.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(messages, key = { it.id }) { msg ->
                                AppearAnimated(Modifier.animateItem()) { MessageBubble(msg) { a -> onMessageAction(msg, a) } }
                            }
                            if (controller.isListening && controller.partialTranscript.isNotBlank()) {
                                item(key = "live") {
                                    LiveTranscriptBubble(controller.partialTranscript)
                                }
                            }
                            if (controller.isThinking) {
                                item(key = "thinking") {
                                    AppearAnimated {
                                        ThinkingCard(
                                            progress = controller.progress,
                                            steps = controller.stepTrace.toList(),
                                            onStop = { controller.stop("home Stop button") }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Column(Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
                ChoicePanel(
                    pending = controller.pending,
                    listening = controller.isListening,
                    onChoose = { controller.choose(it) }
                )
                AnimatedVisibility(visible = controller.hint.isNotBlank() && !controller.isListening) {
                    Text(
                        rememberLast(controller.hint.ifBlank { null }).orEmpty(),
                        color = FreakyColors.TextSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    )
                }
                // Android switches Device control off after some updates; say so instead of failing quietly.
                var deviceControlOn by remember { mutableStateOf(true) }
                val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
                androidx.compose.runtime.DisposableEffect(owner) {
                    val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                        if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                            deviceControlOn = com.freaky.assistant.FreakySystemActions.isAccessibilityEnabled(context)
                        }
                    }
                    owner.lifecycle.addObserver(obs)
                    onDispose { owner.lifecycle.removeObserver(obs) }
                }
                AnimatedVisibility(visible = !deviceControlOn && !com.freaky.assistant.FreakyPayments.isOffByUser(context) && com.freaky.assistant.FreakyPreferenceManager(context).isOnboarded()) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(18.dp))
                            .background(FreakyColors.Warning.copy(alpha = 0.10f))
                            .border(1.dp, FreakyColors.Warning.copy(alpha = 0.30f), RoundedCornerShape(18.dp))
                            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            com.freaky.assistant.FreakyPayments.offFor(context)?.let { "Device control is off because you used $it." } ?: "Device control is off, so I can't tap in apps.", color = FreakyColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        FreakyButton("Turn on", FreakyButtonStyle.Primary, onClick = openControl)
                    }
                }
                val updater = com.freaky.assistant.FreakyUpdater
                val newer = updater.update
                AnimatedVisibility(visible = newer != null && !controller.isThinking) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(18.dp)).background(FreakyColors.Glass)
                            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val working = updater.phase == com.freaky.assistant.FreakyUpdater.Phase.Downloading || updater.phase == com.freaky.assistant.FreakyUpdater.Phase.Installing
                        Column(Modifier.weight(1f)) {
                            Text("New update available", color = FreakyColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(
                                when (updater.phase) {
                                    com.freaky.assistant.FreakyUpdater.Phase.Downloading -> "Downloading ${updater.percent}%"
                                    com.freaky.assistant.FreakyUpdater.Phase.Installing -> "Installing. Freaky will close for a moment."
                                    com.freaky.assistant.FreakyUpdater.Phase.Failed -> "That didn't finish. Try again."
                                    else -> "Freaky ${rememberLast(newer)?.name.orEmpty()}"
                                },
                                color = FreakyColors.TextSecondary, fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        FreakyButton("Update", FreakyButtonStyle.Primary, enabled = !working) { updater.updateNow(context) }
                    }
                }
                AnimatedVisibility(visible = pendingImage != null) {
                    val thumb = rememberThumbnail(rememberLast(pendingImage)?.toString().orEmpty(), 240)
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(18.dp)).background(FreakyColors.Glass).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (thumb != null) androidx.compose.foundation.Image(
                            thumb, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                        Text("Picture attached. Ask about it, or just send.", color = FreakyColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        GlassIconButton(FreakyIcon.Close, "Remove picture", size = 32.dp, tint = FreakyColors.TextSecondary) { pendingImage = null }
                    }
                }
                FreakyInputBar(
                    hasAttachment = pendingImage != null,
                    onAttach = {
                        if (gallery) gallery = false
                        else if (galleryFits && hasBuiltInGallery()) { focusManager.clearFocus(); gallery = true }
                        else pickOutside()
                    },
                    text = inputText,
                    onTextChange = { inputText = it },
                    isThinking = controller.isThinking,
                    isListening = controller.isListening,
                    micLevel = controller.micLevel,
                    onSend = ::send,
                    onFocusChange = { inputFocused = it },
                    onMic = {
                        focusManager.clearFocus()
                        controller.toggleListening()
                    }
                )
                Spacer(Modifier.height(12.dp))
                // The pictures are drawn by Android on a surface of their own, which can't fade or shrink.
                // So the room opens first and then the pictures appear; on closing they leave first.
                val room by androidx.compose.animation.core.animateDpAsState(if (gallery) GALLERY_HEIGHT + 12.dp else 0.dp, androidx.compose.animation.core.tween(240), label = "gallery")
                Box(Modifier.fillMaxWidth().height(room)) {
                    if (gallery && room >= GALLERY_HEIGHT && android.os.Build.VERSION.SDK_INT >= 34 && hasBuiltInGallery()) {
                        GalleryPanel(
                            onPicked = { pendingImage = it; gallery = false },
                            onFailed = { if (gallery) { gallery = false; pickOutside() } },
                            onClose = { gallery = false }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHeader(
    title: String,
    hasChat: Boolean,
    onNew: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit
) {
    Row(
        Modifier
            .widthIn(max = 760.dp)
            .fillMaxWidth()
            .padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "Freaky",
                style = TextStyle(
                    brush = Brush.linearGradient(listOf(FreakyColors.TextPrimary, FreakyColors.Ice, FreakyColors.Violet)),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp
                )
            )
            AnimatedContent(
                targetState = if (hasChat) title else "",
                transitionSpec = { (fadeIn(tween(260)) + slideInVertically { it / 2 }) togetherWith fadeOut(tween(160)) },
                label = "headerTitle"
            ) { t ->
                Text(
                    t.ifBlank { if (hasChat) "New chat" else "Your Android assistant" },
                    color = FreakyColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(
                visible = hasChat,
                enter = fadeIn() + scaleIn(spring(dampingRatio = 0.6f)),
                exit = fadeOut() + scaleOut()
            ) {
                GlassIconButton(FreakyIcon.NewChat, "New chat", onClick = onNew)
            }
            GlassIconButton(FreakyIcon.History, "Chat history", Modifier.morphSource("page:history", CircleShape), onClick = onHistory)
            GlassIconButton(FreakyIcon.Settings, "Settings", Modifier.morphSource("page:settings", CircleShape), onClick = onSettings)
        }
    }
}

@Composable
private fun EmptyState(typing: Boolean, onSuggestion: (String) -> Unit) {
    // No layout or text-size changes here while the keyboard animates: the suggestions only
    // fade (a draw-phase alpha), so typing never re-lays out the screen and nothing stutters.
    // Plays once; coming back from Chats or Settings shows it already in place.
    var entered by rememberSaveable { mutableStateOf(false) }
    val firstShow = remember { !entered }
    LaunchedEffect(Unit) { entered = true }
    val appear = remember { MutableTransitionState(!firstShow).apply { targetState = true } }
    val chipsAlpha by androidx.compose.animation.core.animateFloatAsState(
        if (typing) 0f else 1f, tween(if (typing) 90 else 220), label = "chipsAlpha"
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedVisibility(
            visibleState = appear,
            enter = fadeIn(tween(450)) + slideInVertically(tween(550, easing = FastOutSlowInEasing)) { it / 3 }
        ) {
            Text(
                "How can I help\nyou today?",
                style = TextStyle(
                    brush = Brush.linearGradient(listOf(FreakyColors.TextPrimary, FreakyColors.Ice)),
                    fontSize = 32.sp,
                    lineHeight = 40.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-1).sp,
                    textAlign = TextAlign.Center
                )
            )
        }
        Column(
            Modifier
                .padding(top = 26.dp)
                .graphicsLayer { alpha = chipsAlpha },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            suggestions.chunked(2).forEachIndexed { row, pair ->
                // With large text the second one moves to its own line instead of being squeezed.
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(bottom = 10.dp)
                ) {
                    pair.forEachIndexed { col, s ->
                        val chipState = remember { MutableTransitionState(!firstShow).apply { targetState = true } }
                        AnimatedVisibility(
                            visibleState = chipState,
                            enter = fadeIn(tween(320, delayMillis = 250 + (row * 2 + col) * 60)) +
                                slideInVertically(tween(420, delayMillis = 250 + (row * 2 + col) * 60)) { it }
                        ) {
                            Box(
                                Modifier
                                    .pressable(enabled = !typing) { onSuggestion(s) }
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(FreakyColors.Glass)
                                    .border(1.dp, FreakyColors.Stroke, RoundedCornerShape(16.dp))
                                    .padding(horizontal = 14.dp, vertical = 11.dp)
                            ) {
                                Text(s, color = FreakyColors.TextSecondary, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Fades and lifts content in the first time it is shown. */
@Composable
fun AppearAnimated(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var shown by rememberSaveable { mutableStateOf(false) }
    val state = remember { MutableTransitionState(shown).apply { targetState = true } }
    LaunchedEffect(Unit) { shown = true }
    AnimatedVisibility(
        visibleState = state,
        modifier = modifier,
        enter = fadeIn(tween(260)) + slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it / 4 }
    ) { content() }
}

enum class MessageAction { Copy, Share, ReadAloud, Retry, Edit }

/** URLs and phone numbers in [text] become tappable links. */
private fun linkify(text: String, linkColor: Color): androidx.compose.ui.text.AnnotatedString {
    val pattern = Regex("""(https?://[^\s]+|www\.[^\s]+|\+?\d[\d -]{7,}\d)""")
    val style = androidx.compose.ui.text.TextLinkStyles(
        androidx.compose.ui.text.SpanStyle(color = linkColor, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
    )
    return androidx.compose.ui.text.buildAnnotatedString {
        var last = 0
        pattern.findAll(text).forEach { m ->
            append(text.substring(last, m.range.first))
            val raw = m.value.trimEnd('.', ',', ')')
            val url = when {
                raw.startsWith("http") -> raw
                raw.startsWith("www.") -> "https://$raw"
                else -> "tel:" + raw.filter { it.isDigit() || it == '+' }
            }
            withLink(androidx.compose.ui.text.LinkAnnotation.Url(url, style)) { append(raw) }
            append(m.value.substring(raw.length))
            last = m.range.last + 1
        }
        append(text.substring(last))
    }
}

/** A downscaled picture from a content:// address, decoded off the main thread. */
@Composable
fun rememberThumbnail(uri: String, maxPx: Int = 720): androidx.compose.ui.graphics.ImageBitmap? {
    val context = androidx.compose.ui.platform.LocalContext.current
    val state = androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, uri) {
        value = if (uri.isBlank()) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val u = android.net.Uri.parse(uri)
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(u)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
                context.contentResolver.openInputStream(u)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                }?.asImageBitmap()
            } catch (_: Exception) { null }
        }
    }
    return state.value
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(message: FreakyChatMessage, onAction: ((MessageAction) -> Unit)? = null) {
    var menu by remember { mutableStateOf(false) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val longPress = if (onAction == null) Modifier else Modifier.combinedClickable(
        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
        indication = null,
        onClick = {},
        onLongClick = {
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            menu = true
        }
    )
    val actions = if (message.isUser) listOf(MessageAction.Copy to "Copy", MessageAction.Share to "Share", MessageAction.Edit to "Edit and resend")
    else listOf(MessageAction.Copy to "Copy", MessageAction.Share to "Share", MessageAction.ReadAloud to "Read aloud", MessageAction.Retry to "Retry")
    val menuView: @Composable () -> Unit = {
        androidx.compose.material3.DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            shape = RoundedCornerShape(18.dp),
            containerColor = Color(0xFF151B2C),
            border = androidx.compose.foundation.BorderStroke(1.dp, FreakyColors.Stroke)
        ) {
            actions.forEach { (action, label) ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(label, color = FreakyColors.TextPrimary, fontSize = 14.sp) },
                    onClick = { menu = false; onAction?.invoke(action) }
                )
            }
        }
    }
    if (message.isUser) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(horizontalAlignment = Alignment.End) {
                val thumb = rememberThumbnail(message.imageUri)
                if (thumb != null) {
                    androidx.compose.foundation.Image(
                        thumb, contentDescription = "Attached picture",
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.padding(bottom = 6.dp).size(width = 200.dp, height = 150.dp).clip(RoundedCornerShape(18.dp)).then(longPress)
                    )
                }
                if (message.text.isNotBlank()) Box {
                    Box(
                        Modifier
                            .widthIn(max = 300.dp)
                            .clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                            .then(longPress)
                            .background(FreakyColors.UserBubble)
                            .padding(horizontal = 16.dp, vertical = 11.dp)
                    ) {
                        Text(linkify(message.text, Color(0xFFDDF3FF)), color = Color.White, fontSize = 15.sp, lineHeight = 21.sp)
                    }
                    menuView()
                }
            }
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            AssistantMark(Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f, fill = false)) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp, 22.dp, 22.dp, 22.dp))
                        .then(longPress)
                        .background(if (message.isError) FreakyColors.Danger.copy(alpha = 0.10f) else FreakyColors.Glass)
                        .border(
                            1.dp,
                            if (message.isError) FreakyColors.Danger.copy(alpha = 0.35f) else FreakyColors.Stroke,
                            RoundedCornerShape(6.dp, 22.dp, 22.dp, 22.dp)
                        )
                        .padding(horizontal = 15.dp, vertical = 11.dp)
                ) {
                    Text(
                        linkify(message.text, FreakyColors.Cyan),
                        color = if (message.isError) Color(0xFFFFC2C8) else FreakyColors.TextPrimary,
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    )
                }
                menuView()
            }
        }
    }
}

@Composable
fun AssistantMark(modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 28.dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.sweepGradient(listOf(FreakyColors.Cyan, FreakyColors.Blue, FreakyColors.Violet, FreakyColors.Cyan))),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(size - 4.dp).clip(CircleShape).background(FreakyColors.NightRaised), contentAlignment = Alignment.Center) {
            FreakyIconView(FreakyIcon.Logo, FreakyColors.Ice, size * 0.62f)
        }
    }
}

@Composable
private fun LiveTranscriptBubble(text: String) {
    val shimmer = rememberShimmer()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Box(
            Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                .border(1.dp, FreakyColors.Blue.copy(alpha = 0.5f), RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                .background(FreakyColors.Blue.copy(alpha = 0.12f))
                .padding(horizontal = 16.dp, vertical = 11.dp)
        ) {
            Text(text, Modifier.graphicsLayer { alpha = shimmer.value }, color = FreakyColors.Ice, fontSize = 15.sp, lineHeight = 21.sp)
        }
    }
}

@Composable
private fun ThinkingCard(progress: String, steps: List<String>, onStop: () -> Unit) {
    val shimmer = rememberShimmer()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        AssistantMark(Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(10.dp))
        Column(
            Modifier
                .weight(1f)
                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                .clip(RoundedCornerShape(6.dp, 22.dp, 22.dp, 22.dp))
                .background(FreakyColors.Glass)
                .border(1.dp, FreakyColors.Stroke, RoundedCornerShape(6.dp, 22.dp, 22.dp, 22.dp))
                .padding(horizontal = 15.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ThinkingDots()
                Spacer(Modifier.width(12.dp))
                Text(
                    progress.substringAfter(": ", progress),
                    color = FreakyColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).graphicsLayer { alpha = shimmer.value }
                )
                Spacer(Modifier.width(8.dp))
                FreakyButton("Stop", FreakyButtonStyle.Danger, onClick = onStop)
            }
            if (steps.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                steps.takeLast(5).forEachIndexed { i, step ->
                    val last = i == steps.takeLast(5).lastIndex
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (last) FreakyColors.Cyan else FreakyColors.TextTertiary)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            step.substringAfter(": ", step),
                            color = if (last) FreakyColors.TextPrimary else FreakyColors.TextTertiary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * The bottom input capsule. Its look is unchanged from before (the user likes it); only the
 * mic now reacts to the real voice level.
 */
@Composable
fun FreakyInputBar(
    text: String,
    onTextChange: (String) -> Unit,
    isThinking: Boolean,
    isListening: Boolean,
    micLevel: Float,
    onSend: () -> Unit,
    onMic: () -> Unit,
    onFocusChange: (Boolean) -> Unit = {},
    onAttach: (() -> Unit)? = null,
    hasAttachment: Boolean = false
) {
    val ice = FreakyColors.Ice
    val blue = Color(0xFF238CFF)

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp, max = 166.dp)
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .clip(RoundedCornerShape(30.dp))
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.09f), Color(0xFF278BFF).copy(alpha = 0.19f), Color.White.copy(alpha = 0.07f))
                )
            )
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.42f), blue.copy(alpha = 0.35f), ice.copy(alpha = 0.15f))),
                RoundedCornerShape(30.dp)
            )
            .padding(start = if (onAttach != null) 8.dp else 20.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        if (onAttach != null) {
            Box(
                Modifier.size(46.dp).clip(CircleShape).pressable(onClick = onAttach),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
                    val w = 2.dp.toPx()
                    drawLine(FreakyColors.Ice, androidx.compose.ui.geometry.Offset(size.width / 2, 0f), androidx.compose.ui.geometry.Offset(size.width / 2, size.height), w, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(FreakyColors.Ice, androidx.compose.ui.geometry.Offset(0f, size.height / 2), androidx.compose.ui.geometry.Offset(size.width, size.height / 2), w, androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            Spacer(Modifier.width(4.dp))
        }
        Box(Modifier.weight(1f).heightIn(min = 46.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { onFocusChange(it.isFocused) },
                maxLines = 5,
                textStyle = TextStyle(color = FreakyColors.TextPrimary, fontSize = 15.sp, lineHeight = 21.sp),
                cursorBrush = SolidColor(ice),
                // Enter adds a new line; sending is the send button's job.
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) {
                            Text(
                                when {
                                    isListening -> "Listening…"
                                    isThinking -> "Type next command..."
                                    else -> "Ask Freaky..."
                                },
                                color = ice.copy(alpha = 0.55f),
                                fontSize = 15.sp,
                                maxLines = 1
                            )
                        }
                        inner()
                    }
                }
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (isListening) Color(0x55FF5A5A) else Color.White.copy(alpha = 0.07f))
                .border(1.dp, if (isListening) Color(0xFFFF8A8A) else Color.Transparent, CircleShape)
                .semantics { contentDescription = if (isListening) "Stop voice input" else "Speak command" }
                .clickable(onClick = onMic),
            contentAlignment = Alignment.Center
        ) {
            VoiceBars(isListening, { micLevel }, if (isListening) Color.White else ice)
        }
        Spacer(Modifier.width(6.dp))
        SendButton(enabled = text.isNotBlank() || hasAttachment, onClick = onSend)
    }
}

/** The five bars on the voice button. Drawn, not laid out, and still while nobody uses Freaky. */
@Composable
private fun VoiceBars(listening: Boolean, level: () -> Float, color: Color) {
    val size = remember { androidx.compose.animation.core.Animatable(1f) }
    val awake = Awake.on.value
    LaunchedEffect(listening, awake) {
        val still = kotlin.coroutines.coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor == 0f
        val (low, high, time) = if (listening) Triple(0.65f, 1.38f, 420) else Triple(0.94f, 1.06f, 2400)
        if (still || (!listening && !awake)) {
            size.animateTo(1f, tween(700, easing = FastOutSlowInEasing))
        } else {
            while (true) {
                size.animateTo(high, tween(time, easing = FastOutSlowInEasing))
                size.animateTo(low, tween(time, easing = FastOutSlowInEasing))
            }
        }
    }
    androidx.compose.foundation.Canvas(Modifier.size(24.dp, 28.dp)) {
        val heights = if (listening) VOICE_BARS else IDLE_BARS
        val w = 2.8.dp.toPx()
        heights.forEachIndexed { i, h ->
            val factor = if (listening) (if (i % 2 == 1) 2.05f - size.value else size.value) * (0.75f + level() * 0.9f) else size.value
            val tall = (h * factor).coerceIn(5f, 28f).dp.toPx()
            drawRoundRect(
                color,
                topLeft = androidx.compose.ui.geometry.Offset(i * (w + 2.5.dp.toPx()), (this.size.height - tall) / 2f),
                size = androidx.compose.ui.geometry.Size(w, tall),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 2f)
            )
        }
    }
}

private val VOICE_BARS = intArrayOf(10, 20, 14, 24, 12)
private val IDLE_BARS = intArrayOf(9, 16, 22, 14, 10)

/** Gradient send button that springs to life once there is something to send. */
@Composable
fun SendButton(enabled: Boolean, onClick: () -> Unit, size: androidx.compose.ui.unit.Dp = 44.dp) {
    val scale by androidx.compose.animation.core.animateFloatAsState(
        if (enabled) 1f else 0.9f,
        spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
        label = "sendScale"
    )
    val glow by androidx.compose.animation.core.animateFloatAsState(if (enabled) 1f else 0f, tween(260), label = "sendGlow")
    Box(
        Modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .drawBehind {
                if (glow > 0f) {
                    drawCircle(
                        Brush.radialGradient(
                            listOf(FreakyColors.Violet.copy(alpha = 0.55f * glow), Color.Transparent),
                            radius = this.size.minDimension * 0.85f
                        ),
                        radius = this.size.minDimension * 0.85f
                    )
                }
            }
            .clip(CircleShape)
            .background(
                if (enabled) Brush.linearGradient(listOf(FreakyColors.Cyan, FreakyColors.Blue, FreakyColors.Violet))
                else Brush.linearGradient(listOf(Color(0x1FFFFFFF), Color(0x0FFFFFFF)))
            )
            .border(1.dp, if (enabled) Color.White.copy(alpha = 0.35f) else FreakyColors.Stroke, CircleShape)
            .semantics { contentDescription = "Send" }
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        FreakyIconView(
            FreakyIcon.Send,
            if (enabled) Color.White else FreakyColors.TextTertiary,
            size * 0.46f
        )
    }
}

/**
 * Softly fades the list into the background at its top and bottom, so messages don't end in
 * a hard line right above the typing bar.
 */
internal fun Modifier.fadingEdges(): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val edge = 28.dp.toPx().coerceAtMost(size.height / 4)
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                (edge / size.height) to Color.Black,
                (1f - edge / size.height) to Color.Black,
                1f to Color.Transparent
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
        )
    }
