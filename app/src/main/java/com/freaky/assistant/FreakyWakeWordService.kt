package com.freaky.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Silent offline "Hey Freaky" hotword listener powered by Vosk + AudioRecord.
 * Never calls Google SpeechRecognizer during idle listening, so Android's
 * mic-on / mic-off chimes never loop. Automatically pauses when locked/screen-off
 * and resumes immediately on unlock (ACTION_USER_PRESENT).
 */
class FreakyWakeWordService : Service() {

    companion object {
        private const val CHANNEL_ID = "freaky_wake_word"
        private const val NOTIFICATION_ID = 4107
        private const val ACTION_STOP = "com.freaky.assistant.ACTION_STOP_WAKE_WORD"

        private const val SAMPLE_RATE = 16000
        private const val BUFFER_SAMPLES = 2048

        // Restricted vocabulary grammar including phonetic neighbors of "Freaky" + "[unk]".
        private const val WAKE_GRAMMAR_JSON =
            "[\"hey freaky\", \"hey frisky\", \"hey freak\", \"hey free key\", " +
                "\"hi freaky\", \"hello freaky\", \"ok freaky\", \"okay freaky\", " +
                "\"freaky wake up\", \"wake up freaky\", \"wake up frisky\", " +
                // Everyday phrases that sound close: giving the recogniser these to choose
                // keeps it from bending them into "hey freaky".
                "\"hey friend\", \"hey freddy\", \"hey frank\", \"hey fred\", \"hey for\", \"he\", \"hey\", \"hi\", " +
                "\"okay\", \"hello\", \"very\", \"free\", \"friday\", \"three\", \"every\", \"the freak\", \"[unk]\"]"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isPausedForActiveMic: Boolean = false
            private set

        private val WAKE_REGEX = Regex(
            """\b(?:hey|hi|ok|okay|hello|wake\s+up)\s+(?:freaky|frisky|freak|freakie|free\s?key)\b|\bfreaky\s+wake\s+up\b""",
            RegexOption.IGNORE_CASE
        )

        /** What was said after "Hey Freaky", handed over in memory so no other app can fake it. */
        @Volatile
        private var pendingCommand: String? = null

        fun takeCommand(): String? = pendingCommand?.trim().also { pendingCommand = null }

        /**
         * Since Android 14 a background start may only use the microphone when Freaky is the
         * default assistant. Trying anyway would crash, so wait until the app is opened.
         */
        fun canStartFromBackground(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                android.service.voice.VoiceInteractionService.isActiveService(
                    context, android.content.ComponentName(context, FreakyVoiceInteractionService::class.java)
                )

        fun start(context: Context): Boolean {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            if (!FreakyVoskModelManager.isModelReady(context)) {
                return false
            }
            val intent = Intent(context.applicationContext, FreakyWakeWordService::class.java)
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.applicationContext.startForegroundService(intent)
                } else {
                    context.applicationContext.startService(intent)
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        fun stop(context: Context) {
            try {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, FreakyWakeWordService::class.java)
                )
            } catch (_: Exception) {
            }
        }

        fun setPausedForActiveMic(context: Context, paused: Boolean) {
            isPausedForActiveMic = paused
            if (!isRunning) return
            val intent = Intent(context.applicationContext, FreakyWakeWordService::class.java).apply {
                putExtra("sync_pause", true)
            }
            try {
                context.applicationContext.startService(intent)
            } catch (_: Exception) {
            }
        }

        internal fun extractWakeCommand(transcript: String): Pair<Boolean, String> {
            val match = WAKE_REGEX.find(transcript) ?: return false to ""
            val trailing = transcript.substring(match.range.last + 1)
                .trim(' ', ',', '.', '!', '?')
            val cleanedTrailing = if (trailing.equals("wake up", ignoreCase = true)) "" else trailing
            return true to cleanedTrailing
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val shouldListen = AtomicBoolean(false)
    @Volatile
    private var listenThread: Thread? = null
    /** Loading takes about a second, so the model stays loaded while the wake word is on. */
    private var model: Model? = null
    private val modelLock = Any()
    private var receiverRegistered = false
    private var cooldownUntilMs = 0L

    private val screenUnlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_USER_PRESENT,
                Intent.ACTION_SCREEN_ON -> {
                    if (!isPausedForActiveMic && !isDeviceLocked()) {
                        cooldownUntilMs = 0L
                        startVoskLoop()
                    }
                }
                Intent.ACTION_SCREEN_OFF -> stopVoskLoop()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureNotificationChannel()
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // Android refused the microphone from the background; opening Freaky starts it again.
            android.util.Log.w("FreakyWake", "wake word could not start", e)
            isRunning = false
            stopSelf()
            return
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(
            this,
            screenUnlockReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isRunning) return START_NOT_STICKY
        if (intent?.action == ACTION_STOP) {
            FreakyPreferenceManager(this).setWakeWordEnabled(false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.getBooleanExtra("sync_pause", false) == true) {
            if (isPausedForActiveMic) {
                stopVoskLoop()
            } else if (!isDeviceLocked()) {
                mainHandler.postDelayed({ startVoskLoop() }, 350L)
            }
            return START_STICKY
        }
        if (!FreakyVoskModelManager.isModelReady(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!isPausedForActiveMic && !isDeviceLocked()) {
            startVoskLoop()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        val lastLoop = listenThread
        stopVoskLoop()
        // Free the model only after the loop using it has ended.
        Thread {
            try { lastLoop?.join(3000L) } catch (_: InterruptedException) { }
            if (lastLoop?.isAlive != true) synchronized(modelLock) {
                try { model?.close() } catch (_: Exception) { }
                model = null
            }
        }.start()
        if (receiverRegistered) {
            try {
                unregisterReceiver(screenUnlockReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun isDeviceLocked(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        val screenOff = pm != null && !pm.isInteractive
        val locked = km != null && km.isKeyguardLocked
        return screenOff || locked
    }

    @SuppressLint("MissingPermission")
    private fun startVoskLoop() {
        if (!isRunning || isPausedForActiveMic || isDeviceLocked()) return
        if (shouldListen.getAndSet(true)) return

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            shouldListen.set(false)
            stopSelf()
            return
        }

        val modelDir = FreakyVoskModelManager.modelDirectory(this)
        if (!FreakyVoskModelManager.isModelReady(this)) {
            shouldListen.set(false)
            stopSelf()
            return
        }

        val thread = Thread {
            var triggered = false
            val me = Thread.currentThread()
            var recognizer: Recognizer? = null
            var record: AudioRecord? = null
            try {
                val loaded = synchronized(modelLock) {
                    model ?: Model(modelDir.absolutePath).also { model = it }
                }
                recognizer = try {
                    Recognizer(loaded, SAMPLE_RATE.toFloat(), WAKE_GRAMMAR_JSON)
                } catch (_: Exception) {
                    Recognizer(loaded, SAMPLE_RATE.toFloat())
                }

                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(BUFFER_SAMPLES * 4)

                record = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    return@Thread
                }
                record.startRecording()

                val pcm = ShortArray(BUFFER_SAMPLES)
                var pendingMatchCount = 0
                while (listenThread === me && shouldListen.get() && isRunning && !isPausedForActiveMic) {
                    if (isDeviceLocked() || System.currentTimeMillis() < cooldownUntilMs) {
                        Thread.sleep(160L)
                        continue
                    }
                    val read = record.read(pcm, 0, pcm.size)
                    if (read <= 0) {
                        Thread.sleep(30L)
                        continue
                    }

                    val finalized = recognizer.acceptWaveForm(pcm, read)
                    val jsonText = if (finalized) recognizer.result else recognizer.partialResult
                    val field = if (finalized) "text" else "partial"
                    val phrase = try {
                        JSONObject(jsonText).optString(field, "").trim()
                    } catch (_: Exception) {
                        ""
                    }
                    if (FreakyMicGate.isHeld()) {
                        // Freaky is already open, listening or talking: never wake on its own voice.
                        pendingMatchCount = 0
                        recognizer.reset()
                        continue
                    }
                    if (phrase.isNotBlank()) {
                        val (rawMatched, cmd) = extractWakeCommand(phrase)
                        // A clear "hey/hi/ok freaky" fires once heard twice in a row (about 0.1 s);
                        // look-alikes (frisky, free key) need longer or a final result.
                        val strong = rawMatched && Regex("""\b(?:hey|hi|ok|okay|hello)\s+freaky\b""").containsMatchIn(phrase.lowercase())
                        pendingMatchCount = if (rawMatched) pendingMatchCount + 1 else 0
                        val matched = rawMatched && (finalized || pendingMatchCount >= (if (strong) 2 else 4))
                        if (matched) {
                            cooldownUntilMs = System.currentTimeMillis() + 3500L
                            recognizer.reset()
                            triggered = true
                            mainHandler.post { triggerAssistant(cmd) }
                            break
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                // Only the current loop may switch listening off; an older one is already replaced.
                if (listenThread === me) shouldListen.set(false)
                try {
                    record?.stop()
                } catch (_: Exception) {
                }
                try {
                    record?.release()
                } catch (_: Exception) {
                }
                try {
                    recognizer?.close()
                } catch (_: Exception) {
                }
                // The loop also ends when the mic was briefly busy or failed. Unless it was stopped
                // on purpose (or just woke Freaky), keep trying instead of going quiet for good.
                if (!triggered && isRunning && !isPausedForActiveMic && listenThread === me) {
                    mainHandler.post { scheduleRestart() }
                }
            }
        }
        thread.name = "FreakyVoskWake"
        thread.isDaemon = true
        listenThread = thread
        thread.start()
    }

    private fun stopVoskLoop() {
        shouldListen.set(false)
        listenThread = null
    }

    private fun triggerAssistant(command: String) {
        stopVoskLoop()
        if (FreakyMicGate.isHeld()) {
            scheduleRestart()
            return
        }
        // Fast path: when Freaky is the default assistant, open the same session the power
        // button uses. It appears immediately instead of launching an activity from the background.
        val session = FreakyVoiceInteractionService.instance
        if (session != null) {
            val args = Bundle().apply {
                if (command.isNotBlank()) putString(MainActivity.EXTRA_WAKE_COMMAND, command)
            }
            try {
                session.showSession(args, 0)
                scheduleRestart()
                return
            } catch (_: Exception) {
            }
        }
        val launchIntent = Intent(this, FreakyAssistActivity::class.java).apply {
            action = MainActivity.ACTION_ASSIST_WAKE
            if (command.isNotBlank()) {
                pendingCommand = command
            } else {
                putExtra(MainActivity.EXTRA_VOICE_TRIGGER, true)
            }
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        try {
            startActivity(launchIntent)
        } catch (_: Exception) {
        }
        scheduleRestart()
    }

    private var restartPending = false

    /** Restarts listening as soon as Freaky is closed and the phone is unlocked, checking often. */
    private fun scheduleRestart() {
        if (restartPending) return
        restartPending = true
        fun attempt() {
            if (!isRunning) { restartPending = false; return }
            val alive = listenThread?.isAlive == true
            if (alive) { restartPending = false; return }
            if (!isPausedForActiveMic && !FreakyMicGate.isHeld() && !isDeviceLocked()) {
                restartPending = false
                startVoskLoop()
            } else {
                mainHandler.postDelayed({ attempt() }, 300L)
            }
        }
        mainHandler.postDelayed({ attempt() }, 1200L)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Hey Freaky Wake Word",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Silent offline listener for 'Hey Freaky'."
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, FreakyWakeWordService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Freaky is listening silently")
            .setContentText("Say \"Hey Freaky\" anytime after unlock")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }
}
