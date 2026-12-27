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
class FreakyConversationStore internal constructor(private val dir: File) {

    constructor(context: Context) : this(context.applicationContext.filesDir)

    private val file = File(dir, "conversations.json")
    /** The chats as they were one save earlier, used if the main file is ever damaged. */
    private val previous = File(dir, "conversations.prev.json")

    /** Pinned chats first, then newest first. */
    fun listConversations(): List<FreakyConversation> =
        readAll().sortedWith(compareByDescending<FreakyConversation> { it.pinned }.thenByDescending { it.updatedAt })

    fun load(id: Long): FreakyConversation? = readAll().firstOrNull { it.id == id }

    fun save(
        id: Long,
        messages: List<FreakyChatMessage>,
        existingTitle: String = "",
        forceAutoTitle: Boolean = false
    ): FreakyConversation? = synchronized(LOCK) {
        val keep = messages.filter { it.text.isNotBlank() }
        if (keep.isEmpty()) return@synchronized null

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
        conversation
    }

    fun rename(id: Long, newTitle: String, byUser: Boolean = false) {
        val clean = newTitle.trim()
        if (clean.isBlank()) return
        synchronized(LOCK) { writeAll(readAll().map {
            when {
                it.id != id -> it
                byUser -> it.copy(title = clean, userTitled = true)
                it.userTitled -> it // never overwrite a name the user chose
                else -> it.copy(title = clean)
            }
        }) }
    }

    fun setPinned(id: Long, pinned: Boolean) = synchronized(LOCK) {
        writeAll(readAll().map { if (it.id == id) it.copy(pinned = pinned) else it })
    }

    fun delete(id: Long) = synchronized(LOCK) {
        val (gone, kept) = readAll().partition { it.id == id }
        writeAll(kept)
        val stillUsed = kept.flatMap { c -> c.messages.map { it.imageUri } }.toSet()
        gone.flatMap { c -> c.messages.map { it.imageUri } }.filter { it.isNotBlank() && it !in stillUsed }
            .forEach { File(File(dir, PICTURES), it.substringAfterLast('/')).delete() }
        // A deleted chat must not live on in the safety copy.
        try {
            if (previous.exists()) file.copyTo(previous, overwrite = true)
        } catch (_: Exception) {
            previous.delete()
        }
        Unit
    }

    /** Where pictures sent in chats are kept, so they still show after a restart. */
    fun pictureFile(): File = File(File(dir, PICTURES).apply { mkdirs() }, "${System.currentTimeMillis()}.jpg")

    private fun titleFor(messages: List<FreakyChatMessage>) =
        FreakyConversationTitles.titleFor(messages)

    /**
     * Damaged chats are never treated as "no chats": the broken file is set aside, not overwritten,
     * and the copy from one save earlier is used.
     */
    private fun readAll(): List<FreakyConversation> = synchronized(LOCK) {
        if (file.exists()) {
            parse(file)?.let { return@synchronized it }
            val aside = File(dir, "conversations.broken-${System.currentTimeMillis()}.json")
            if (!file.renameTo(aside)) file.copyTo(aside, overwrite = true)
        }
        if (previous.exists()) parse(previous).orEmpty() else emptyList()
    }

    private fun parse(source: File): List<FreakyConversation>? {
        return try {
            val array = JSONArray(source.readText())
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
            null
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
            // Written beside the real file and swapped in whole, so being killed halfway loses nothing.
            val fresh = File(dir, "conversations.new.json")
            java.io.FileOutputStream(fresh).use { out ->
                out.write(array.toString().toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (file.exists()) file.copyTo(previous, overwrite = true)
            java.nio.file.Files.move(
                fresh.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
            removeUnusedPictures(conversations)
        } catch (_: Exception) {
        }
    }

    private fun removeUnusedPictures(conversations: List<FreakyConversation>) {
        val kept = conversations.flatMap { c -> c.messages.map { it.imageUri.substringAfterLast('/') } }.toSet()
        val dayAgo = System.currentTimeMillis() - 24 * 60 * 60_000L
        File(dir, PICTURES).listFiles()?.forEach { if (it.name !in kept && it.lastModified() < dayAgo) it.delete() }
    }

    private companion object {
        const val MAX_CONVERSATIONS = 300
        const val PICTURES = "pictures"
        /** The app, the overlay and background titles all save here; one at a time. */
        val LOCK = Any()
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
