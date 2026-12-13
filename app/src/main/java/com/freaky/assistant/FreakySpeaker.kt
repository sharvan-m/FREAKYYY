package com.freaky.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class FreakySpeaker(context: Context) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val textToSpeech = TextToSpeech(appContext, this)
    private var englishVoice: android.speech.tts.Voice? = null
    private var tamilVoice: android.speech.tts.Voice? = null

    /** The underlying engine, for listing voices in Settings. Null until ready. */
    val engine: TextToSpeech? get() = if (isReady) textToSpeech else null

    /** Re-reads the voices chosen in Settings. */
    fun reloadVoices() {
        englishVoice = FreakyVoices.chosen(appContext, textToSpeech, tamil = false)
        tamilVoice = FreakyVoices.chosen(appContext, textToSpeech, tamil = true)
    }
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
        reloadVoices()
        android.util.Log.d("FreakyVoice", "voices en=${englishVoice?.name} ta=${tamilVoice?.name} all=" +
            textToSpeech.voices.orEmpty().filter { it.locale.language in setOf("en", "ta") }.joinToString { it.name })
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
        // Tamil script goes to the native Tamil voice so Tamil / Thanglish sound natural;
        // everything else uses Freaky's bold, clear English voice.
        val tamil = FreakyLanguage.hasTamilScript(spoken)
        reloadVoices() // picks up a voice changed in Settings
        applyVoice(tamil)
        val id = "FREAKY_${utteranceCounter.incrementAndGet()}"
        if (onDone != null) synchronized(doneCallbacks) { doneCallbacks[id] = onDone }
        val result = textToSpeech.speak(spoken.ifBlank { message }, TextToSpeech.QUEUE_FLUSH, null, id)
        if (result != TextToSpeech.SUCCESS && onDone != null) {
            synchronized(doneCallbacks) { doneCallbacks.remove(id) }
            mainHandler.post(onDone)
        }
    }

    private fun applyVoice(tamil: Boolean) {
        if (tamil) {
            val v = tamilVoice
            if (v != null) textToSpeech.voice = v else textToSpeech.language = TAMIL
            textToSpeech.setPitch(1.0f)
            textToSpeech.setSpeechRate(0.97f)
        } else {
            val v = englishVoice
            if (v != null) textToSpeech.voice = v else textToSpeech.language = Locale("en", "IN")
            // Slightly deep and unhurried: confident, not robotic.
            textToSpeech.setPitch(0.92f)
            textToSpeech.setSpeechRate(0.97f)
        }
    }

    /** Plays [text] with a specific voice (Settings preview). */
    fun preview(voice: android.speech.tts.Voice, text: String) {
        if (!isReady) return
        textToSpeech.voice = voice
        textToSpeech.setPitch(if (voice.locale.language == "ta") 1.0f else 0.92f)
        textToSpeech.setSpeechRate(0.97f)
        textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "FREAKY_PREVIEW")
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
