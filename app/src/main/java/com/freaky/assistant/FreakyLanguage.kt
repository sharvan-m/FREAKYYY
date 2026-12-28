package com.freaky.assistant

import android.content.Context

/**
 * Freaky's reply language.
 *
 * Tamil and Thanglish are spoken by the Tamil (ta-IN) voice from Tamil-script text, so they
 * sound like a native speaker instead of an English voice reading romanised Tamil. For
 * Thanglish the screen shows Thanglish while the voice reads the same words in Tamil script.
 */
object FreakyLanguage {

    enum class Mode(val key: String, val label: String, val subtitle: String) {
        AUTO("auto", "Auto", "Reply in the language you use"),
        ENGLISH("english", "English", "Always reply in English"),
        TAMIL("tamil", "தமிழ்", "Reply and speak in Tamil"),
        THANGLISH("thanglish", "Thanglish", "Tamil in English letters, spoken in Tamil")
    }

    /** Separates what is shown from what is spoken in model replies. */
    const val SPEECH_MARKER = "@@SPEECH@@"

    @Volatile
    var current: Mode = Mode.AUTO
        private set

    private const val PREFS = "freaky_app_preferences"
    private const val KEY = "reply_language"

    fun load(context: Context): Mode {
        val key = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, Mode.AUTO.key)
        current = Mode.entries.firstOrNull { it.key == key } ?: Mode.AUTO
        return current
    }

    fun set(context: Context, mode: Mode) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, mode.key).apply()
        current = mode
    }

    /** Language for the speech recogniser. Tamil and Thanglish speakers are best heard as ta-IN. */
    fun recognizerTag(): String = when (current) {
        Mode.TAMIL, Mode.THANGLISH -> "ta-IN"
        else -> "en-IN"
    }

    /** What the user said last, so Auto answers a Thanglish web question in Thanglish. */
    @Volatile
    var lastInput: String = ""

    val needsLocalizing: Boolean
        get() = current == Mode.TAMIL || current == Mode.THANGLISH

    /**
     * The language of one message: Tamil script -> TAMIL, romanised Tamil -> THANGLISH,
     * otherwise ENGLISH. Used by Auto so Freaky answers in the language of THIS message and
     * doesn't drift into Thanglish because earlier replies were Thanglish.
     */
    fun detect(text: String): Mode = when {
        hasTamilScript(text) -> Mode.TAMIL
        looksThanglish(text) -> Mode.THANGLISH
        else -> Mode.ENGLISH
    }

    /** Rule appended to the routing prompt (JSON replies) for [userInput]. */
    fun routingRule(userInput: String = ""): String = when (if (current == Mode.AUTO) detect(userInput) else current) {
        Mode.ENGLISH -> "LANGUAGE: write \"reply\" in clear English ONLY - even if earlier replies in this chat were Tamil or Thanglish. Do not add \"speech\"."
        Mode.TAMIL -> "LANGUAGE: write \"reply\" in natural, conversational Tamil (Tamil script) the way people in Tamil Nadu actually talk - not formal or translated-sounding. Also add \"speech\": the same reply in Tamil script."
        Mode.THANGLISH -> "LANGUAGE: write \"reply\" in natural Thanglish (Tamil written in English letters, mixed with everyday English words, e.g. \"Sari da, alarm 6 mani ku vechiten\"). Also add \"speech\": the same sentence in Tamil script as it is spoken in Tamil Nadu, with English words kept in English letters, so a Tamil voice can read it naturally."
        Mode.AUTO -> "LANGUAGE: reply in the same language and style the user wrote in (English, Tamil, or Thanglish). If your \"reply\" contains any Tamil (in Tamil or English letters), also add \"speech\": the same reply in Tamil script."
    }

    /** Rule appended to prose answers (web answers, summaries). */
    fun proseRule(): String = when (if (current == Mode.AUTO) detect(lastInput) else current) {
        Mode.ENGLISH, Mode.AUTO -> ""
        Mode.TAMIL -> "Answer in natural conversational Tamil (Tamil script). After the answer, on a new line write $SPEECH_MARKER followed by the same answer in Tamil script as it is spoken, with English words kept in English letters."
        Mode.THANGLISH -> "Answer in natural Thanglish (Tamil in English letters mixed with everyday English; no Tamil letters in this part). Write numbers as digits. After the answer, on a new line write $SPEECH_MARKER followed by the same answer in Tamil script as it is spoken, with English words kept in English letters."
    }

    fun hasTamilScript(text: String): Boolean = text.any { it in '஀'..'௿' }


    private val thanglishWords = setOf(
        "da", "di", "dei", "machi", "enna", "epdi", "eppadi", "irukku", "iruku", "irukken", "pannu", "pannunga",
        "panren", "pannalam", "sari", "seri", "illa", "illai", "venum", "vendam", "vanakkam", "nanri", "romba",
        "konjam", "naan", "nee", "neenga", "unga", "enga", "inga", "anga", "ippo", "appo", "aana", "aama",
        "theriyum", "theriyala", "solren", "sollu", "vaa", "po", "ponga", "vanga", "saptiya", "kekkura",
        "mudinjuthu", "vechiten", "ku", "la", "nu", "thaan", "dhaan", "paaru", "paakalam", "okva"
    )

    /** Romanised Tamil (Thanglish) reply with no Tamil script - needs converting for the Tamil voice. */
    fun looksThanglish(text: String): Boolean {
        if (hasTamilScript(text)) return false
        val words = text.lowercase().split(Regex("[^a-z]+")).filter { it.isNotBlank() }
        return words.count { it in thanglishWords } >= 2
    }

    /** Splits "display @@SPEECH@@ speech" into its parts. */
    fun split(text: String): Pair<String, String> {
        val i = text.indexOf(SPEECH_MARKER)
        if (i < 0) return text.trim() to text.trim()
        val display = text.substring(0, i).trim()
        val speech = text.substring(i + SPEECH_MARKER.length).trim()
        return display to speech.ifBlank { display }
    }
}
