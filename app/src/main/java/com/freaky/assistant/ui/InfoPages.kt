package com.freaky.assistant.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class Info(val id: String, val title: String, val subtitle: String, val icon: FreakyIcon)

internal val infoPages = listOf(
    Info("privacy", "Privacy policy", "What stays on your phone and what is sent", FreakyIcon.Shield),
    Info("terms", "Terms of use", "The rules for using Freaky", FreakyIcon.Check),
    Info("licences", "Open source licences", "The free software inside Freaky", FreakyIcon.Apps),
    Info("report", "Report a problem", "Tell us what went wrong", FreakyIcon.Bell),
    Info("payment", "Payment apps", "Device control switches off for them", FreakyIcon.Shield),
    Info("learned", "Learned tasks", "What Freaky remembers how to do", FreakyIcon.Bolt),
    Info("delete", "Delete my data", "Chats, memory, keys and settings", FreakyIcon.Trash)
)

@Composable
internal fun InfoPage(id: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val info = infoPages.first { it.id == id }
    val text = remember(id) {
        // The pages ship inside the app, so they also open without internet.
        runCatching { context.assets.open("$id.md").bufferedReader().use { it.readText() } }.getOrDefault("")
    }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().displayCutoutPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 18.dp).padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassIconButton(FreakyIcon.Back, "Back", onClick = onBack)
            Spacer(Modifier.width(14.dp))
            Text(info.title, color = FreakyColors.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth().fadingEdges().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)
        ) {
            Spacer(Modifier.height(18.dp))
            SimpleMarkdown(text)
            when (id) {
                "report" -> {
                    Spacer(Modifier.height(16.dp))
                    FreakyButton("Open the report form", FreakyButtonStyle.Primary) {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/sharvan-m/FREAKYYY/issues/new"))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                }
                "learned" -> LearnedTasks()
                "payment" -> PaymentApps()
                "delete" -> DeleteData()
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun PaymentApps() {
    val context = LocalContext.current
    val pay = com.freaky.assistant.FreakyPayments
    var auto by remember { mutableStateOf(pay.isAutomatic(context)) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var apps by remember { mutableStateOf<List<com.freaky.assistant.FreakyApp>>(emptyList()) }
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val all = com.freaky.assistant.FreakyAppManager(context).getInstalledApps().sortedBy { it.name.lowercase() }
            val set = pay.refresh(context, all)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { apps = all; chosen = set }
        }
    }
    @Composable
    fun row(label: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = FreakyColors.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
        FreakySwitch(on, change)
    }
    Spacer(Modifier.height(12.dp))
    row("Switch off automatically", auto) { auto = it; pay.setAutomatic(context, it) }
    // An app stays in its place after its switch is tapped, so nothing jumps under the finger.
    val first = remember(apps) { apps.filter { it.packageName in chosen } }
    if (first.isNotEmpty()) Text("Payment apps on this phone", color = FreakyColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
    val shown = if (adding) first + (apps - first.toSet()) else first
    shown.forEach { app ->
        row(app.name, app.packageName in chosen) { on ->
            pay.setPayment(context, app.packageName, on)
            chosen = if (on) chosen + app.packageName else chosen - app.packageName
        }
    }
    if (!adding && apps.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        FreakyButton("Add another app", FreakyButtonStyle.Secondary) { adding = true }
    }
}

@Composable
private fun LearnedTasks() {
    val context = LocalContext.current
    var tasks by remember { mutableStateOf(com.freaky.assistant.FreakyRouteStore.all(context)) }
    Spacer(Modifier.height(12.dp))
    if (tasks.isEmpty()) Text("Nothing yet.", color = FreakyColors.TextSecondary, fontSize = 15.sp)
    tasks.forEach { Text(it.goal.replaceFirstChar(Char::uppercase), color = FreakyColors.TextPrimary, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(vertical = 7.dp)) }
    if (tasks.isNotEmpty()) {
        Spacer(Modifier.height(16.dp))
        FreakyButton("Forget all", FreakyButtonStyle.Danger) { com.freaky.assistant.FreakyRouteStore.clear(context); tasks = emptyList() }
    }
}

@Composable
private fun DeleteData() {
    val context = LocalContext.current
    var asking by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    Spacer(Modifier.height(16.dp))
    AnimatedVisibility(visible = !asking) { FreakyButton("Delete everything", FreakyButtonStyle.Danger) { asking = true } }
    AnimatedVisibility(visible = asking) {
        Column {
            Text("This erases everything listed above and can't be undone. Freaky will close.", color = FreakyColors.TextPrimary, fontSize = 15.sp, lineHeight = 21.sp)
            Spacer(Modifier.height(10.dp))
            Text("To continue, type DELETE in capital letters.", color = FreakyColors.TextSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(10.dp))
            BasicTextField(
                value = typed,
                onValueChange = { typed = it.take(12) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                textStyle = TextStyle(color = FreakyColors.TextPrimary, fontSize = 16.sp),
                cursorBrush = SolidColor(FreakyColors.Ice),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(FreakyColors.Glass)
                    .border(1.dp, FreakyColors.Stroke, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 13.dp)
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FreakyButton("Keep my data", FreakyButtonStyle.Secondary) { asking = false; typed = "" }
                FreakyButton("Delete", FreakyButtonStyle.Danger, enabled = typed == "DELETE") {
                    if (typed == "DELETE") context.getSystemService(android.app.ActivityManager::class.java)?.clearApplicationUserData()
                }
            }
        }
    }
}

/** Headings, bullets, bold and paragraphs: all that Freaky's own pages use. */
@Composable
private fun SimpleMarkdown(text: String) {
    markdownBlocks(text).forEach { (kind, line) ->
        when (kind) {
            '#' -> Text(bold(line), color = FreakyColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
            '-' -> Row(Modifier.padding(vertical = 4.dp)) {
                Text("\u2022", color = FreakyColors.Ice, fontSize = 14.sp, modifier = Modifier.width(16.dp))
                Text(bold(line), color = FreakyColors.TextSecondary, fontSize = 14.sp, lineHeight = 21.sp)
            }
            else -> Text(bold(line), color = FreakyColors.TextSecondary, fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.padding(vertical = 4.dp))
        }
    }
}

/** Joins wrapped lines; the page title ("# ...") is already in the header. */
internal fun markdownBlocks(text: String): List<Pair<Char, String>> {
    val out = mutableListOf<Pair<Char, String>>()
    var open = false
    text.lines().forEach { raw ->
        val line = raw.trim()
        when {
            line.isEmpty() -> open = false
            line.startsWith("# ") -> open = false
            line.startsWith("## ") -> { out += '#' to line.drop(3); open = false }
            line.startsWith("- ") -> { out += '-' to line.drop(2); open = true }
            open -> out[out.lastIndex] = out.last().first to "${out.last().second} $line"
            else -> { out += 'p' to line; open = true }
        }
    }
    return out
}

private fun bold(line: String): AnnotatedString = buildAnnotatedString {
    line.split("**").forEachIndexed { i, part ->
        if (i % 2 == 1) withStyle(SpanStyle(color = FreakyColors.TextPrimary, fontWeight = FontWeight.SemiBold)) { append(part) } else append(part)
    }
}
