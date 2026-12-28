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
        "press_keys" -> "Pressing $value…"
        "scroll" -> "Scrolling $value…"
        "back" -> "Going back…"
        "home" -> "Going home…"
        else -> "Working…"
    }
}

data class SavedRoute(
    val goal: String,
    val steps: List<RouteStep>,
    val uses: Int,
    val millis: Long = 0L,
    /** Replays in a row that didn't fit the screen any more; a second one forgets the route. */
    val failures: Int = 0
)

object FreakyRouteStore {
    private const val PREFS = "freaky_routes"
    private const val KEY = "routes"
    private const val DEAD = "dead_ends"
    private const val MAX_ROUTES = 60
    private const val MATCH_THRESHOLD = 0.8

    private val stopWords = setOf(
        "hey", "freaky", "please", "can", "could", "you", "the", "a", "an", "my", "me", "for", "in", "on",
        "and", "to", "is", "there", "any", "of", "it", "now", "then", "just", "go", "pannu", "da", "i", "want",
        // Different words for the same thing: "show the timer tab", "navigate to the timer tab".
        "open", "show", "navigate", "view", "bring", "display", "app", "tapping", "tap", "button", "buttons", "using", "by", "with"
    )

    internal fun tokens(goal: String): Set<String> =
        goal.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ")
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

    /** Drops what didn't help: a page opened and left again, a scroll undone, the same thing twice. */
    internal fun clean(steps: List<RouteStep>): List<RouteStep> {
        val out = mutableListOf<RouteStep>()
        for (s in steps) {
            val last = out.lastOrNull()
            when {
                s.action == "back" && last != null && last.action in setOf("click", "open_settings") -> out.removeAt(out.lastIndex)
                s.action == "scroll" && last?.action == "scroll" &&
                    setOf(s.value, last.value) in listOf(setOf("up", "down"), setOf("left", "right")) -> out.removeAt(out.lastIndex)
                s == last && s.action in setOf("launch_app", "open_settings", "type") -> Unit
                else -> out.add(s)
            }
        }
        return out
    }

    /** Never remembered: anything about money, calls, messages, sign-ins or deleting. */
    private val PRIVATE = Regex(
        """\b(send|reply|message|msg|call|dial|pay|payment|upi|transfer|buy|order|password|pin|otp|login|log in|sign in|delete|remove|uninstall)\b""",
        RegexOption.IGNORE_CASE
    )

    /** Only opening an app is no method: that works when the app happens to be on the right page already. */
    private fun isMethod(steps: List<RouteStep>) = steps.any { it.action !in setOf("launch_app", "home", "back") }

    /** A proven route gives way only to a shorter way to the same last step, when it stopped working, or when it needed
     * more steps to get there. */
    internal fun isBetter(new: List<RouteStep>, old: SavedRoute) =
        old.failures > 0 || (new.size < old.steps.size && new.last() == old.steps.last()) ||
            (new.size > old.steps.size && new.take(old.steps.size) == old.steps)

    /** Called only after the result was confirmed on the screen. */
    fun save(context: Context, goal: String, steps: List<RouteStep>, millis: Long = 0L) {
        val short = clean(steps)
        if (!isMethod(short) || short.any { it.action == "click" && FreakyAutomationAgent.dangerIn(it.value, "") } || PRIVATE.containsMatchIn(goal) || short.any { PRIVATE.containsMatchIn(it.value) }) return
        val existing = readAll(context)
        val previous = existing.firstOrNull { similarity(goal, it.goal) >= MATCH_THRESHOLD && canReplay(goal, it) }
        val keepOld = previous != null && !isBetter(short, previous)
        val updated = if (keepOld) previous!!.copy(uses = previous.uses + 1)
            else SavedRoute(goal, short, (previous?.uses ?: 0) + 1, millis)
        writeAll(context, (listOf(updated) + existing.filterNot { it === previous }).take(MAX_ROUTES))
    }

    fun succeeded(context: Context, route: SavedRoute) =
        writeAll(context, readAll(context).map { if (it.goal == route.goal) it.copy(uses = it.uses + 1, failures = 0) else it })

    fun failed(context: Context, route: SavedRoute) =
        writeAll(context, readAll(context).mapNotNull { if (it.goal != route.goal) it else it.copy(failures = it.failures + 1).takeIf { r -> r.failures < 2 } })

    /** What worked for related tasks in the same app, as short hints. Typed words stay out of them. */
    internal fun hintsFrom(goal: String, routes: List<SavedRoute>): List<String> {
        val words = tokens(goal)
        return routes.mapNotNull { r ->
            val app = r.steps.firstOrNull { it.action == "launch_app" }?.value ?: (if (r.steps.any { it.action == "open_settings" }) "settings" else return@mapNotNull null)
            val sameApp = tokens(app).any { it in words }
            val score = similarity(goal, r.goal)
            if (sameApp && score < 1.0) score to r else null
        }.sortedByDescending { it.first }.take(2).map { (_, r) ->
            "HINT from an earlier task (\"${r.goal.take(80)}\"): " + r.steps.take(8).joinToString(" > ") {
                when (it.action) {
                    "launch_app" -> "open ${it.value}"
                    "open_settings" -> "open_settings ${it.value}"
                    "click" -> "tap \"${it.value.take(40)}\""
                    "type" -> "type the text"
                    "press_keys" -> "press_keys in one step"
                    "scroll" -> "scroll ${it.value}"
                    else -> it.action
                }
            } + ". Use the same way if it fits; the current screen decides, and never reuse its old numbers or text."
        }
    }

    fun hints(context: Context, goal: String): List<String> {
        val dead = try {
            JSONArray(prefs(context).getString(DEAD, "[]")).let { a -> (0 until a.length()).map { a.getString(it) } }
        } catch (_: Exception) {
            emptyList()
        }
        val app = tokens(goal)
        return hintsFrom(goal, readAll(context)) +
            dead.filter { d -> tokens(d.substringBefore('|').replace('.', ' ')).any { it in app } }.take(3).map { "HINT: tapping \"${it.substringAfter('|')}\" did nothing last time." }
    }

    /** One short lesson from a tap that did nothing. Only the button's own name is kept. */
    fun learnDeadEnd(context: Context, app: String, label: String) {
        if (label.length !in 2..30 || label.any { it.isDigit() } || PRIVATE.containsMatchIn(label)) return
        val old = try {
            JSONArray(prefs(context).getString(DEAD, "[]")).let { a -> (0 until a.length()).map { a.getString(it) } }
        } catch (_: Exception) {
            emptyList()
        }
        prefs(context).edit().putString(DEAD, JSONArray((listOf("$app|$label") + old).distinct().take(30)).toString()).apply()
    }

    fun all(context: Context): List<SavedRoute> = readAll(context)

    fun forget(context: Context, goal: String) {
        writeAll(context, readAll(context).filterNot { similarity(goal, it.goal) >= MATCH_THRESHOLD })
    }

    fun count(context: Context): Int = readAll(context).size

    fun clear(context: Context) = prefs(context).edit().remove(KEY).remove(DEAD).apply()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readAll(context: Context): List<SavedRoute> = readStored(context).filter { isMethod(it.steps) }

    private fun readStored(context: Context): List<SavedRoute> = try {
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
                uses = o.optInt("uses", 1),
                millis = o.optLong("ms", 0L),
                failures = o.optInt("failures", 0)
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
            arr.put(JSONObject().put("goal", r.goal).put("steps", steps).put("uses", r.uses).put("ms", r.millis).put("failures", r.failures))
        }
        prefs(context).edit().putString(KEY, arr.toString()).apply()
    }
}
