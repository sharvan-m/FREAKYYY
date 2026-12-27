package com.freaky.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionService
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.freaky.assistant.ui.theme.FreakyTheme

class FreakyVoiceInteractionService : VoiceInteractionService() {
    companion object {
        /** Set while Freaky is the active assistant, so the wake word can open its session directly. */
        @Volatile
        var instance: FreakyVoiceInteractionService? = null
            private set
    }

    override fun onReady() {
        super.onReady()
        instance = this
        // Runs after a restart too, when only the default assistant may use the microphone.
        if (!FreakyWakeWordService.isRunning && FreakyPreferenceManager(this).isWakeWordEnabled()) {
            FreakyWakeWordService.start(this)
        }
    }

    override fun onShutdown() {
        instance = null
        super.onShutdown()
    }
}

class FreakyRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        listener?.error(android.speech.SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onCancel(listener: Callback?) {}

    override fun onStopListening(listener: Callback?) {}
}

class FreakyVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return FreakyVoiceInteractionSession(this)
    }
}

/**
 * Native Android Assistant overlay rendered directly inside VoiceInteractionSession.onCreateContentView(),
 * so long-pressing the power button or corner-swiping shows Freaky's edge glow and floating box
 * immediately over any screen without background-activity-launch restrictions.
 */
class FreakyVoiceInteractionSession(context: Context) :
    VoiceInteractionSession(context),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner,
    OnBackPressedDispatcherOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    // Compose's BackHandler requires an OnBackPressedDispatcherOwner. A VoiceInteractionSession
    // is not an Activity, so without this the overlay threw IllegalStateException on every
    // power-button press and took the whole process (accessibility, wake word) down with it.
    private val backDispatcher = OnBackPressedDispatcher { hide() }

    private val wakeTick = mutableIntStateOf(0)
    private val wakeCommand = mutableStateOf<String?>(null)
    private val voiceTrigger = mutableStateOf(true)
    private val visible = mutableStateOf(false)
    private var rootContainer: FrameLayout? = null

    override val onBackPressedDispatcher: OnBackPressedDispatcher
        get() = backDispatcher

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        // Never open with the keyboard up. The overlay measures how much the keyboard covers it
        // (keyboardLift), so a resized window is not lifted a second time.
        window?.window?.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
    }

    private fun attachOwnersUpwards(start: View?) {
        var cur: View? = start
        while (cur != null) {
            cur.setViewTreeLifecycleOwner(this)
            cur.setViewTreeViewModelStoreOwner(this)
            cur.setViewTreeSavedStateRegistryOwner(this)
            cur.setViewTreeOnBackPressedDispatcherOwner(this)
            cur = cur.parent as? View
        }
        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeViewModelStoreOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
            decor.setViewTreeOnBackPressedDispatcherOwner(this)
        }
    }

    override fun onCreateContentView(): View {
        attachOwnersUpwards(window?.window?.decorView)
        val container = object : FrameLayout(context) {
            override fun onAttachedToWindow() {
                attachOwnersUpwards(this)
                super.onAttachedToWindow()
            }
        }.apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setViewTreeLifecycleOwner(this@FreakyVoiceInteractionSession)
            setViewTreeViewModelStoreOwner(this@FreakyVoiceInteractionSession)
            setViewTreeSavedStateRegistryOwner(this@FreakyVoiceInteractionSession)
        }
        val composeView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(this@FreakyVoiceInteractionSession)
            setViewTreeViewModelStoreOwner(this@FreakyVoiceInteractionSession)
            setViewTreeSavedStateRegistryOwner(this@FreakyVoiceInteractionSession)
            setViewTreeOnBackPressedDispatcherOwner(this@FreakyVoiceInteractionSession)
            setContent {
                CompositionLocalProvider(
                    LocalOnBackPressedDispatcherOwner provides this@FreakyVoiceInteractionSession
                ) {
                    FreakyTheme {
                        FreakyAssistOverlay(
                            openTick = wakeTick.intValue,
                            visible = visible.value,
                            wakeCommand = wakeCommand.value,
                            voiceTrigger = voiceTrigger.value,
                            onConsumeWake = {
                                wakeCommand.value = null
                                voiceTrigger.value = false
                            },
                            onOpenFullApp = { openFullApp() },
                            onDismiss = { hide() }
                        )
                    }
                }
            }
        }
        container.addView(
            composeView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        rootContainer = container
        return container
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        attachOwnersUpwards(window?.window?.decorView)
        super.onShow(args, showFlags)
        attachOwnersUpwards(rootContainer)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        val cmd = args?.getString(MainActivity.EXTRA_WAKE_COMMAND)?.trim()
        if (!cmd.isNullOrBlank()) {
            wakeCommand.value = cmd
            voiceTrigger.value = false
        } else {
            wakeCommand.value = null
            voiceTrigger.value = true
        }
        visible.value = true
        wakeTick.intValue++
    }

    override fun onHide() {
        visible.value = false
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        super.onHide()
    }

    override fun onBackPressed() {
        backDispatcher.onBackPressed()
    }

    private fun openFullApp() {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        try {
            startAssistantActivity(intent)
        } catch (_: Exception) {
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
            }
        }
        hide()
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val h = rootContainer?.height ?: 0
        if (h > 0) {
            outInsets.contentInsets.set(0, h, 0, 0)
        }
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_FRAME
    }

    override fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        store.clear()
        rootContainer = null
        super.onDestroy()
    }
}
