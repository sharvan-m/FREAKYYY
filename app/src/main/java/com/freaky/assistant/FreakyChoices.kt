package com.freaky.assistant

import java.util.Locale

/** What happens when the user picks a [FreakyChoice]. */
sealed class FreakyChoiceAction {
    /** Execute this command. It is already marked confirmed, so it will not ask again. */
    data class Run(val command: FreakyCommand) : FreakyChoiceAction()
    data class LaunchApp(val app: FreakyApp) : FreakyChoiceAction()
    data object Cancel : FreakyChoiceAction()

    /** Answers a question asked in the middle of a running task (e.g. "send it?"). */
    data class Resolve(val answer: kotlinx.coroutines.CompletableDeferred<Boolean>, val value: Boolean) : FreakyChoiceAction()
}

enum class FreakyChoiceStyle { PRIMARY, NEUTRAL, DANGER }

data class FreakyChoice(
    val label: String,
    val detail: String = "",
    val action: FreakyChoiceAction,
    val style: FreakyChoiceStyle = FreakyChoiceStyle.NEUTRAL,
    /** Extra words that also select this choice by voice (e.g. a contact's surname). */
    val voiceAliases: List<String> = emptyList()
) {
    /** True for the "No" / "Don't send" option. */
    val isNo: Boolean
        get() = action is FreakyChoiceAction.Cancel || (action as? FreakyChoiceAction.Resolve)?.value == false
}

/**
 * A question Freaky has asked and is waiting on. Answerable by tapping a button or by voice:
 * after asking, Freaky re-opens the mic so the user can just say "yes", "the second one" or a name.
 */
data class FreakyPendingChoice(
    val question: String,
    val choices: List<FreakyChoice>,
    val isConfirmation: Boolean
) {
    /** The running task is paused on this answer, so it must never be dropped without one. */
    val holdsTask: Boolean get() = choices.any { it.action is FreakyChoiceAction.Resolve }

    /** Declines a mid-task question so the paused task can finish. */
    fun decline() = choices.forEach { (it.action as? FreakyChoiceAction.Resolve)?.answer?.complete(false) }

    companion object {
        fun confirm(question: String, command: FreakyCommand, yesLabel: String = "Yes", danger: Boolean = false) =
            FreakyPendingChoice(
                question = question,
                isConfirmation = true,
                choices = listOf(
                    FreakyChoice(
                        label = yesLabel,
                        action = FreakyChoiceAction.Run(command.copy(confirmed = true)),
                        style = if (danger) FreakyChoiceStyle.DANGER else FreakyChoiceStyle.PRIMARY
                    ),
                    FreakyChoice(label = "No", action = FreakyChoiceAction.Cancel)
                )
            )
    }
}

/** Decides which actions are sensitive enough that Freaky must ask before doing them. */
object FreakySafety {

    // Only truly sensitive things ask first. Opening, playing, viewing and searching never do,
    // and sending a message is confirmed at the moment of sending (the agent pauses before Send).
    private val riskyGoalWords = Regex(
        """\b(delete|remove|erase|wipe|uninstall|pay|payment|transfer|upi|buy|purchase|order|checkout|""" +
            """subscribe|unsubscribe|log\s*out|logout|sign\s*out|unfollow|block\s+\w+|report\s+(?:this|that|the|his|her)\s+(?:account|user|profile|post|page|chat)|reset|factory|format|""" +
            """post|publish|upload|story)\b""",
        RegexOption.IGNORE_CASE
    )

    /** Returns the question to ask before running [command], or null when it is safe to run directly. */
    fun confirmationFor(command: FreakyCommand): FreakyPendingChoice? {
        if (command.confirmed) return null
        return when (command.type) {
            FreakyCommandType.REPLY_NOTIFICATION -> {
                val who = command.target.ifBlank { "the latest message" }
                FreakyPendingChoice.confirm(
                    question = "Send \"${command.message}\" as a reply to $who?",
                    command = command,
                    yesLabel = "Send"
                )
            }
            FreakyCommandType.UI_TASK, FreakyCommandType.OFFSCREEN_TASK -> {
                val goal = command.message.ifBlank { command.reply }
                if (riskyGoalWords.containsMatchIn(goal)) {
                    FreakyPendingChoice.confirm(
                        question = "This will ${goal.trim().trimEnd('.').replaceFirstChar { it.lowercase(Locale.ROOT) }}. Should I go ahead?",
                        command = command,
                        yesLabel = "Go ahead",
                        danger = Regex("""\b(delete|remove|erase|wipe|uninstall|pay|transfer|reset|factory|format|buy|purchase)\b""", RegexOption.IGNORE_CASE)
                            .containsMatchIn(goal)
                    )
                } else {
                    null
                }
            }
            FreakyCommandType.DEVICE_TOGGLE ->
                if (command.target == "airplane_mode" && command.enabled) {
                    FreakyPendingChoice.confirm(
                        question = "Airplane mode will cut calls, mobile data and Wi-Fi. Turn it on?",
                        command = command,
                        yesLabel = "Turn on"
                    )
                } else {
                    null
                }
            else -> null
        }
    }
}

/** Maps a spoken (or typed) answer onto one of the pending choices. */
object FreakyChoiceResolver {

