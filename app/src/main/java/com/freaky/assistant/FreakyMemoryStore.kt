package com.freaky.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class FreakyFact(
    val key: String,
    val value: String,
    val savedAt: Long = System.currentTimeMillis()
)

data class FreakyProcedure(
    val topic: String,
    val instruction: String,
    val savedAt: Long = System.currentTimeMillis()
)

/**
 * Long-term facts the user has taught Freaky ("my name is Robinson").
 * Kept across app restarts and injected into every Gemini request so Freaky
 * answers from what it was told rather than guessing.
 */
class FreakyMemoryStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("freaky_memory", Context.MODE_PRIVATE)

    fun remember(key: String, value: String) {
        val normalizedKey = key.trim().lowercase()
        val cleanValue = value.trim()
        if (normalizedKey.isBlank() || cleanValue.isBlank()) return

        val facts = allFacts().filterNot { it.key == normalizedKey }.toMutableList()
        facts.add(FreakyFact(normalizedKey, cleanValue))
        persist(facts.takeLast(MAX_FACTS))
    }

    fun recall(key: String): String? {
        val normalizedKey = key.trim().lowercase()
        return allFacts().firstOrNull { it.key == normalizedKey }?.value
    }

    fun forget(key: String): Boolean {
        val normalizedKey = key.trim().lowercase()
        val facts = allFacts()
        val remaining = facts.filterNot { it.key == normalizedKey }
        if (remaining.size == facts.size) return false
        persist(remaining)
        return true
    }

    fun clearAll() = prefs.edit().remove(KEY_FACTS).remove(KEY_PROCEDURES).apply()

    fun rememberProcedure(topic: String, instruction: String) {
        val cleanTopic = topic.trim().lowercase().ifBlank { "general" }
        val cleanInstruction = instruction.trim()
        if (cleanInstruction.isBlank()) return

        val existing = allProcedures().filterNot {
            it.topic == cleanTopic && it.instruction.equals(cleanInstruction, ignoreCase = true)
        }.toMutableList()
        existing.add(FreakyProcedure(cleanTopic, cleanInstruction))
        persistProcedures(existing.takeLast(MAX_PROCEDURES))
    }

    fun allProcedures(): List<FreakyProcedure> {
        val raw = prefs.getString(KEY_PROCEDURES, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val topic = obj.optString("topic").trim()
                    val instruction = obj.optString("instruction").trim()
                    if (topic.isNotBlank() && instruction.isNotBlank()) {
                        add(FreakyProcedure(topic, instruction, obj.optLong("savedAt")))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun asProcedurePromptBlock(): String {
        val procedures = allProcedures()
        if (procedures.isEmpty()) return ""
        return buildString {
            appendLine("Learned workflows taught by the user (FOLLOW THESE STRICTLY when executing UI tasks):")
            procedures.forEach { appendLine("- [${it.topic}]: ${it.instruction}") }
        }.trim()
    }

    fun allFacts(): List<FreakyFact> {
        val raw = prefs.getString(KEY_FACTS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val key = obj.optString("key").trim()
                    val value = obj.optString("value").trim()
                    if (key.isNotBlank() && value.isNotBlank()) {
                        add(FreakyFact(key, value, obj.optLong("savedAt")))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Lines appended to the system prompt so the model answers from these. */
    fun asPromptBlock(): String {
        val facts = allFacts()
        val procedures = allProcedures()
        if (facts.isEmpty() && procedures.isEmpty()) return ""
        return buildString {
            if (facts.isNotEmpty()) {
                appendLine("Known facts about this user (treat as authoritative):")
                facts.forEach { appendLine("- ${it.key}: ${it.value}") }
            }
            if (procedures.isNotEmpty()) {
                if (facts.isNotEmpty()) appendLine()
                appendLine("Learned app workflows taught by the user:")
                procedures.forEach { appendLine("- [${it.topic}]: ${it.instruction}") }
            }
        }.trim()
    }

    private fun persistProcedures(procedures: List<FreakyProcedure>) {
        val array = JSONArray()
        procedures.forEach {
            array.put(
                JSONObject()
                    .put("topic", it.topic)
                    .put("instruction", it.instruction)
                    .put("savedAt", it.savedAt)
            )
        }
        prefs.edit().putString(KEY_PROCEDURES, array.toString()).apply()
    }

    private fun persist(facts: List<FreakyFact>) {
        val array = JSONArray()
        facts.forEach {
            array.put(
                JSONObject()
                    .put("key", it.key)
                    .put("value", it.value)
                    .put("savedAt", it.savedAt)
            )
        }
        prefs.edit().putString(KEY_FACTS, array.toString()).apply()
    }

    private companion object {
        const val KEY_FACTS = "user_facts"
        const val KEY_PROCEDURES = "user_procedures"
        const val MAX_FACTS = 200
        const val MAX_PROCEDURES = 100
    }
}
