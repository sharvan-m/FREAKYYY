package com.freaky.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Natural Tamil and Thanglish speech from Google's Gemini speech models, using the same free key as
 * the rest of Freaky. It plays while it is still being made, so it starts quickly. Whenever it can't
 * (no internet, daily limit reached, too slow) the phone's own voice speaks instead.
 */
object FreakyAiVoice {

    data class Speaker(val id: String, val label: String, val detail: String)

    val speakers = listOf(
        Speaker("Charon", "Arjun", "Man, calm and deep"),
        Speaker("Puck", "Karthik", "Man, lively"),
        Speaker("Orus", "Vikram", "Man, firm"),
        Speaker("Kore", "Meena", "Woman, clear"),
        Speaker("Aoede", "Nila", "Woman, light and friendly"),
        Speaker("Leda", "Diya", "Woman, young")
    )

    private const val PREFS = "freaky_app_preferences"
    private const val KEY = "voice_tamil_natural"
    private const val RATE = 24_000
    private const val FIRST_SOUND_MS = 5_000L
    private const val CACHE_LIMIT = 24L * 1024 * 1024
    private val models = listOf("gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts")
    private val restUntil = ConcurrentHashMap<String, Long>()

    /** The chosen natural voice, or null when the user picked one of the phone's voices. */
    fun chosen(context: Context): Speaker? {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, speakers.first().id)
        return speakers.firstOrNull { it.id == id }
    }

    fun choose(context: Context, speaker: Speaker?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, speaker?.id.orEmpty()).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Kept across restarts, so a spent model isn't asked again before its limit comes back.
    private fun remember(context: Context, model: String, key: String, until: Long) =
        prefs(context).edit().putLong("voice_rest_$model${key.hashCode()}", until).apply()

    private fun usedUpUntil(context: Context, model: String, key: String): Long =
        prefs(context).getLong("voice_rest_$model${key.hashCode()}", 0L)

    /** True when today's free natural speech is spent on every model. */
    fun isUsedUp(context: Context): Boolean {
        val key = FreakyPreferenceManager(context).getGeminiApiKey()
        return key.isNotBlank() && models.all { usedUpUntil(context, it, key) > System.currentTimeMillis() }
    }

    /** Said once per day, so a suddenly different voice doesn't look like a fault. */
    fun newLimitNotice(context: Context): String? {
        if (!isUsedUp(context) || prefs(context).getLong("voice_limit_told", 0L) == FreakyLimits.nextReset()) return null
        prefs(context).edit().putLong("voice_limit_told", FreakyLimits.nextReset()).apply()
        return limitText()
    }

    fun limitText(): String = "Today's free natural voice is used up. Freaky uses the phone's voice until ${FreakyLimits.resetTime()}."

    /** One spoken line. [cancel] silences it at once. */
    class Playback {
        @Volatile internal var cancelled = false
        @Volatile internal var connection: HttpURLConnection? = null
        @Volatile internal var track: AudioTrack? = null
        fun cancel() {
            cancelled = true
            runCatching { track?.pause(); track?.flush() }
            Thread { runCatching { connection?.disconnect() } }.start()
        }
    }

    private val END = ByteArray(0)

    /**
     * Speaks [text]; blocks until done, so call it from a background thread. Returns false when no
     * sound was made, and the phone's own voice should take over.
     */
    fun speak(context: Context, text: String, speaker: Speaker, playback: Playback, onStart: () -> Unit): Boolean {
        val key = FreakyPreferenceManager(context).getGeminiApiKey()
        val file = File(File(context.cacheDir, "voice").apply { mkdirs() }, hash("2|${speaker.id}|$text") + ".pcm")
        if (file.length() > 0) {
            file.setLastModified(System.currentTimeMillis())
            val queue = LinkedBlockingQueue<ByteArray>()
            queue.put(file.readBytes()); queue.put(END)
            return play(queue, playback, onStart)
        }
        if (key.isBlank()) return false
        for (model in models) {
            if (playback.cancelled) return true
            if (maxOf(restUntil[model + key.hashCode()] ?: 0L, usedUpUntil(context, model, key)) > System.currentTimeMillis()) continue
            val queue = LinkedBlockingQueue<ByteArray>()
            Thread {
                val whole = ByteArrayOutputStream()
                val ok = stream(context, model, key, text, speaker, playback) { whole.write(it); queue.put(it) }
                queue.put(END)
                if (ok && !playback.cancelled && whole.size() > 0) runCatching {
                    val part = File(file.path + ".part")
                    part.writeBytes(whole.toByteArray())
                    part.renameTo(file)
                    trim(file.parentFile)
                }
            }.start()
            if (play(queue, playback, onStart)) return true
        }
        return playback.cancelled
    }

    private fun play(queue: LinkedBlockingQueue<ByteArray>, playback: Playback, onStart: () -> Unit): Boolean {
        val first = queue.poll(FIRST_SOUND_MS, TimeUnit.MILLISECONDS)
        if (first == null || first === END) {
            runCatching { playback.connection?.disconnect() }
            return playback.cancelled
        }
        if (playback.cancelled) return true
        val format = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val minimum = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(format).setBufferSizeInBytes(maxOf(minimum, RATE / 2)).setTransferMode(AudioTrack.MODE_STREAM).build()
        playback.track = track
        var frames = 0
        try {
            onStart()
            track.play()
            var chunk: ByteArray? = first
            while (chunk != null && chunk !== END && !playback.cancelled) {
                var at = 0
                while (at < chunk.size && !playback.cancelled) {
                    val n = track.write(chunk, at, minOf(4_800, chunk.size - at))
                    if (n <= 0) break
                    at += n
                }
                frames += chunk.size / 2
                chunk = queue.poll(8, TimeUnit.SECONDS)
            }
            if (!playback.cancelled) {
                track.stop() // plays what is still in its buffer
                val until = System.currentTimeMillis() + 3_000L
                while (!playback.cancelled && track.playbackHeadPosition < frames && System.currentTimeMillis() < until) Thread.sleep(25)
            }
        } catch (_: Exception) {
        } finally {
            playback.track = null
            runCatching { track.release() }
        }
        return true
    }

    private fun stream(context: Context, model: String, key: String, text: String, speaker: Speaker, playback: Playback, onAudio: (ByteArray) -> Unit): Boolean {
        val started = System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        var odd: Byte? = null
        var got = 0
        // The service sometimes sends only a blip. Nothing is played until there is real speech.
        val held = ByteArrayOutputStream()
        var playing = false
        return try {
            conn = (URL("https://generativelanguage.googleapis.com/v1beta/interactions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("x-goog-api-key", key)
            }
            playback.connection = conn
            conn.outputStream.use { it.write(request(model, text, speaker).toByteArray()) }
            val status = conn.responseCode
            if (status != 200) {
                // Spent free quota comes back later; a missing model does not come back soon.
                val why = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().replace(Regex("\\s+"), " ").take(260)
                val now = System.currentTimeMillis()
                val until = when {
                    status == 429 && FreakyLimits.isDaily(why) -> FreakyLimits.nextReset(now).also { remember(context, model, key, it) }
                    status == 429 -> now + 60_000L
                    status == 404 -> now + 6 * 3_600_000L
                    else -> now + 30_000L
                }
                restUntil[model + key.hashCode()] = until
                android.util.Log.d("FreakyVoice", "natural $model status=$status $why")
                return false
            }
            conn.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (playback.cancelled) break
                    var pcm = audioIn(line) ?: continue
                    odd?.let { pcm = byteArrayOf(it) + pcm; odd = null }
                    if (pcm.size % 2 == 1) { odd = pcm.last(); pcm = pcm.copyOf(pcm.size - 1) }
                    if (pcm.isEmpty()) continue
                    if (got == 0) android.util.Log.d("FreakyVoice", "natural $model first sound ${System.currentTimeMillis() - started}ms")
                    got += pcm.size
                    if (playing) onAudio(pcm) else {
                        held.write(pcm)
                        if (held.size() >= RATE) { playing = true; onAudio(held.toByteArray()) } // half a second
                    }
                }
            }
            android.util.Log.d("FreakyVoice", "natural $model done ${System.currentTimeMillis() - started}ms audio=${got / 48}ms")
            if (!playing && isWhole(text, got)) { playing = true; onAudio(held.toByteArray()) }
            playing && isWhole(text, got)
        } catch (e: Exception) {
            if (!playback.cancelled) android.util.Log.d("FreakyVoice", "natural $model failed ${e.javaClass.simpleName}")
            false
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** Even fast speech takes about 35 ms a letter; much less means the sound was cut short. */
    internal fun isWhole(text: String, bytes: Int): Boolean = bytes / 48 >= maxOf(200, text.length * 25)

    internal fun request(model: String, text: String, speaker: Speaker): String = JSONObject()
        .put("model", model)
        .put("input", JSONArray().put(JSONObject().put("type", "user_input").put("content", JSONArray().put(
            JSONObject().put("type", "text").put("text", text).put("annotations", JSONArray().put(
                JSONObject().put("type", "speech_metadata").put("style", "casual, friendly")
            ))
        ))))
        .put("response_format", JSONObject().put("type", "audio"))
        .put("generation_config", JSONObject().put("speech_config", JSONArray().put(JSONObject().put("voice", speaker.id))))
        .put("stream", true)
        .toString()

    /** The sound inside one line of the reply stream, or null for every other kind of line. */
    internal fun audioIn(line: String): ByteArray? {
        if (!line.startsWith("data:") || !line.contains("\"audio\"")) return null
        return try {
            val event = JSONObject(line.removePrefix("data:").trim())
            val delta = event.optJSONObject("delta") ?: return null
            if (delta.optString("type") != "audio") return null
            delta.optString("data").takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.DEFAULT) }
        } catch (_: Exception) {
            null
        }
    }

    private fun hash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    /** Lines Freaky says often stay on the phone; the oldest go first. */
    private fun trim(dir: File?) {
        val files = dir?.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        files.forEach { total += it.length(); if (total > CACHE_LIMIT) it.delete() }
    }
}
