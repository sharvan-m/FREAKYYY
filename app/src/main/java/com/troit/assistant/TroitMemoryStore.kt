package com.troit.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class TroitFact(
    val key: String,
    val value: String,
    val savedAt: Long = System.currentTimeMillis()
)

/**
 * Long-term facts the user has taught Troit ("my name is Robinson").
 * Kept across app restarts and injected into every Gemini request so Troit
 * answers from what it was told rather than guessing.
 */
class TroitMemoryStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("troit_memory", Context.MODE_PRIVATE)

    fun remember(key: String, value: String) {
        val normalizedKey = key.trim().lowercase()
        val cleanValue = value.trim()
        if (normalizedKey.isBlank() || cleanValue.isBlank()) return

        val facts = allFacts().filterNot { it.key == normalizedKey }.toMutableList()
        facts.add(TroitFact(normalizedKey, cleanValue))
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

    fun clearAll() = prefs.edit().remove(KEY_FACTS).apply()

    fun allFacts(): List<TroitFact> {
        val raw = prefs.getString(KEY_FACTS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val key = obj.optString("key").trim()
                    val value = obj.optString("value").trim()
                    if (key.isNotBlank() && value.isNotBlank()) {
                        add(TroitFact(key, value, obj.optLong("savedAt")))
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
        if (facts.isEmpty()) return ""
        return buildString {
            appendLine("Known facts about this user (treat as authoritative):")
            facts.forEach { appendLine("- ${it.key}: ${it.value}") }
        }.trim()
    }

    private fun persist(facts: List<TroitFact>) {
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
        const val MAX_FACTS = 200
    }
}
