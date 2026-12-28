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
    private var playback: FreakyAiVoice.Playback? = null
    private var pending: Triple<String, Boolean, (() -> Unit)?>? = null
    /** The phone has no working speech engine; the natural voice still works. */
    private var engineFailed = false
    private val audio = appContext.getSystemService(android.media.AudioManager::class.java)
    /** Music gets quieter while Freaky talks; a call or another speaker silences Freaky. */
    private val focus = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
        .setOnAudioFocusChangeListener { change ->
            if (change == android.media.AudioManager.AUDIOFOCUS_LOSS || change == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop()
        }.build()
    private val doneCallbacks = mutableMapOf<String, () -> Unit>()

    /** True while Freaky is talking; the mic should not listen to its own voice. */
    @Volatile
    var isSpeaking: Boolean = false
        private set(value) {
            if (field != value) {
                field = value
                runCatching { if (value) audio.requestAudioFocus(focus) else audio.abandonAudioFocusRequest(focus) }
                onSpeakingChanged?.let { cb -> mainHandler.post { cb(value) } }
            }
        }

    /** Something the user should read once, such as why the voice suddenly sounds different. */
    var onNotice: ((String) -> Unit)? = null

    /** Called on the main thread when speech starts or stops. */
    var onSpeakingChanged: ((Boolean) -> Unit)? = null

    override fun onInit(status: Int) {
        val usable = status == TextToSpeech.SUCCESS && listOf(Locale("en", "IN"), Locale.US, Locale.getDefault()).any {
            runCatching { textToSpeech.setLanguage(it) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE
        }
        if (!usable) {
            engineFailed = true
            // Nothing can be read aloud, but whoever waits for the end of the sentence must go on.
            pending?.third?.let { mainHandler.post(it) }
            pending = null
            return
        }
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
        pending?.let { (text, tamil, onDone) ->
            pending = null
            speakWithPhone(text, tamil, onDone)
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
        // Tamil script goes to the native Tamil voice so Tamil / Thanglish sound natural;
        // everything else uses Freaky's bold, clear English voice.
        val tamil = FreakyLanguage.hasTamilScript(spoken)
        val natural = if (tamil) FreakyAiVoice.chosen(appContext) else null
        if (natural != null) speakNatural(spoken, natural, onDone) else speakWithPhone(spoken.ifBlank { message }, tamil, onDone)
    }

    /** The natural online voice; the phone's own Tamil voice steps in when it can't speak. */
    private fun speakNatural(text: String, who: FreakyAiVoice.Speaker, onDone: (() -> Unit)?) {
        stop()
        val mine = FreakyAiVoice.Playback()
        playback = mine
        Thread {
            val spoke = FreakyAiVoice.speak(appContext, text, who, mine) { mainHandler.post { if (playback === mine) isSpeaking = true } }
            mainHandler.post {
                if (playback !== mine || mine.cancelled) return@post
                playback = null
                if (spoke) {
                    isSpeaking = false
                    onDone?.invoke()
                } else {
                    FreakyAiVoice.newLimitNotice(appContext)?.let { onNotice?.invoke(it) }
                    speakWithPhone(text, true, onDone)
                }
            }
        }.start()
    }

    private fun speakWithPhone(text: String, tamil: Boolean, onDone: (() -> Unit)?) {
        playback?.cancel()
        playback = null
        if (!isReady) {
            if (engineFailed) onDone?.let { mainHandler.post(it) } else pending = Triple(text, tamil, onDone)
            return
        }
        reloadVoices() // picks up a voice changed in Settings
        applyVoice(tamil)
        val id = "FREAKY_${utteranceCounter.incrementAndGet()}"
        if (onDone != null) synchronized(doneCallbacks) { doneCallbacks[id] = onDone }
        val result = textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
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

    /** Plays [text] with a specific voice (Settings preview). [onEnd] runs when it finished. */
    fun preview(voice: android.speech.tts.Voice, text: String, onEnd: () -> Unit) {
        stop()
        if (!isReady) { onEnd(); return }
        textToSpeech.voice = voice
        textToSpeech.setPitch(if (voice.locale.language == "ta") 1.0f else 0.92f)
        textToSpeech.setSpeechRate(0.97f)
        val id = "FREAKY_PREVIEW_${utteranceCounter.incrementAndGet()}"
        synchronized(doneCallbacks) { doneCallbacks[id] = onEnd }
        if (textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) finish(id)
    }

    /** Plays [text] with a natural voice. [onEnd] gets false when it couldn't be reached. */
    fun previewNatural(who: FreakyAiVoice.Speaker, text: String, onEnd: (Boolean) -> Unit) {
        stop()
        val mine = FreakyAiVoice.Playback()
        playback = mine
        Thread {
            val spoke = FreakyAiVoice.speak(appContext, text, who, mine) { mainHandler.post { if (playback === mine) isSpeaking = true } }
            mainHandler.post {
                if (playback === mine) {
                    playback = null
                    isSpeaking = false
                    onEnd(spoke)
                }
            }
        }.start()
    }

    private companion object {
        val TAMIL: Locale = Locale("ta", "IN")
    }

    fun stop() {
        synchronized(doneCallbacks) { doneCallbacks.clear() }
        pending = null
        playback?.cancel()
        playback = null
        isSpeaking = false
        textToSpeech.stop()
    }

    fun shutdown() {
        stop()
        // Android keeps a closed engine for a while; without this it kept every closed screen too.
        textToSpeech.setOnUtteranceProgressListener(null)
        textToSpeech.shutdown()
        isReady = false
        pending = null
        onNotice = null
        onSpeakingChanged = null
        synchronized(doneCallbacks) { doneCallbacks.clear() }
    }
}