    /** Clear agreement; counts at the start or end of a longer answer ("yes, send it to him"). */
    private val yesWords = setOf(
        "yes", "yeah", "yep", "yup", "ya", "yah", "yea", "yess", "sure", "ok", "okay", "correct", "confirm",
        "do it", "go ahead", "proceed", "please do", "of course", "definitely", "affirmative", "alright",
        // Tanglish / Hindi
        "haan", "ha", "aama", "aamam", "seri", "sari", "ok pannu",
        "ஆமா", "ஆம்", "சரி"
    )
    /**
     * Words that agree only when they are the whole answer. "send" means yes, but
     * "send hi to Ravi" or "open YouTube" is a new request, not permission.
     */
    private val yesWhenAlone = setOf(
        "send", "send it", "send that", "send now", "call", "call him", "call her", "open", "open it", "turn on",
        "turn it on", "go", "go on", "continue", "carry on", "do that", "s", "right", "fine", "please",
        "podu", "pannu", "anuppu", "send pannu", "delete", "delete it",
        "அனுப்பு", "பண்ணு"
    )
    private val noWords = setOf(
        "no", "nope", "nah", "cancel", "stop", "don't", "dont", "do not", "not", "never", "never mind", "nevermind",
        "not now", "leave it", "skip", "abort", "wait",
        "illa", "venda", "vendam", "vena", "nahi", "mat", "anuppa venda",
        "இல்ல", "இல்லை", "வேண்டாம்", "வேணாம்"
    )
    private val softYes = setOf("ok", "okay", "alright", "sure")
    // "second" is unambiguous; a bare "one"/"2" only counts as the whole answer or after "number".
    private val ordinalWords = listOf(
        listOf("first", "1st", "top"),
        listOf("second", "2nd"),
        listOf("third", "3rd"),
        listOf("fourth", "4th"),
        listOf("fifth", "5th")
    )
    private val cardinalWords = listOf(
        listOf("one", "1"),
        listOf("two", "2"),
        listOf("three", "3"),
        listOf("four", "4"),
        listOf("five", "5")
    )

    fun normalize(raw: String): String =
        raw.lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}\s']"""), " ")
            .replace(Regex("""\b(please|the|one|that|this|person|contact|option|i mean|i said|it's|its|it is)\b"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    /** Returns the chosen option, or null if the answer did not clearly pick one. */
    fun resolve(answer: String, pending: FreakyPendingChoice): FreakyChoice? {
        val raw = answer.lowercase(Locale.ROOT).replace(Regex("""[.!?,]+"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (raw.isBlank()) return null
        val cancel = pending.choices.firstOrNull { it.isNo }

        if (noWords.any { raw == it || raw.startsWith("$it ") } && !raw.startsWith("no problem")) return cancel

        if (pending.isConfirmation) {
            // A "no" anywhere wins: "I don't want to send it" must never count as "send it".
            val padded = " ${raw.replace('\u2019', '\'').replace("no problem", " ")} "
            if (noWords.any { padded.contains(" $it ") }) return cancel
            val soft = softYes.firstOrNull { raw.startsWith("$it ") }
            if (soft != null) {
                // "ok open YouTube" moves on to something else; it doesn't approve the question.
                val rest = raw.removePrefix(soft).trim()
                if (rest !in yesWhenAlone && FreakyCommandHandler.detectCommand(rest).type != FreakyCommandType.UNKNOWN) return null
            }
            if (raw in yesWhenAlone || raw.removeSuffix(" please").removePrefix("please ") in yesWhenAlone ||
                yesWords.any { raw == it || raw.startsWith("$it ") || raw.endsWith(" $it") }
            ) {
                return pending.choices.firstOrNull { !it.isNo }
            }
            return null
        }

        val options = pending.choices.filter { it.action !is FreakyChoiceAction.Cancel }

        // "the second one", "number 2", "last one"
        val tokens = raw.split(' ').toSet()
        if ("last" in tokens && options.isNotEmpty()) return options.last()
        val nameMatch = labelScore(raw, options).second
        if (nameMatch == null) {
            ordinalWords.forEachIndexed { index, words ->
                if (index < options.size && words.any { it in tokens }) return options[index]
            }
            val bare = raw.removePrefix("number ").removePrefix("option ").removeSuffix(" one").trim()
            cardinalWords.forEachIndexed { index, words ->
                if (index < options.size && (bare in words || words.any { raw == "number $it" || raw == "option $it" })) {
                    return options[index]
                }
            }
        }

        val (score, best) = labelScore(raw, options)
        if (best != null && score > 0) return best

        // A lone "yes" while choosing between several people means the first suggestion.
        if (options.size == 1 && yesWords.contains(raw)) return options.first()
        return null
    }

    /** Scores each option by how many of its name words appear in the answer; returns a unique winner. */
    private fun labelScore(raw: String, options: List<FreakyChoice>): Pair<Int, FreakyChoice?> {
        val answerWords = normalize(raw).split(' ').filter { it.length >= 2 }.toSet()
        if (answerWords.isEmpty()) return 0 to null
        val scored = options.map { option ->
            val words = (listOf(option.label, option.detail) + option.voiceAliases)
                .flatMap { normalize(it).split(' ') }
                .filter { it.length >= 2 }
                .toSet()
            val exact = words.count { it in answerWords }
            val partial = words.count { w -> answerWords.any { a -> a.length >= 3 && (w.startsWith(a) || a.startsWith(w)) } }
            option to (exact * 3 + partial)
        }.sortedByDescending { it.second }
        val top = scored.firstOrNull() ?: return 0 to null
        if (top.second == 0) return 0 to null
        val runnerUp = scored.getOrNull(1)?.second ?: -1
        return if (top.second > runnerUp) top.second to top.first else 0 to null
    }
}
