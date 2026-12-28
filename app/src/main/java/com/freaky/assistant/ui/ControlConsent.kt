package com.freaky.assistant.ui

import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.freaky.assistant.FreakySystemActions

/** Android's Advanced Protection (a choice of the user's) can keep apps like Freaky out of Accessibility. */
private fun isAdvancedProtectionOn(c: Context): Boolean = Build.VERSION.SDK_INT >= 37 && runCatching {
    c.getSystemService(android.security.advancedprotection.AdvancedProtectionManager::class.java)?.isAdvancedProtectionEnabled == true
}.getOrDefault(false)

/**
 * Returns what a "Turn on Device control" button does. Before the first time, it says what is read
 * and where it goes, and opens Android's page only after the user agrees.
 */
@Composable
internal fun rememberControlOpener(): () -> Unit {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("freaky_consent", Context.MODE_PRIVATE) }
    var asking by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    if (blocked) Sheet(
        "Advanced Protection is on",
        listOf("Your phone's Advanced Protection can keep apps like Freaky from controlling other apps. Chat, voice and simple commands still work."),
        "OK", null, { blocked = false }, { blocked = false }
    )
    if (asking) Sheet(
        "Before you turn on Device control",
        listOf(
            "While Freaky does a task in an app, it reads the text on the screen and takes pictures of it.",
            "These go to Google Gemini with your own key, so the AI can choose the next step. If you added a backup key, the text can go to Groq.",
            "This happens only during a task you asked for. Stop ends it. Freaky never acts in payment apps.",
            "You can switch Device control off at any time in Settings."
        ),
        "Agree", "Not now",
        { asking = false; prefs.edit().putBoolean("control", true).apply(); FreakySystemActions.openAccessibilitySettings(context) },
        { asking = false }
    )
    return {
        when {
            isAdvancedProtectionOn(context) -> blocked = true
            prefs.getBoolean("control", false) -> FreakySystemActions.openAccessibilitySettings(context)
            else -> asking = true
        }
    }
}

@Composable
private fun Sheet(title: String, body: List<String>, yes: String, no: String?, onYes: () -> Unit, onNo: () -> Unit) {
    Dialog(onDismissRequest = onNo) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(0xFF10172A))
                .border(1.dp, FreakyColors.Stroke, RoundedCornerShape(26.dp)).padding(22.dp)
        ) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(title, color = FreakyColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp)
                body.forEach { Text(it, color = FreakyColors.TextSecondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 12.dp)) }
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, androidx.compose.ui.Alignment.End)) {
                if (no != null) FreakyButton(no, FreakyButtonStyle.Secondary, onClick = onNo)
                FreakyButton(yes, FreakyButtonStyle.Primary, onClick = onYes)
            }
        }
    }
}
