
package com.freaky.assistant

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class FreakyApp(
    val name: String,
    val packageName: String
)

class FreakyAppManager(private val context: Context) {

    private val packageManager = context.packageManager

    companion object {
        private val iconCache = ConcurrentHashMap<String, ImageBitmap>()
    }

    fun getInstalledApps(): List<FreakyApp> {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        return packageManager.queryIntentActivities(intent, 0)
            .mapNotNull { info ->
                val activity = info.activityInfo
                if (activity.packageName == context.packageName) {
                    null
                } else {
                    FreakyApp(
                        name = info.loadLabel(packageManager).toString(),
                        packageName = activity.packageName
                    )
                }
            }
            .distinctBy { it.packageName }
            .sortedBy { it.name.lowercase() }
    }

    fun loadAppIcon(packageName: String, sizePx: Int = 96): ImageBitmap? {
        iconCache[packageName]?.let { return it }
        return try {
            val drawable = packageManager.getApplicationIcon(packageName)
            val bitmap = drawableToBitmap(drawable, sizePx)
            val img = bitmap.asImageBitmap()
            iconCache[packageName] = img
            img
        } catch (_: Exception) {
            null
        }
    }

    fun isRecommendedForCategory(app: FreakyApp, category: String): Boolean {
        val hay = "${app.name} ${app.packageName}".lowercase(Locale.ROOT)
        return when (category.lowercase(Locale.ROOT)) {
            "browser" -> listOf("browser", "chrome", "brave", "firefox", "opera", "edge", "duckduckgo", "vivaldi", "kiwi").any { hay.contains(it) }
            "gallery" -> listOf("gallery", "photos", "album", "aves", "simplegallery").any { hay.contains(it) }
            "music" -> listOf("music", "spotify", "bitchord", "poweramp", "ymusic", "apple.android.music", "jiosaavn", "wynk", "gaana").any { hay.contains(it) }
            "messaging" -> listOf("messaging", "messages", "whatsapp", "telegram", "signal", "discord", "sms").any { hay.contains(it) }
            "video" -> listOf("youtube", "video", "vlc", "mxtech", "morphe", "newpipe", "revanced").any { hay.contains(it) }
            "camera" -> listOf("camera", "gcam", "opencamera").any { hay.contains(it) }
            "maps" -> listOf("maps", "waze", "osmand", "navigation").any { hay.contains(it) }
            else -> false
        }
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return Bitmap.createScaledBitmap(drawable.bitmap, sizePx, sizePx, true)
        }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp
    }

    fun launchApp(app: FreakyApp, fresh: Boolean = false): Boolean {
        return try {
            val launchIntent =
                packageManager.getLaunchIntentForPackage(app.packageName)
                    ?: return false

            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (fresh) launchIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
            context.startActivity(launchIntent)
            FreakyPayments.stepAside(context, app.packageName) // at once, without waiting for the app to appear
            true
        } catch (e: Exception) {
            false
        }
    }
}
