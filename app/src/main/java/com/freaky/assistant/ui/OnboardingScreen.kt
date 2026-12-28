package com.freaky.assistant.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.freaky.assistant.FreakyLanguage
import com.freaky.assistant.FreakyNotificationListenerService
import com.freaky.assistant.FreakyPreferenceManager
import com.freaky.assistant.FreakySystemActions
import com.freaky.assistant.R

private const val STEPS = 5

/**
 * First-launch walkthrough: welcome, what Freaky promises, permissions, the AI key, and a
 * ready screen. Every step can be skipped; everything here is also in Settings later.
 */
@Composable
fun FreakyOnboardingScreen(
    preferenceManager: FreakyPreferenceManager,
    onFinished: () -> Unit
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = step > 0) { step-- }

    AuroraBackground {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
        ) {
            Spacer(Modifier.height(14.dp))
            StepDots(step)
            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    val forward = targetState > initialState
                    (fadeIn(tween(220)) + slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { if (forward) it / 6 else -it / 6 }) togetherWith
                        (fadeOut(tween(160)) + slideOutHorizontally(tween(240)) { if (forward) -it / 8 else it / 8 })
                },
                label = "onboarding"
            ) { s ->
                when (s) {
                    0 -> WelcomeStep()
                    1 -> PromiseStep()
                    2 -> PermissionsStep()
                    3 -> BrainStep(preferenceManager)
                    else -> ReadyStep()
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (step > 0) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .border(1.dp, FreakyColors.StrokeStrong, RoundedCornerShape(20.dp))
                            .pressable { step-- },
                        contentAlignment = Alignment.Center
                    ) { FreakyIconView(FreakyIcon.Back, FreakyColors.TextPrimary, 20.dp) }
                    Spacer(Modifier.width(12.dp))
                }
                val label = when (step) {
                    0 -> "Get started"
                    1 -> "Sounds good"
                    2 -> "Continue"
                    3 -> if (preferenceManager.getGeminiApiKey().isBlank()) "Skip for now" else "Continue"
                    else -> "Start using Freaky"
                }
                PrimaryWide(label, Modifier.weight(1f)) {
                    if (step < STEPS - 1) step++ else {
                        preferenceManager.setOnboarded(true)
                        onFinished()
                    }
                }
            }
        }
    }
}

@Composable
private fun StepDots(step: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        repeat(STEPS) { i ->
            val w by animateDpAsState(if (i == step) 22.dp else 6.dp, tween(260), label = "dot")
            Box(
                Modifier
                    .padding(horizontal = 3.dp)
                    .size(width = w, height = 6.dp)
                    .clip(CircleShape)
                    .background(if (i <= step) FreakyColors.Ice else FreakyColors.StrokeStrong)
            )
        }
    }
}

@Composable
private fun PrimaryWide(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .height(56.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFFEAF6FF), FreakyColors.Ice)))
            .pressable(onClick = onClick)
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = FreakyColors.Night, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        FreakyIconView(FreakyIcon.ChevronRight, FreakyColors.Night, 18.dp)
    }
}

@Composable
private fun StepTitle(title: String, subtitle: String) {
    Text(title, color = FreakyColors.TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 36.sp)
    Spacer(Modifier.height(8.dp))
    Text(subtitle, color = FreakyColors.TextSecondary, fontSize = 15.sp, lineHeight = 21.sp)
    Spacer(Modifier.height(22.dp))
}

// ---- 1. Welcome ----

@Composable
private fun WelcomeStep() {
    val t = rememberInfiniteTransition(label = "welcome")
    val spin = t.animateFloat(0f, 360f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "spin")
    val breathe = t.animateFloat(0.94f, 1.04f, infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe")
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(230.dp), contentAlignment = Alignment.Center) {
            // Two counter-rotating arcs around the mark, like the orbit in the logo coming alive.
            Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = spin.value }) {
                drawArc(
                    Brush.sweepGradient(listOf(Color.Transparent, FreakyColors.Violet, FreakyColors.Cyan, Color.Transparent)),
                    0f, 250f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            Canvas(Modifier.size(196.dp).graphicsLayer { rotationZ = -spin.value * 1.6f }) {
                drawArc(
                    Brush.sweepGradient(listOf(Color.Transparent, Color(0xFFFF7AD9), Color.Transparent)),
                    40f, 160f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            Image(
                painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = "Freaky",
                modifier = Modifier.size(210.dp).graphicsLayer { scaleX = breathe.value; scaleY = breathe.value }
            )
        }
        Spacer(Modifier.height(28.dp))
        Text("Meet Freaky", color = FreakyColors.TextPrimary, fontSize = 36.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Your phone, on autopilot.\nTalk or type, and Freaky does it for you.",
            color = FreakyColors.TextSecondary,
            fontSize = 16.sp,
            lineHeight = 23.sp,
            textAlign = TextAlign.Center
        )
    }
}

// ---- 2. Promise ----

@Composable
private fun PromiseStep() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 28.dp)) {
        StepTitle("How Freaky works", "A few honest things before you hand over the controls.")
        PromiseRow(FreakyIcon.Bolt, "It uses your apps like you do", "Freaky reads the screen and taps, types and scrolls to finish tasks.")
        PromiseRow(FreakyIcon.Shield, "It asks before anything risky", "Sending, paying, deleting and account changes always need your yes.")
        PromiseRow(FreakyIcon.Key, "Your key stays on this phone", "The AI key is stored only in the app and used only with Google. No accounts, no tracking.")
        PromiseRow(FreakyIcon.Mic, "The wake word is offline", "\"Hey Freaky\" is detected on the phone. Speech is only sent after you wake it.")
        PromiseRow(FreakyIcon.Close, "It never types passwords", "PINs, passwords and lock screens are always yours to enter.")
    }
}

