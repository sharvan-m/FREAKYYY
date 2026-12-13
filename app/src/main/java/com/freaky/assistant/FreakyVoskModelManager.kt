package com.freaky.assistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Manages the offline ~36MB Vosk English-India small acoustic model used for
 * silent "Hey Freaky" hotword spotting (zero Google SpeechRecognizer chimes).
 */
object FreakyVoskModelManager {

    private const val MODEL_DIR_NAME = "vosk-model-small-en-in-0.4"
    private const val MODEL_URL =
        "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"

    fun modelDirectory(context: Context): File =
        File(context.applicationContext.filesDir, MODEL_DIR_NAME)

    fun isModelReady(context: Context): Boolean {
        val dir = modelDirectory(context)
        return dir.isDirectory &&
            File(dir, "conf/model.conf").isFile &&
            File(dir, "am/final.mdl").isFile
    }

    suspend fun ensureModelReady(
        context: Context,
        onProgress: (Int) -> Unit = {}
    ): File? = withContext(Dispatchers.IO) {
        val targetDir = modelDirectory(context)
        if (isModelReady(context)) {
            onProgress(100)
            return@withContext targetDir
        }

        val appFiles = context.applicationContext.filesDir
        val zipFile = File(appFiles, "$MODEL_DIR_NAME.zip.tmp")
        var conn: HttpURLConnection? = null
        try {
            val url = URL(MODEL_URL)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "FreakyAssistant/1.0")
            }
            if (conn.responseCode !in 200..299) return@withContext null
            val totalBytes = conn.contentLengthLong.coerceAtLeast(1L)

            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(zipFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastPct = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val pct = ((downloaded * 85L) / totalBytes).toInt().coerceIn(0, 85)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }

            targetDir.deleteRecursively()
            ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
                val buffer = ByteArray(16 * 1024)
                val canonicalRoot = appFiles.canonicalPath + File.separator
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val outFile = File(appFiles, entry.name)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                        throw SecurityException("Invalid zip entry path")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val count = zis.read(buffer)
                                if (count <= 0) break
                                fos.write(buffer, 0, count)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
            onProgress(100)
            if (isModelReady(context)) targetDir else null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
            zipFile.delete()
        }
    }
}
