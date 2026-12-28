package com.freaky.assistant

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** "Weather" without a place means here: an approximate position, read once per question and never kept. */
object FreakyWeather {

    private const val WHICH = "Which city? You can just say its name."
    private const val FRESH_MS = 30 * 60_000L
    private const val USABLE_MS = 2 * 60 * 60_000L

    private val SUBJECT = setOf("weather", "climate", "forecast", "temperature", "rain", "raining", "rainy", "umbrella", "humidity", "mazhai", "malai", "மழை", "வானிலை", "வெதர்", "வெயில்")
    private val FILLER = setOf(
        "what", "whats", "what's", "how", "hows", "how's", "is", "it", "the", "will", "going", "to", "there", "be", "do", "i", "need", "an", "a", "of", "in", "at", "for", "near",
        "tell", "me", "give", "show", "check", "please", "current", "currently", "live", "now", "right", "today", "todays", "today's", "tonight", "tomorrow", "tomorrow's", "tomorrows", "outside", "here",
        "my", "city", "area", "place", "location", "around", "like", "chance", "any", "this", "morning", "afternoon", "evening", "report", "update",
        "enna", "ena", "epdi", "eppadi", "irukku", "iruku", "iruk", "varuma", "varum", "vara", "ippo", "ipo", "innaiku", "innaikku", "inniku", "naalaiku", "nalaiku", "naalaikku", "nalaikku", "inga", "ah", "sollu", "da",
        "இன்னைக்கு", "இன்று", "இப்போ", "நாளைக்கு", "நாளை", "எப்படி", "இருக்கு", "வருமா", "என்ன", "இங்க", "இங்கே", "சொல்லு"
    )
    private val NOT_CITIES = setOf(
        "ok", "okay", "thanks", "thank you", "hi", "hello", "hey", "yes", "no", "nothing", "leave it", "never mind", "nevermind", "cancel", "stop", "vendam", "sari", "seri", "nanri",
        "why", "what", "how", "who", "here", "my city", "i don't know", "not now", "later", "bye", "good", "nice", "help"
    )

    private fun words(q: String) = q.lowercase().replace(Regex("[?!.,]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }

    /** A weather question about where the user is: it names no place and is about nothing else. */
    fun isHere(query: String): Boolean {
        val w = words(query)
        // "temperature" alone may mean the phone or the AC.
        return w.any { it in SUBJECT } && w.all { it in SUBJECT || it in FILLER } && w != listOf("temperature") && w != listOf("rain") && w != listOf("umbrella")
    }

    fun isTomorrow(query: String) = words(query).any { it in setOf("tomorrow", "tomorrow's", "tomorrows", "naalaiku", "nalaiku", "naalaikku", "nalaikku", "நாளைக்கு", "நாளை") }

    fun asksForCity(message: String) = message.endsWith(WHICH)

    /** "Chennai" after "Which city?". */
    fun looksLikeCity(text: String): Boolean {
        val t = text.lowercase().trim().trimEnd('.', '?', '!', ',')
        return t !in NOT_CITIES && Regex("""[\p{L}\p{M}][\p{L}\p{M}' .-]{1,40}""").matches(t) && t.split(Regex("\\s+")).size <= 3
    }

    /** [ask] shows Android's own question and returns true when the user allowed it. */
    suspend fun answerHere(c: Context, query: String, ask: suspend () -> Boolean): SystemActionOutcome {
        fun which(why: String) = SystemActionOutcome(true, "$why $WHICH")
        if (FreakySwitches.isOff(c, FreakySwitches.LOCATION)) return which("Location is off in Freaky.")
        val permission = Manifest.permission.ACCESS_COARSE_LOCATION
        if (!FreakySystemActions.isGranted(c, permission)) {
            // Asked once, the first time it is needed. After a no, Settings is the place to change it.
            val prefs = c.getSharedPreferences("freaky_switches", Context.MODE_PRIVATE)
            val allowed = if (prefs.getBoolean("asked_location", false)) false else ask()
            if (!allowed || !FreakySystemActions.isGranted(c, permission)) return SystemActionOutcome(true, WHICH)
        }
        val manager = c.getSystemService(LocationManager::class.java) ?: return SystemActionOutcome(true, WHICH)
        if (!LocationManagerCompat.isLocationEnabled(manager)) return which("Your phone's location is off.")
        val spot = position(c, manager) ?: return which("I couldn't find where you are.")
        return FreakyGeminiClient.weatherAt(spot.first, spot.second, isTomorrow(query))?.let { SystemActionOutcome(true, it) }
            ?: SystemActionOutcome(false, "I couldn't reach the weather service just now. Try again in a moment.")
    }

    fun noteAsked(c: Context) = c.getSharedPreferences("freaky_switches", Context.MODE_PRIVATE).edit().putBoolean("asked_location", true).apply()

    /** About a kilometre: enough for the weather, not for an address. */
    internal fun rounded(v: Double): Double = Math.round(v * 100) / 100.0

    private fun ageMs(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000L

    private suspend fun position(c: Context, m: LocationManager): Pair<Double, Double>? {
        val providers = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { p -> runCatching { m.isProviderEnabled(p) }.getOrDefault(false) }
        fun last() = providers.mapNotNull { p ->
            try { m.getLastKnownLocation(p) } catch (_: SecurityException) { null } catch (_: IllegalArgumentException) { null }
        }.minByOrNull(::ageMs)
        val known = last()
        val found = known?.takeIf { ageMs(it) < FRESH_MS }
            ?: providers.firstNotNullOfOrNull { p -> withTimeoutOrNull(5_000L) { once(c, m, p) } }
            ?: known?.takeIf { ageMs(it) < USABLE_MS }
        return found?.let { rounded(it.latitude) to rounded(it.longitude) }
    }

    /** One reading, then the phone's location rests again. */
    private suspend fun once(c: Context, m: LocationManager, provider: String): Location? = suspendCancellableCoroutine { go ->
        val signal = CancellationSignal()
        go.invokeOnCancellation { signal.cancel() }
        try {
            LocationManagerCompat.getCurrentLocation(m, provider, signal, ContextCompat.getMainExecutor(c)) { if (go.isActive) go.resume(it) }
        } catch (_: SecurityException) {
            if (go.isActive) go.resume(null)
        } catch (_: IllegalArgumentException) {
            if (go.isActive) go.resume(null)
        }
    }
}
