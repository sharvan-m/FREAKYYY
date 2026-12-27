package com.freaky.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Remembers how Freaky completed a UI task so the next identical request is replayed
 * directly instead of re-planning every step with the AI.
 *
 * Steps are stored by meaning, not coordinates: launch app X, open settings page Y,
 * scroll down, tap the element labelled "System update", back. During replay each tap is
 * only made if that label is on screen; otherwise Freaky falls back to normal planning from
 * that point and saves the corrected route afterwards.
 *
 * Routes that type or send text are never saved, so an old message can't be re-sent.
 */
data class RouteStep(val action: String, val value: String = "") {
    fun describe(): String = when (action) {
        "launch_app" -> "Opening $value…"
        "open_settings" -> "Opening ${value.ifBlank { "Settings" }}…"
        "click" -> "Tapping ${value.take(40)}…"
        "type" -> "Typing ${value.take(30)}…"
        "scroll" -> "Scrolling $value…"
        "back" -> "Going back…"
        "home" -> "Going home…"
        else -> "Working…"
    }
}

data class SavedRoute(val goal: String, val steps: List<RouteStep>, val uses: Int)

object FreakyRouteStore {
    private const val PREFS = "freaky_routes"
    private const val KEY = "routes"
    private const val MAX_ROUTES = 60
    private const val MATCH_THRESHOLD = 0.75

    private val stopWords = setOf(
        "hey", "freaky", "please", "can", "could", "you", "the", "a", "an", "my", "me", "for", "in", "on",
        "and", "to", "is", "there", "any", "of", "it", "now", "then", "just", "go", "pannu", "da", "i", "want"
    )

    internal fun tokens(goal: String): Set<String> =
        goal.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .split(' ')
            .filter { it.isNotBlank() && it !in stopWords }
            .map { if (it.length > 3 && it.endsWith("s")) it.dropLast(1) else it }
            .toSet()

    internal fun similarity(a: String, b: String): Double {
        val ta = tokens(a)
        val tb = tokens(b)
        if (ta.size < 2 || tb.size < 2) return if (ta == tb && ta.isNotEmpty()) 1.0 else 0.0
        return (ta intersect tb).size.toDouble() / (ta union tb).size
    }

    private val opposites = listOf(
        "on" to "off", "enable" to "disable", "up" to "down", "increase" to "decrease", "next" to "previous",
        "start" to "stop", "add" to "remove", "follow" to "unfollow", "like" to "unlike", "mute" to "unmute",
        "first" to "last", "lock" to "unlock", "show" to "hide", "play" to "pause"
    )

    /** Similar wording isn't enough: "turn off the AC" must not replay "turn on the AC". */
    internal fun canReplay(goal: String, route: SavedRoute): Boolean {
        fun words(text: String) = text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")).toSet()
        val now = words(goal)
        val then = words(route.goal)
        val opposite = opposites.any { (a, b) ->
            (a in now && a !in then && b in then && b !in now) || (b in now && b !in then && a in then && a !in now)
        }
        if (opposite) return false
        // Anything typed must be something this request asks for, and numbers must match.
        val typed = route.steps.filter { it.action == "type" }.flatMap { words(it.value) }.filter { it.isNotBlank() }
        if (typed.any { it in then && it !in now }) return false
        fun numbers(w: Set<String>) = w.filter { it.any(Char::isDigit) }.toSet()
        return numbers(now) == numbers(then)
    }

    fun find(context: Context, goal: String): SavedRoute? =
        readAll(context)
            .map { it to similarity(goal, it.goal) }
            .filter { it.second >= MATCH_THRESHOLD && canReplay(goal, it.first) }
            .maxByOrNull { it.second }
            ?.first

    fun save(context: Context, goal: String, steps: List<RouteStep>) {
        if (steps.isEmpty()) return
        val existing = readAll(context)
        val previous = existing.firstOrNull { similarity(goal, it.goal) >= MATCH_THRESHOLD }
        val updated = SavedRoute(goal, steps, (previous?.uses ?: 0) + 1)
        val others = existing.filterNot { previous != null && it.goal == previous.goal }
        writeAll(context, (listOf(updated) + others).take(MAX_ROUTES))
    }

    fun forget(context: Context, goal: String) {
        writeAll(context, readAll(context).filterNot { similarity(goal, it.goal) >= MATCH_THRESHOLD })
    }

    fun count(context: Context): Int = readAll(context).size

    fun clear(context: Context) = prefs(context).edit().remove(KEY).apply()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readAll(context: Context): List<SavedRoute> = try {
        val arr = JSONArray(prefs(context).getString(KEY, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val stepsArr = o.getJSONArray("steps")
            SavedRoute(
                goal = o.getString("goal"),
                steps = (0 until stepsArr.length()).map { j ->
                    val s = stepsArr.getJSONObject(j)
                    RouteStep(s.getString("a"), s.optString("v", ""))
                },
                uses = o.optInt("uses", 1)
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun writeAll(context: Context, routes: List<SavedRoute>) {
        val arr = JSONArray()
        routes.forEach { r ->
            val steps = JSONArray()
            r.steps.forEach { s -> steps.put(JSONObject().put("a", s.action).put("v", s.value)) }
            arr.put(JSONObject().put("goal", r.goal).put("steps", steps).put("uses", r.uses))
        }
        prefs(context).edit().putString(KEY, arr.toString()).apply()
    }
}
