package com.freaky.assistant

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.CompositionLocalProvider
import com.freaky.assistant.ui.FreakyHistoryScreen
import com.freaky.assistant.ui.FreakyOnboardingScreen
import com.freaky.assistant.ui.LocalAuroraShared
import com.freaky.assistant.ui.SharedAurora
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.freaky.assistant.ui.FreakyHomeScreen
import com.freaky.assistant.ui.FreakySettingsScreen
import com.freaky.assistant.ui.theme.FreakyTheme

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_ASSIST_WAKE = "com.freaky.assistant.ACTION_ASSIST_WAKE"
        const val EXTRA_VOICE_TRIGGER = "extra_voice_trigger"
        const val EXTRA_WAKE_COMMAND = "extra_wake_command"
    }

    private val wakeCommand = mutableStateOf<String?>(null)
    private val voiceTrigger = mutableStateOf(false)
    private val wakeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeWakeIntent(intent)
        setContent {
            FreakyTheme {
                FreakyApp(
                    wakeTick = wakeTick.intValue,
                    wakeCommand = wakeCommand.value,
                    voiceTrigger = voiceTrigger.value,
                    onConsumeWake = {
                        wakeCommand.value = null
                        voiceTrigger.value = false
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Freaky is already open and listening on its own mic; no wake word needed.
        FreakyMicGate.hold(this, "app")
    }

    override fun onPause() {
        super.onPause()
        FreakyMicGate.release(this, "app", delayMs = 800L)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeWakeIntent(intent)
    }

    private fun consumeWakeIntent(intent: Intent?) {
        intent ?: return
        val cmd = intent.getStringExtra(EXTRA_WAKE_COMMAND)?.trim()
        val assist = intent.action == Intent.ACTION_ASSIST ||
            intent.action == Intent.ACTION_VOICE_COMMAND ||
            intent.action == ACTION_ASSIST_WAKE ||
            intent.getBooleanExtra(EXTRA_VOICE_TRIGGER, false)
        if (!cmd.isNullOrBlank()) {
            wakeCommand.value = cmd
            voiceTrigger.value = false
            wakeTick.intValue++
        } else if (assist) {
            voiceTrigger.value = true
            wakeCommand.value = null
            wakeTick.intValue++
        }
    }
}

private enum class Screen { Onboarding, Home, History, Settings }

@Composable
private fun FreakyApp(
    wakeTick: Int,
    wakeCommand: String?,
    voiceTrigger: Boolean,
    onConsumeWake: () -> Unit
) {
    val context = LocalContext.current
    val controller = rememberFreakyController(resumeRecent = true)
    val activity = context as? android.app.Activity
    LaunchedEffect(controller) {
        controller.onNeedUnlock = {
            if (activity != null && android.os.Build.VERSION.SDK_INT >= 26) {
                (activity.getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)
                    ?.requestDismissKeyguard(activity, null)
            }
        }
    }
    val appManager = remember(context) { FreakyAppManager(context.applicationContext) }
    val preferenceManager = remember(context) { FreakyPreferenceManager(context.applicationContext) }
    var screen by rememberSaveable {
        mutableStateOf(if (preferenceManager.isOnboarded()) Screen.Home else Screen.Onboarding)
    }
    var history by remember { mutableStateOf<List<FreakyConversation>>(emptyList()) }
    var historyTick by remember { mutableIntStateOf(0) }

    // Chats are read from disk off the main thread, so opening Chats never stalls the animation.
    LaunchedEffect(screen, historyTick) {
        if (screen == Screen.History) {
            history = withContext(Dispatchers.IO) { controller.listConversations() }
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
        if (wakeTick == 0) return@LaunchedEffect
        if (screen == Screen.Onboarding) return@LaunchedEffect
        screen = Screen.Home
        val cmd = wakeCommand?.trim()
        if (!cmd.isNullOrBlank()) {
            onConsumeWake()
            controller.submit(cmd)
        } else if (voiceTrigger) {
            onConsumeWake()
            controller.startListening()
        }
    }

    // One animated aurora behind every screen; screens draw only their content on top.
    SharedAurora {
        CompositionLocalProvider(LocalAuroraShared provides true) {
            AnimatedContent(
                targetState = screen,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    (fadeIn(tween(180)) + slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { if (forward) it / 10 else -it / 10 }) togetherWith
                        fadeOut(tween(120))
                },
                label = "screens"
            ) { current ->
                when (current) {
                    Screen.Onboarding -> FreakyOnboardingScreen(
                        preferenceManager = preferenceManager,
                        onFinished = { screen = Screen.Home }
                    )
                    Screen.Home -> FreakyHomeScreen(
                        controller = controller,
                        onOpenHistory = { screen = Screen.History },
                        onOpenSettings = { screen = Screen.Settings }
                    )
                    Screen.History -> FreakyHistoryScreen(
                        conversations = history,
                        currentId = controller.conversationId,
                        onOpen = { convo ->
                            controller.openConversation(convo)
                            screen = Screen.Home
                        },
                        onDelete = { convo ->
                            controller.deleteConversation(convo.id)
                            historyTick++
                        },
                        onBack = { screen = Screen.Home },
                        onTogglePin = { convo ->
                            controller.setPinned(convo.id, !convo.pinned)
                            historyTick++
                        },
                        onRename = { convo, title ->
                            controller.renameConversation(convo.id, title)
                            historyTick++
                        }
                    )
                    Screen.Settings -> FreakySettingsScreen(
                        appManager = appManager,
                        preferenceManager = preferenceManager,
                        onBack = { screen = Screen.Home }
                    )
                }
            }
        }
    }
}
