package com.freaky.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class FreakySpeaker(context: Context) : TextToSpeech.OnInitListener {

    private val textToSpeech = TextToSpeech(context.applicationContext, this)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val utteranceCounter = AtomicLong(0)

    private var isReady = false
    private var pending: Pair<String, (() -> Unit)?>? = null
    private val doneCallbacks = mutableMapOf<String, () -> Unit>()

    /** True while Freaky is talking; the mic should not listen to its own voice. */
    @Volatile
    var isSpeaking: Boolean = false
        private set(value) {
            if (field != value) {
                field = value
                onSpeakingChanged?.let { cb -> mainHandler.post { cb(value) } }
            }
        }

    /** Called on the main thread when speech starts or stops. */
    var onSpeakingChanged: ((Boolean) -> Unit)? = null

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val result = textToSpeech.setLanguage(Locale("en", "IN"))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) return
        isReady = true
        textToSpeech.setPitch(0.78f)
        textToSpeech.setSpeechRate(0.90f)
        textToSpeech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                isSpeaking = true
            }

            override fun onDone(utteranceId: String?) = finish(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finish(utteranceId)

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                isSpeaking = false
                synchronized(doneCallbacks) { doneCallbacks.remove(utteranceId) }
            }
        })
        pending?.let { (text, onDone) ->
            pending = null
            speak(text, onDone)
        }
    }

    private fun finish(utteranceId: String?) {
        isSpeaking = false
        val callback = synchronized(doneCallbacks) { doneCallbacks.remove(utteranceId) } ?: return
        mainHandler.post(callback)
    }

    /**
     * Speaks [message]. [onDone] runs on the main thread once the speech has finished,
     * which is when Freaky re-opens the mic for a follow-up answer.
     */
    fun speak(message: String, onDone: (() -> Unit)? = null) {
        val spoken = message
            .replace(Regex("""\(?\+?\d[\d\s-]{7,}\d\)?"""), "") // don't read phone numbers aloud
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (!isReady) {
            pending = message to onDone
            return
        }
        // Tamil script goes to the native Tamil voice so Tamil / Thanglish sound natural.
        val tamil = FreakyLanguage.hasTamilScript(spoken) &&
            textToSpeech.isLanguageAvailable(TAMIL) >= TextToSpeech.LANG_AVAILABLE
        if (tamil) {
            textToSpeech.language = TAMIL
            textToSpeech.setPitch(1.0f)
            textToSpeech.setSpeechRate(0.95f)
        } else {
            textToSpeech.language = Locale("en", "IN")
            textToSpeech.setPitch(0.78f)
            textToSpeech.setSpeechRate(0.90f)
        }
        val id = "FREAKY_${utteranceCounter.incrementAndGet()}"
        if (onDone != null) synchronized(doneCallbacks) { doneCallbacks[id] = onDone }
        val result = textToSpeech.speak(spoken.ifBlank { message }, TextToSpeech.QUEUE_FLUSH, null, id)
        if (result != TextToSpeech.SUCCESS && onDone != null) {
            synchronized(doneCallbacks) { doneCallbacks.remove(id) }
            mainHandler.post(onDone)
        }
    }

    private companion object {
        val TAMIL: Locale = Locale("ta", "IN")
    }

    fun stop() {
        synchronized(doneCallbacks) { doneCallbacks.clear() }
        isSpeaking = false
        textToSpeech.stop()
    }

    fun shutdown() {
        stop()
        textToSpeech.shutdown()
        isReady = false
    }
}
