package com.freaky.assistant

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import kotlin.coroutines.resume
import kotlin.system.exitProcess

/**
 * Privileged Shizuku user service running in the Shizuku shell/root process.
 * Executes targeted VirtualDisplay commands (am start --display, input -d, uiautomator).
 */
class FreakyShizukuShellService : IFreakyShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String?): String {
        val cmd = command?.trim().orEmpty()
        if (cmd.isEmpty()) return ""
        return try {
            val process = ProcessBuilder("sh", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use {
                it.readText()
            }
            process.waitFor()
            output
        } catch (e: Exception) {
            "ERROR: ${e.message ?: "exec failed"}"
        }
    }
}

/**
 * Tier 3 Off-Screen Automation Bridge:
 * Creates an off-screen VirtualDisplay + ImageReader and drives apps via Shizuku
 * without taking over the user's physical display.
 */
object FreakyShizukuOffscreen {

    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val SHIZUKU_NEXT_RELEASES_URL = "https://github.com/rushiranpise/Shizuku-Next/releases"
    private const val SHIZUKU_REQUEST_CODE = 4208

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Exception) {
            false
        }
    }

    fun hasPermission(): Boolean {
        return try {
            isShizukuRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    fun requestPermission() {
        try {
            if (isShizukuRunning() && !hasPermission()) {
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
            }
        } catch (_: Exception) {
        }
    }

    fun openShizukuApp(context: Context): Boolean {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                ?.apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
                ?: return false
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openShizukuOrDownload(context: Context): Pair<Boolean, String> {
        if (openShizukuApp(context)) {
            return true to "Opened Shizuku-Next."
        }
        return try {
            val browserIntent = android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(SHIZUKU_NEXT_RELEASES_URL)
            ).apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(browserIntent)
            true to "Shizuku-Next isn't installed yet. Opened Shizuku-Next releases."
        } catch (_: Exception) {
            false to "Install Shizuku-Next ($SHIZUKU_PACKAGE) to enable Tier 3 off-screen tasks."
        }
    }

    suspend fun bindShellService(context: Context): Pair<IFreakyShellService, ServiceConnection>? {
        if (!hasPermission()) return null
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, FreakyShizukuShellService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        return withTimeoutOrNull(5000L) {
            suspendCancellableCoroutine { cont ->
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        val iface = IFreakyShellService.Stub.asInterface(service)
                        if (cont.isActive) {
                            cont.resume(if (iface != null) iface to this else null)
                        }
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
                try {
                    Shizuku.bindUserService(args, conn)
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    fun unbindShellService(context: Context, conn: ServiceConnection) {
        try {
            val args = Shizuku.UserServiceArgs(
                ComponentName(context.packageName, FreakyShizukuShellService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("shell")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE)
            Shizuku.unbindUserService(args, conn, true)
        } catch (_: Exception) {
        }
    }

    class OffscreenSession(
        val virtualDisplay: VirtualDisplay,
        val imageReader: ImageReader,
        val displayId: Int,
        val widthPx: Int,
        val heightPx: Int,
        val shell: IFreakyShellService,
        private val context: Context,
        private val connection: ServiceConnection
    ) {
        suspend fun captureBase64Jpeg(maxWidth: Int = 720, quality: Int = 68): String? =
            withContext(Dispatchers.Default) {
                val image = try {
                    imageReader.acquireLatestImage()
                } catch (_: Exception) {
                    null
                } ?: return@withContext null

                try {
                    val plane = image.planes.firstOrNull() ?: return@withContext null
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * widthPx
                    val bitmap = Bitmap.createBitmap(
                        widthPx + rowPadding / pixelStride,
                        heightPx,
                        Bitmap.Config.ARGB_8888
                    )
                    bitmap.copyPixelsFromBuffer(buffer)
                    val cropped = if (bitmap.width != widthPx) {
                        Bitmap.createBitmap(bitmap, 0, 0, widthPx, heightPx).also { bitmap.recycle() }
                    } else {
                        bitmap
                    }
                    val scaled = if (cropped.width > maxWidth) {
                        val targetH = ((cropped.height.toFloat() / cropped.width.toFloat()) * maxWidth)
                            .toInt()
                            .coerceAtLeast(1)
                        Bitmap.createScaledBitmap(cropped, maxWidth, targetH, true).also {
                            cropped.recycle()
                        }
                    } else {
                        cropped
                    }
                    try {
                        val baos = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                        Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    } finally {
                        scaled.recycle()
                    }
                } catch (_: Exception) {
                    null
                } finally {
                    image.close()
                }
            }

        suspend fun launchPackage(packageName: String): Boolean = withContext(Dispatchers.IO) {
            val resolved = shell.exec(
                "cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $packageName | tail -n 1"
            ).trim()
            if (resolved.contains("/")) {
                val out = shell.exec("am start --display $displayId -n $resolved")
                !out.contains("Error", ignoreCase = true)
            } else {
                val out = shell.exec("monkey -p $packageName -c android.intent.category.LAUNCHER 1")
                !out.contains("Error", ignoreCase = true)
            }
        }

        suspend fun tapNormalized(xNorm: Int, yNorm: Int): Boolean = withContext(Dispatchers.IO) {
            val px = ((xNorm.coerceIn(0, 1000) / 1000f) * widthPx).toInt()
            val py = ((yNorm.coerceIn(0, 1000) / 1000f) * heightPx).toInt()
            shell.exec("input -d $displayId tap $px $py")
            true
        }

        suspend fun typeText(text: String): Boolean = withContext(Dispatchers.IO) {
            val escaped = text
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace(" ", "%s")
            shell.exec("input -d $displayId text \"$escaped\"")
            true
        }

        suspend fun swipeDirection(direction: String): Boolean = withContext(Dispatchers.IO) {
            val cx = widthPx / 2
            val cy = heightPx / 2
            val (x1, y1, x2, y2) = when (direction.lowercase()) {
                "up" -> listOf(cx, (heightPx * 0.30).toInt(), cx, (heightPx * 0.72).toInt())
                "left" -> listOf((widthPx * 0.20).toInt(), cy, (widthPx * 0.80).toInt(), cy)
                "right" -> listOf((widthPx * 0.80).toInt(), cy, (widthPx * 0.20).toInt(), cy)
                else -> listOf(cx, (heightPx * 0.72).toInt(), cx, (heightPx * 0.30).toInt())
            }
            shell.exec("input -d $displayId swipe $x1 $y1 $x2 $y2 260")
            true
        }

        suspend fun keyEvent(keyCode: Int): Boolean = withContext(Dispatchers.IO) {
            shell.exec("input -d $displayId keyevent $keyCode")
            true
        }

        fun close() {
            try {
                virtualDisplay.release()
            } catch (_: Exception) {
            }
            try {
                imageReader.close()
            } catch (_: Exception) {
            }
            unbindShellService(context, connection)
        }
    }

    suspend fun openSession(
        context: Context,
        widthPx: Int = 720,
        heightPx: Int = 1560,
        densityDpi: Int = 320
    ): OffscreenSession? {
        val bound = bindShellService(context) ?: return null
        val (shell, conn) = bound
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        if (dm == null) {
            unbindShellService(context, conn)
            return null
        }

        val imageReader = ImageReader.newInstance(widthPx, heightPx, PixelFormat.RGBA_8888, 2)
        val vd = try {
            dm.createVirtualDisplay(
                "FreakyVirtualDisplay",
                widthPx,
                heightPx,
                densityDpi,
                imageReader.surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                null,
                Handler(Looper.getMainLooper())
            )
        } catch (_: Exception) {
            imageReader.close()
            unbindShellService(context, conn)
            return null
        }

        if (vd == null) {
            imageReader.close()
            unbindShellService(context, conn)
            return null
        }

        return OffscreenSession(
            virtualDisplay = vd,
            imageReader = imageReader,
            displayId = vd.display.displayId,
            widthPx = widthPx,
            heightPx = heightPx,
            shell = shell,
            context = context,
            connection = conn
        )
    }
}
