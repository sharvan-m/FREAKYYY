package com.freaky.assistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Picks Freaky's speaking voices. The default English voice is a deep, clear British male
 * voice (Jarvis-like) when the phone has one; the Tamil voice is used for Tamil script so
 * Tamil and Thanglish sound native. The user can choose others in Settings > Voice.
 */
object FreakyVoices {

    data class Option(val voice: Voice, val label: String, val tamil: Boolean)

    private const val PREFS = "freaky_app_preferences"
    private const val KEY_EN = "voice_english"
    private const val KEY_TA = "voice_tamil"

    // Google TTS male voices that sound bold and clear, best first.
    private val preferredEnglish = listOf(
        "en-gb-x-rjs", "en-gb-x-gbd", "en-gb-x-gbb", "en-us-x-iom", "en-us-x-iol",
        "en-au-x-aub", "en-in-x-ene", "en-in-x-end"
    )
    private val preferredTamil = listOf("ta-in-x-tad", "ta-in-x-tae", "ta-in-x-tag", "ta-in-x-tac")

    fun isInstalled(v: Voice): Boolean =
        !v.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)

    private fun rank(v: Voice, preferred: List<String>): Int {
        val idx = preferred.indexOfFirst { v.name.startsWith(it) }
        val base = if (idx >= 0) idx * 10 else 1000
        val networkBonus = if (v.isNetworkConnectionRequired) 0 else 2 // local works offline
        return base + networkBonus - v.quality / 100
    }

    fun options(tts: TextToSpeech): List<Option> {
        val all = try {
            tts.voices.orEmpty()
        } catch (_: Exception) {
            emptySet()
        }
        val english = all.filter {
            isInstalled(it) && it.locale.language == "en" && it.locale.country in setOf("GB", "IN", "US", "AU")
        }.sortedBy { rank(it, preferredEnglish) }.take(8)
        val tamil = all.filter { isInstalled(it) && it.locale.language == "ta" }
            .sortedBy { rank(it, preferredTamil) }.take(4)
        return english.mapIndexed { i, v -> Option(v, labelFor(v, i), false) } +
            tamil.mapIndexed { i, v -> Option(v, labelFor(v, i), true) }
    }

    private fun labelFor(v: Voice, index: Int): String {
        val region = when (v.locale.country) {
            "GB" -> "British"
            "IN" -> if (v.locale.language == "ta") "Tamil" else "Indian"
            "US" -> "American"
            "AU" -> "Australian"
            else -> v.locale.displayCountry
        }
        val online = if (v.isNetworkConnectionRequired) " · HD online" else ""
        return "$region voice ${index + 1}$online"
    }

    fun tamilAvailable(tts: TextToSpeech): Boolean =
        tts.isLanguageAvailable(Locale("ta", "IN")) >= TextToSpeech.LANG_AVAILABLE &&
            tts.voices.orEmpty().any { it.locale.language == "ta" && isInstalled(it) }

    fun chosen(context: Context, tts: TextToSpeech, tamil: Boolean): Voice? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(if (tamil) KEY_TA else KEY_EN, null)
        val opts = options(tts).filter { it.tamil == tamil }
        return opts.firstOrNull { it.voice.name == saved }?.voice ?: opts.firstOrNull()?.voice
    }

    fun save(context: Context, voice: Voice, tamil: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(if (tamil) KEY_TA else KEY_EN, voice.name).apply()
    }
}
