package com.freaky.assistant

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import com.freaky.assistant.ui.MorphNavHost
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
        // A recreated screen gets its old intent again; what it asked for has already been done.
        if (savedInstanceState == null) consumeWakeIntent(intent)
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
        // Any app can open this screen, so words inside an intent are never obeyed. Only the
        // developer's debug build accepts them, for testing over USB.
        val cmd = if (BuildConfig.DEBUG) intent.getStringExtra(EXTRA_WAKE_COMMAND)?.trim() else null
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

private enum class Screen(val depth: Int) { Onboarding(0), Home(1), History(2), Settings(2) }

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
    var history by remember { mutableStateOf<List<FreakyConversation>?>(null) }
    // Set while a chat picked from the list is opening, so Home grows out of that card.
    var chatOrigin by remember { mutableStateOf<String?>(null) }
    var historyTick by remember { mutableIntStateOf(0) }

    // Chats are read from disk off the main thread, so opening Chats never stalls the animation.
    LaunchedEffect(screen, historyTick) {
        if (screen == Screen.History || history == null) { // ready before Chats is first opened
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
            MorphNavHost(
                target = screen.name,
                depth = { Screen.valueOf(it).depth },
                backTo = { if (it == Screen.History.name || it == Screen.Settings.name) Screen.Home.name else null },
                originKey = {
                    when (it) {
                        Screen.History.name -> if (chatOrigin == null) "page:history" else null
                        Screen.Settings.name -> "page:settings"
                        Screen.Home.name -> chatOrigin
                        else -> null
                    }
                },
                onBack = { screen = Screen.Home },
                onSettled = { if (screen == Screen.Home) chatOrigin = null }
            ) { current ->
                when (Screen.valueOf(current)) {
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
                        conversations = history.orEmpty(),
                        loading = history == null,
                        currentId = controller.conversationId,
                        onOpen = { convo ->
                            chatOrigin = "chat:${convo.id}" // the chat opens out of its card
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