@Composable
private fun PromiseRow(icon: FreakyIcon, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(FreakyColors.GlassStrong),
            contentAlignment = Alignment.Center
        ) { FreakyIconView(icon, FreakyColors.Ice, 20.dp) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = FreakyColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(body, color = FreakyColors.TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

// ---- 3. Permissions ----

@Composable
private fun PermissionsStep() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val openControl = rememberControlOpener()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    val r = refresh
    fun has(p: String) = FreakySystemActions.hasPermission(context, p)

    val mic = remember(r) { has(Manifest.permission.RECORD_AUDIO) }
    val notifyPost = remember(r) { Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS) }
    val contacts = remember(r) { has(Manifest.permission.READ_CONTACTS) && has(Manifest.permission.WRITE_CONTACTS) && has(Manifest.permission.CALL_PHONE) }
    val device = remember(r) { FreakySystemActions.isAccessibilityEnabled(context) }
    val notifRead = remember(r) { FreakyNotificationListenerService.hasNotificationAccess(context) }
    val assistant = remember(r) { FreakySystemActions.isDefaultAssistant(context) }
    val granted = listOf(mic, notifyPost, contacts, device, notifRead, assistant).count { it }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 28.dp)) {
        StepTitle("Give Freaky its senses", "Allow what you want Freaky to help with. $granted of 6 ready. You can change these later in Settings.")
        SettingsGroup {
            SettingsRow(FreakyIcon.Mic, "Microphone", "Talk to Freaky", trailing = {
                StatusOrAction(mic, "Allow") { launcher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
            })
            GroupDivider()
            SettingsRow(FreakyIcon.Shield, "Device control", "Lets Freaky tap and type in apps. Recommended", trailing = {
                StatusOrAction(device, "Open", openControl)
            })
            GroupDivider()
            SettingsRow(FreakyIcon.Phone, "Contacts and calls", "Call, text and save people by name", trailing = {
                StatusOrAction(contacts, "Allow") {
                    launcher.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS, Manifest.permission.CALL_PHONE))
                }
            })
            GroupDivider()
            SettingsRow(FreakyIcon.Bell, "Read notifications", "Summarise and reply to messages", trailing = {
                StatusOrAction(notifRead, "Open") { FreakyNotificationListenerService.openNotificationAccessSettings(context) }
            })
            if (Build.VERSION.SDK_INT >= 33) {
                GroupDivider()
                SettingsRow(FreakyIcon.Bell, "Show notifications", "Task progress and the wake word", trailing = {
                    StatusOrAction(notifyPost, "Allow") { launcher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
                })
            }
            GroupDivider()
            SettingsRow(FreakyIcon.Logo, "Power button", "Long-press power to open Freaky", trailing = {
                StatusOrAction(assistant, "Set up") { FreakySystemActions.openDefaultAssistantSettings(context) }
            })
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "If Device control is greyed out, open Freaky's App info, tap the ⋮ menu and choose \"Allow restricted settings\" first.",
            color = FreakyColors.TextTertiary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
    }
}

// ---- 4. AI key ----

@Composable
private fun BrainStep(prefs: FreakyPreferenceManager) {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 28.dp)) {
        StepTitle(
            "Connect the brain",
            "Freaky thinks with Google Gemini. Paste a free API key from Google AI Studio. Simple commands like Wi-Fi or alarms work without it.\n\nWith a free key, Google may use what is sent to improve its products, and people may review it. Don't share secrets in chats. Google allows Gemini keys only from age 18."
        )
        SettingsGroup { ApiKeyRow(prefs, version) { version++ } }
        Spacer(Modifier.height(14.dp))
        FreakyButton("Get a free key", FreakyButtonStyle.Secondary) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}

// ---- 5. Ready ----

@Composable
private fun ReadyStep() {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(FreakyLanguage.load(context)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 28.dp)) {
        StepTitle("You're all set", "Pick how Freaky talks to you, then try one of these.")
        SettingsGroup {
            FreakyLanguage.Mode.entries.forEachIndexed { i, m ->
                if (i > 0) GroupDivider()
                Row(
                    Modifier.fillMaxWidth().pressable {
                        FreakyLanguage.set(context, m)
                        mode = m
                    }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(m.label, color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(m.subtitle, color = FreakyColors.TextSecondary, fontSize = 12.sp)
                    }
                    Box(
                        Modifier.size(22.dp).clip(CircleShape)
                            .background(if (m == mode) FreakyColors.Blue else Color.Transparent)
                            .border(1.5.dp, if (m == mode) FreakyColors.Blue else FreakyColors.StrokeStrong, CircleShape),
                        contentAlignment = Alignment.Center
                    ) { if (m == mode) FreakyIconView(FreakyIcon.Check, Color.White, 12.dp) }
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        SectionLabel("Try saying")
        listOf("Turn on Wi-Fi", "Set an alarm for 6 am", "Read my new messages", "Open YouTube and search lo-fi music").forEach {
            Text(
                "“$it”",
                color = FreakyColors.Ice,
                fontSize = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(FreakyColors.Glass)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }
}
