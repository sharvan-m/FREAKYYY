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

    data class Option(val voice: Voice, val region: String, val label: String, val detail: String, val tamil: Boolean, val offline: Voice? = null)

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
        }.sortedBy { rank(it, preferredEnglish) }
        val tamil = all.filter { isInstalled(it) && it.locale.language == "ta" }
            .sortedBy { rank(it, preferredTamil) }
        return label(english, false) + label(tamil, true)
    }

    /** One row per speaker: the HD online version, which falls back to the offline one by itself. */
    private fun label(voices: List<Voice>, tamil: Boolean): List<Option> {
        // "en-GB-language" just repeats one of the named voices.
        val named = voices.filterNot { it.name.endsWith("-language") }.ifEmpty { voices }
        return named.groupBy { regionFor(it) }.flatMap { (region, list) ->
            list.groupBy { speakerId(it.name) }.values.mapIndexed { i, versions ->
                val online = versions.firstOrNull { it.isNetworkConnectionRequired }
                val offline = versions.firstOrNull { !it.isNetworkConnectionRequired }
                Option(
                    online ?: versions.first(), region, "Voice ${i + 1}",
                    when {
                        online != null && offline != null -> "HD, also works offline"
                        online != null -> "HD, needs internet"
                        else -> "Works offline"
                    },
                    tamil, offline
                )
            }
        }
    }

    private fun online(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    } catch (_: Exception) {
        true
    }

    internal fun speakerId(name: String): String = name.removeSuffix("-network").removeSuffix("-local")

    private fun regionFor(v: Voice): String = when (v.locale.country) {
        "GB" -> "British"
        "IN" -> if (v.locale.language == "ta") "Tamil" else "Indian"
        "US" -> "American"
        "AU" -> "Australian"
        else -> v.locale.displayCountry
    }

    fun tamilAvailable(tts: TextToSpeech): Boolean =
        tts.isLanguageAvailable(Locale("ta", "IN")) >= TextToSpeech.LANG_AVAILABLE &&
            tts.voices.orEmpty().any { it.locale.language == "ta" && isInstalled(it) }

    fun chosen(context: Context, tts: TextToSpeech, tamil: Boolean): Voice? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(if (tamil) KEY_TA else KEY_EN, null)
        val opts = options(tts).filter { it.tamil == tamil }
        val pick = opts.firstOrNull { saved != null && speakerId(it.voice.name) == speakerId(saved) } ?: opts.firstOrNull()
        return if (pick?.offline != null && !online(context)) pick.offline else pick?.voice
    }

    fun save(context: Context, voice: Voice, tamil: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(if (tamil) KEY_TA else KEY_EN, voice.name).apply()
    }
}
