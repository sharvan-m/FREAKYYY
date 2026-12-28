package com.freaky.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps Freaky up to date by itself. It reads the small update file of the newest GitHub release,
 * downloads the new version and installs it while Freaky isn't being used. Android only accepts it
 * when it is signed with the same key as the installed app, so nobody else can slip in an update.
 */
object FreakyUpdater {

    data class Update(val code: Int, val name: String, val apk: String, val sha256: String, val size: Long, val notes: List<String>)

    enum class Phase { Idle, Checking, UpToDate, Available, Downloading, Installing, Failed }

    var phase by mutableStateOf(Phase.Idle)
        private set
    var update by mutableStateOf<Update?>(null)
        private set
    var percent by mutableStateOf(0)
        private set

    private const val HOME = "https://github.com/sharvan-m/FREAKYYY/releases/"
    private const val PREFS = "freaky_updates"
    private const val CHANNEL = "freaky_updates"
    private const val NOTE_ID = 4211
    private const val CHECK_EVERY_MS = 60 * 60_000L
    private val busy = AtomicBoolean(false)
    /** Open Freaky screens and running tasks; an update waits until there are none. */
    private val inUse = AtomicInteger(0)
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun useStarted() { inUse.incrementAndGet() }
    fun useEnded() { inUse.updateAndGet { maxOf(0, it - 1) } }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun isAutomatic(c: Context): Boolean = prefs(c).getBoolean("auto", true)
    fun setAutomatic(c: Context, on: Boolean) = prefs(c).edit().putBoolean("auto", on).apply()

    /** Android asks once whether Freaky may install apps; without it only the user can update. */
    fun isAllowed(c: Context): Boolean = c.packageManager.canRequestPackageInstalls()

