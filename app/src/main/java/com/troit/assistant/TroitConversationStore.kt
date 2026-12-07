package com.troit.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class TroitConversation(
    val id: Long,
    val title: String,
    val updatedAt: Long,
    val messages: List<TroitChatMessage>
)

/**
 * Named chat threads persisted to disk, so past conversations survive app
 * restarts and can be reopened from the history screen.
 */
class TroitConversationStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "conversations.json")

    fun listConversations(): List<TroitConversation> =
        readAll().sortedByDescending { it.updatedAt }

    fun load(id: Long): TroitConversation? = readAll().firstOrNull { it.id == id }

    fun save(id: Long, messages: List<TroitChatMessage>, existingTitle: String = ""): TroitConversation? {
        val keep = messages.filter { it.text.isNotBlank() }
        if (keep.isEmpty()) return null

        val title = existingTitle.ifBlank { titleFor(keep) }
        val conversation = TroitConversation(
            id = id,
            title = title,
            updatedAt = System.currentTimeMillis(),
            messages = keep
        )
        val others = readAll().filterNot { it.id == id }
        writeAll((others + conversation).sortedByDescending { it.updatedAt }.take(MAX_CONVERSATIONS))
        return conversation
    }

    fun rename(id: Long, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isBlank()) return
        writeAll(readAll().map { if (it.id == id) it.copy(title = clean) else it })
    }

    fun delete(id: Long) = writeAll(readAll().filterNot { it.id == id })

    private fun titleFor(messages: List<TroitChatMessage>) =
        TroitConversationTitles.titleFor(messages)

    private fun readAll(): List<TroitConversation> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val msgArray = obj.optJSONArray("messages") ?: JSONArray()
                    val msgs = buildList {
                        for (m in 0 until msgArray.length()) {
                            val mo = msgArray.optJSONObject(m) ?: continue
                            add(
                                TroitChatMessage(
                                    id = mo.optLong("id", m.toLong() + 1),
                                    isUser = mo.optBoolean("isUser"),
                                    text = mo.optString("text"),
                                    isError = mo.optBoolean("isError")
                                )
                            )
                        }
                    }
                    if (msgs.isNotEmpty()) {
                        add(
                            TroitConversation(
                                id = obj.optLong("id"),
                                title = obj.optString("title").ifBlank { "New chat" },
                                updatedAt = obj.optLong("updatedAt"),
                                messages = msgs
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeAll(conversations: List<TroitConversation>) {
        try {
            val array = JSONArray()
            conversations.forEach { convo ->
                val msgArray = JSONArray()
                convo.messages.forEach { m ->
                    msgArray.put(
                        JSONObject()
                            .put("id", m.id)
                            .put("isUser", m.isUser)
                            .put("text", m.text)
                            .put("isError", m.isError)
                    )
                }
                array.put(
                    JSONObject()
                        .put("id", convo.id)
                        .put("title", convo.title)
                        .put("updatedAt", convo.updatedAt)
                        .put("messages", msgArray)
                )
            }
            file.writeText(array.toString())
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val MAX_CONVERSATIONS = 100
    }
}

/** Names a thread from its first user message, the way ChatGPT does. */
object TroitConversationTitles {

    private const val TITLE_MAX = 42

    fun titleFor(messages: List<TroitChatMessage>): String {
        val first = messages.firstOrNull { it.isUser }?.text?.trim().orEmpty()
        if (first.isBlank()) return "New chat"
        val oneLine = first.replace(Regex("\\s+"), " ")
        if (oneLine.length <= TITLE_MAX) {
            return oneLine.replaceFirstChar { it.uppercase() }
        }
        val clipped = oneLine.take(TITLE_MAX)
        return clipped.substringBeforeLast(' ', clipped)
            .trimEnd(',', '.', ' ')
            .replaceFirstChar { it.uppercase() } + "…"
    }
}
