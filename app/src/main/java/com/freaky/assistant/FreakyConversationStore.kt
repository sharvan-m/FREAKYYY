package com.freaky.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class FreakyConversation(
    val id: Long,
    val title: String,
    val updatedAt: Long,
    val messages: List<FreakyChatMessage>,
    val pinned: Boolean = false,
    /** True once the user renamed it, so automatic AI titles leave it alone. */
    val userTitled: Boolean = false
)

/**
 * Named chat threads persisted to disk, so past conversations survive app
 * restarts and can be reopened from the history screen.
 */
class FreakyConversationStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "conversations.json")

    /** Pinned chats first, then newest first. */
    fun listConversations(): List<FreakyConversation> =
        readAll().sortedWith(compareByDescending<FreakyConversation> { it.pinned }.thenByDescending { it.updatedAt })

    fun load(id: Long): FreakyConversation? = readAll().firstOrNull { it.id == id }

    fun save(
        id: Long,
        messages: List<FreakyChatMessage>,
        existingTitle: String = "",
        forceAutoTitle: Boolean = false
    ): FreakyConversation? {
        val keep = messages.filter { it.text.isNotBlank() }
        if (keep.isEmpty()) return null

        val computed = titleFor(keep)
        val title = if (forceAutoTitle || existingTitle.isBlank()) computed else existingTitle
        val all = readAll()
        val previous = all.firstOrNull { it.id == id }
        val conversation = FreakyConversation(
            id = id,
            title = if (previous?.userTitled == true) previous.title else title,
            updatedAt = System.currentTimeMillis(),
            messages = keep,
            pinned = previous?.pinned == true,
            userTitled = previous?.userTitled == true
        )
        val others = all.filterNot { it.id == id }
        writeAll(
            (others + conversation)
                .sortedWith(compareByDescending<FreakyConversation> { it.pinned }.thenByDescending { it.updatedAt })
                .take(MAX_CONVERSATIONS)
        )
        return conversation
    }

    fun rename(id: Long, newTitle: String, byUser: Boolean = false) {
        val clean = newTitle.trim()
        if (clean.isBlank()) return
        writeAll(readAll().map {
            when {
                it.id != id -> it
                byUser -> it.copy(title = clean, userTitled = true)
                it.userTitled -> it // never overwrite a name the user chose
                else -> it.copy(title = clean)
            }
        })
    }

    fun setPinned(id: Long, pinned: Boolean) =
        writeAll(readAll().map { if (it.id == id) it.copy(pinned = pinned) else it })

    fun delete(id: Long) = writeAll(readAll().filterNot { it.id == id })

    private fun titleFor(messages: List<FreakyChatMessage>) =
        FreakyConversationTitles.titleFor(messages)

    private fun readAll(): List<FreakyConversation> {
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
                                FreakyChatMessage(
                                    id = mo.optLong("id", m.toLong() + 1),
                                    isUser = mo.optBoolean("isUser"),
                                    text = mo.optString("text"),
                                    isError = mo.optBoolean("isError"),
                                    imageUri = mo.optString("image")
                                )
                            )
                        }
                    }
                    if (msgs.isNotEmpty()) {
                        add(
                            FreakyConversation(
                                id = obj.optLong("id"),
                                title = obj.optString("title").ifBlank { "New chat" },
                                updatedAt = obj.optLong("updatedAt"),
                                messages = msgs,
                                pinned = obj.optBoolean("pinned"),
                                userTitled = obj.optBoolean("userTitled")
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeAll(conversations: List<FreakyConversation>) {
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
                            .apply { if (m.imageUri.isNotBlank()) put("image", m.imageUri) }
                    )
                }
                array.put(
                    JSONObject()
                        .put("id", convo.id)
                        .put("title", convo.title)
                        .put("updatedAt", convo.updatedAt)
                        .put("messages", msgArray)
                        .put("pinned", convo.pinned)
                        .put("userTitled", convo.userTitled)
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

/** Names a thread by summarizing topics across the whole conversation. */
object FreakyConversationTitles {

    private const val TITLE_MAX = 46

    fun titleFor(messages: List<FreakyChatMessage>): String {
        val userPrompts = messages
            .filter { it.isUser && it.text.isNotBlank() }
            .map { it.text.replace(Regex("\\s+"), " ").trim() }
        if (userPrompts.isEmpty()) return "New chat"
        if (userPrompts.size == 1) {
            return clip(userPrompts.first())
        }
        val topics = userPrompts
            .map { extractTopic(it) }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
        if (topics.isEmpty()) return clip(userPrompts.first())
        val combined = topics.take(3).joinToString(" · ")
        return clip(combined)
    }

    private fun extractTopic(prompt: String): String {
        val clean = prompt
            .replace(Regex("""^(?:hey|hi|ok|please)\s+freaky[, ]*""", RegexOption.IGNORE_CASE), "")
            .trim(' ', '.', '?', '!')
        val words = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        return words.take(3).joinToString(" ")
    }

    private fun clip(text: String): String {
        val oneLine = text.replace(Regex("\\s+"), " ").trim()
        if (oneLine.length <= TITLE_MAX) {
            return oneLine.replaceFirstChar { it.uppercase() }
        }
        val clipped = oneLine.take(TITLE_MAX)
        return clipped.substringBeforeLast(' ', clipped)
            .trimEnd(',', '.', ' ', '·')
            .replaceFirstChar { it.uppercase() } + "…"
    }
}