    fun askPermission(c: Context) {
        runCatching {
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** The description is a few hundred bytes; anything much bigger is not ours. */
    internal fun readSmall(input: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() <= 64 * 1024) { val n = input.read(buffer); if (n < 0) return out.toString("UTF-8"); out.write(buffer, 0, n) }
        return ""
    }

    internal fun parse(json: String): Update? = try {
        val o = JSONObject(json)
        val notes = o.optJSONArray("notes")
        Update(
            o.getInt("versionCode"), o.getString("versionName"), o.getString("apk"), o.getString("sha256").lowercase(), o.getLong("size"),
            (0 until (notes?.length() ?: 0)).map { notes!!.getString(it) }
        ).takeIf { it.apk.startsWith(HOME + "download/") && ".." !in it.apk && "%" !in it.apk && it.sha256.length == 64 && it.size in 1L..300_000_000L }
    } catch (_: Exception) {
        null
    }

    /** Looks for a new version. [force] skips the "not more than once an hour" rule. Not for the main thread. */
    fun check(c: Context, force: Boolean = false): Update? {
        val now = System.currentTimeMillis()
        if (!force && update != null) return update
        if (!force && now - prefs(c).getLong("checked", 0L) in 0..CHECK_EVERY_MS) return update
        set(Phase.Checking)
        val from = if (BuildConfig.DEBUG) File(c.filesDir, "update_url").takeIf { it.exists() }?.readText()?.trim() else null
        val found = try {
            val conn = URL(from ?: (HOME + "latest/download/update.json")).openConnection() as HttpURLConnection
            conn.connectTimeout = 6_000
            conn.readTimeout = 8_000
            try {
                if (conn.responseCode == 200) conn.inputStream.use { parse(readSmall(it)) } else null
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
        if (found == null) {
            set(if (update != null) Phase.Available else Phase.Failed)
            return update
        }
        prefs(c).edit().putLong("checked", now).apply()
        val newer = found.takeIf { it.code > BuildConfig.VERSION_CODE }
        main.post { update = newer; phase = if (newer != null) Phase.Available else Phase.UpToDate }
        if (newer == null) File(c.cacheDir, "updates").deleteRecursively()
        return newer
    }

    private fun set(p: Phase) = main.post { phase = p }

    private fun fileFor(c: Context, u: Update) = File(File(c.cacheDir, "updates").apply { mkdirs() }, "Freaky-${u.code}.apk")

    /** The checked file, downloaded once and reused. */
    private fun download(c: Context, u: Update): File? {
        val file = fileFor(c, u)
        if (file.length() == u.size && sha(file) == u.sha256) return file
        file.parentFile?.listFiles()?.forEach { it.delete() }
        main.post { percent = 0; phase = Phase.Downloading }
        val part = File(file.path + ".part")
        try {
            val conn = URL(u.apk).openConnection() as HttpURLConnection
            conn.connectTimeout = 8_000
            conn.readTimeout = 20_000
            try {
                if (conn.responseCode != 200) return null
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        var shown = 0
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            done += n
                            if (done > u.size) return null
                            out.write(buffer, 0, n)
                            val p = (done * 100 / u.size).toInt()
                            if (p != shown) { shown = p; main.post { percent = p } }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (part.length() != u.size || sha(part) != u.sha256) return null
            return if (part.renameTo(file)) file else null
        } catch (_: Exception) {
            return null
        } finally {
            part.delete()
        }
    }

    private fun sha(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** "Update" was tapped: download and install now. */
    fun updateNow(c: Context) {
        val app = c.applicationContext
        val u = update ?: return
        if (!isAllowed(app)) { askPermission(c); return }
        if (!busy.compareAndSet(false, true)) return
        Thread {
            try {
                val file = download(app, u)
                if (file == null || !install(app, file)) set(Phase.Failed)
            } finally {
                busy.set(false)
            }
        }.start()
    }

    /** Checks from the app itself; a found update is installed after the user leaves Freaky. */
    fun checkInBackground(c: Context, force: Boolean = false) {
        val app = c.applicationContext
        if (phase == Phase.Checking || phase == Phase.Downloading || phase == Phase.Installing) return
        Thread { check(app, force) }.start()
    }

    /** The background job. Returns true when it should be tried again later. */
    internal fun runQuietly(c: Context): Boolean {
        val u = check(c) ?: return false
        val silent = isAutomatic(c) && isAllowed(c) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        if (!silent) { notifyAvailable(c, u); return false }
        if (!busy.compareAndSet(false, true)) return true
        try {
            // 40 MB of mobile data is only spent when the user taps Update.
            if (!unmetered(c) && fileFor(c, u).length() != u.size) { notifyAvailable(c, u); return false }
            val file = download(c, u) ?: return true
            if (inUse.get() > 0) { set(Phase.Available); return true }
            return !install(c, file)
        } finally {
            busy.set(false)
        }
    }

    private fun unmetered(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }

    private fun install(c: Context, file: File): Boolean {
        set(Phase.Installing)
        prefs(c).edit().putBoolean("had_control", FreakySystemActions.isAccessibilityEnabled(c)).apply()
        return try {
            val installer = c.packageManager.packageInstaller
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(c.packageName)
                setSize(file.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("freaky", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out, 256 * 1024) }
                    session.fsync(out)
                }
                val result = PendingIntent.getBroadcast(
                    c, id, Intent(c, FreakyUpdateReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                )
                session.commit(result.intentSender)
            }
            true
        } catch (e: Exception) {
            android.util.Log.w("FreakyUpdate", "install failed", e)
            false
        }
    }

    internal fun onInstallResult(c: Context, status: Int, message: String?, confirm: Intent?) {
        android.util.Log.d("FreakyUpdate", "status=$status $message")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (confirm == null) { set(Phase.Failed); return }
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (inUse.get() > 0) runCatching { c.startActivity(confirm) }
                else notify(c, "Freaky ${update?.name.orEmpty()} is ready", "Tap to install it.", confirm)
                set(Phase.Available)
            }
            PackageInstaller.STATUS_SUCCESS -> set(Phase.UpToDate)
            PackageInstaller.STATUS_FAILURE_ABORTED -> set(Phase.Available)
            else -> set(Phase.Failed)
        }
    }

    /** Runs in the new version right after it replaced the old one. */
    fun onUpdated(c: Context) {
        // A setting that is gone since 2.15.
        c.getSharedPreferences("freaky_app_preferences", Context.MODE_PRIVATE).edit().remove("phone_island").apply()
        File(c.cacheDir, "updates").deleteRecursively()
        notify(c, "Freaky was updated", "You now have version ${BuildConfig.VERSION_NAME}.", Intent(c, MainActivity::class.java))
        schedule(c)
        // Some phones switch Device control off when an app is updated. Only the user may turn it back on.
        if (prefs(c).getBoolean("had_control", false)) runCatching {
            c.getSystemService(JobScheduler::class.java)?.schedule(
                JobInfo.Builder(JOB_CONTROL, ComponentName(c, FreakyUpdateJob::class.java)).setMinimumLatency(30_000L).setOverrideDeadline(120_000L).build()
            )
        }
    }

    internal fun tellIfControlIsOff(c: Context) {
        prefs(c).edit().remove("had_control").apply()
        if (FreakySystemActions.isAccessibilityEnabled(c)) return
        notify(c, "Turn Device control back on", "Your phone switched it off after the update. Tap to open Accessibility.", Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun notifyAvailable(c: Context, u: Update) {
        if (prefs(c).getInt("told", 0) == u.code) return // once per version
        prefs(c).edit().putInt("told", u.code).apply()
        notify(c, "New update available", "Freaky ${u.name} is ready. Tap to update.", Intent(c, MainActivity::class.java))
    }

    private fun notify(c: Context, title: String, text: String, open: Intent) {
        runCatching {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify(
                NOTE_ID,
                Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_launcher_monochrome).setContentTitle(title).setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(c, NOTE_ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    .build()
            )
        }
    }

    /** Checks every 12 hours, and soon after Freaky is closed when an update is already waiting. */
    fun schedule(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        val where = ComponentName(c, FreakyUpdateJob::class.java)
        if (js.getPendingJob(JOB_DAILY) == null) runCatching {
            js.schedule(
                JobInfo.Builder(JOB_DAILY, where).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(12 * 3_600_000L, 11 * 3_600_000L).setPersisted(true).build()
            )
        }
    }

    fun onLeftApp(c: Context) {
        if (update == null || !isAutomatic(c)) return
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        runCatching {
            js.schedule(
                JobInfo.Builder(JOB_SOON, ComponentName(c, FreakyUpdateJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(20_000L).setOverrideDeadline(10 * 60_000L).build()
            )
        }
    }

    private const val JOB_DAILY = 7101
    private const val JOB_SOON = 7102
    internal const val JOB_CONTROL = 7103
}

class FreakyUpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            val again = runCatching {
                if (params.jobId == FreakyUpdater.JOB_CONTROL) { FreakyUpdater.tellIfControlIsOff(applicationContext); false }
                else FreakyUpdater.runQuietly(applicationContext)
            }.getOrDefault(false)
            jobFinished(params, again)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}

/** Hears from Android how the installation went. Not reachable by other apps. */
class FreakyUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
        FreakyUpdater.onInstallResult(
            context.applicationContext,
            intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
            intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), confirm
        )
    }
}
