package com.freaky.assistant.ui

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo
import androidx.photopicker.embedded.compose.EmbeddedPhotoPicker
import androidx.photopicker.embedded.compose.rememberEmbeddedPhotoPickerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Android 14 and newer can show the phone's pictures inside an app, without a storage permission. */
internal fun hasBuiltInGallery(): Boolean = Build.VERSION.SDK_INT >= 34 &&
    SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 15

/** Title row and pictures together. */
internal val GALLERY_HEIGHT = 440.dp

/** The phone's pictures under the message box. Freaky only ever sees the picture that is tapped. */
@RequiresApi(34)
@RequiresExtension(extension = Build.VERSION_CODES.UPSIDE_DOWN_CAKE, version = 15)
@Composable
internal fun GalleryPanel(onPicked: (Uri) -> Unit, onFailed: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val ties = remember { GalleryTies() }
    SideEffect {
        ties.scope = scope
        ties.picked = onPicked
        ties.failed = onFailed
    }
    DisposableEffect(ties) {
        onDispose {
            ties.scope = null
            ties.picked = null
            ties.failed = null
        }
    }
    val state = rememberEmbeddedPhotoPickerState(
        onError = { ties.failed?.invoke() },
        onUriPermissionGranted = { uris ->
            uris.firstOrNull()?.let { uri ->
                ties.scope?.launch {
                    // Access ends when this panel closes, so Freaky keeps its own copy.
                    val copy = withContext(Dispatchers.IO) { copyPicture(context, uri) }
                    if (copy != null) ties.picked?.invoke(copy) else ties.failed?.invoke()
                }
            }
        }
    )
    // Collapsed is meant for a sheet that a swipe pulls up; only an expanded one scrolls.
    LaunchedEffect(state.isReadyToRunSession, state.surfacePackage) { if (!state.isExpanded) state.isExpanded = true }
    val feature = remember {
        EmbeddedPhotoPickerFeatureInfo.Builder()
            .setMimeTypes(listOf("image/*")).setMaxSelectionLimit(1)
            .setThemeNightMode(android.content.res.Configuration.UI_MODE_NIGHT_YES).build() // Freaky is always dark
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Gallery", color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            GlassIconButton(FreakyIcon.Close, "Close gallery", size = 34.dp, tint = FreakyColors.TextSecondary, onClick = onClose)
        }
        EmbeddedPhotoPicker(state, Modifier.fillMaxWidth().height(GALLERY_HEIGHT - 42.dp).clip(RoundedCornerShape(22.dp)), embeddedPhotoPickerFeatureInfo = feature)
    }
}

/** What the picker may call. Android holds on to a closed picker, so these are cut when the panel closes. */
private class GalleryTies {
    var scope: kotlinx.coroutines.CoroutineScope? = null
    var picked: ((Uri) -> Unit)? = null
    var failed: (() -> Unit)? = null
}

private fun copyPicture(context: Context, uri: Uri): Uri? = try {
    val dir = File(context.cacheDir, "picked").apply { mkdirs() }
    // Older copies only: a picture picked a moment ago may still be on its way.
    dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 10 * 60_000L }?.forEach { it.delete() }
    val file = File(dir, "${System.currentTimeMillis()}")
    context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
    if (file.length() > 0) Uri.fromFile(file) else null
} catch (_: Exception) {
    null
}
