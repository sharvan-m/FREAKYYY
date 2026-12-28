package com.freaky.assistant.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.freaky.assistant.FreakyApp
import com.freaky.assistant.FreakyAppManager
import com.freaky.assistant.FreakyGeminiClient
import com.freaky.assistant.FreakyNotificationListenerService
import com.freaky.assistant.FreakyPreferenceManager
import com.freaky.assistant.FreakyShizukuOffscreen
import com.freaky.assistant.FreakySwitches
import com.freaky.assistant.FreakySystemActions
import com.freaky.assistant.FreakyVoices
import com.freaky.assistant.FreakyVoskModelManager
import com.freaky.assistant.FreakyWakeWordService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class AppCategory(val key: String, val label: String, val icon: FreakyIcon)

private val appCategories = listOf(
    AppCategory("gallery", "Gallery", FreakyIcon.Apps),
    AppCategory("browser", "Browser", FreakyIcon.Search),
    AppCategory("music", "Music", FreakyIcon.Music),
    AppCategory("messaging", "Messaging", FreakyIcon.Bell),
    AppCategory("video", "Video", FreakyIcon.Bolt),
    AppCategory("camera", "Camera", FreakyIcon.Apps),
    AppCategory("maps", "Maps", FreakyIcon.Search)
)

@Composable
fun FreakySettingsScreen(
    appManager: FreakyAppManager,
    preferenceManager: FreakyPreferenceManager,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf(ROOT) }
    val voices = rememberVoiceState()
    var installedApps by remember { mutableStateOf<List<FreakyApp>>(emptyList()) }
    var appsLoaded by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var prefVersion by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) { appManager.getInstalledApps().sortedBy { it.name.lowercase() } }
        appsLoaded = true
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) refresh++
            if (e == Lifecycle.Event.ON_STOP) voices.stopPreview()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }

    // Leaving the voices page silences the preview at once, before the page has slid away.
    LaunchedEffect(page) { voices.stopPreview() }

    // Read once per visit to the app, outside the pages: coming back from one must not repeat these checks.
    val facts = remember(refresh) { SettingsFacts(context, preferenceManager) }
    val apiKey = remember(prefVersion) { preferenceManager.getGeminiApiKey() }
    val keyDraft = remember { KeyDraft() }
    val backupDraft = remember { KeyDraft() }

    AuroraBackground(intensity = 0.6f) {
        MorphNavHost(
            target = page,
            depth = { if (it == ROOT) 0 else 1 },
            backTo = { if (it == ROOT) null else ROOT },
            originKey = { if (it == ROOT) null else "row:$it" },
            onBack = { page = ROOT }
        ) { current ->
            val category = appCategories.firstOrNull { "app:${it.key}" == current }
            if (current.startsWith("voice:")) {
                VoicePage(voices, tamil = current == "voice:ta", onBack = { page = ROOT })
            } else if (current.startsWith("info:")) {
                InfoPage(current.removePrefix("info:"), onBack = { page = ROOT })
            } else if (category != null) {
                AppPickerPage(
                    category = category,
                    apps = installedApps,
                    loaded = appsLoaded,
                    appManager = appManager,
                    selected = remember(prefVersion, category) { preferenceManager.getPreferredPackage(category.key) },
                    onPick = { app ->
                        if (app == null) preferenceManager.clearPreference(category.key)
                        else preferenceManager.setPreferredApp(category.key, app)
                        prefVersion++
                        page = ROOT
                    },
                    onBack = { page = ROOT }
                )
            } else {
                fun visible(vararg terms: String) = query.isBlank() || terms.any { it.contains(query.trim(), true) }

                Column(
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .displayCutoutPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 18.dp).padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlassIconButton(FreakyIcon.Back, "Back", onClick = onBack)
                        Spacer(Modifier.width(14.dp))
                        Text("Settings", color = FreakyColors.TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
                    }
                    // Only the rows on screen are built, so opening this page and coming back to it stay light.
                    LazyColumn(
                        Modifier
                            .weight(1f)
                            .widthIn(max = 760.dp)
                            .fillMaxWidth()
                            .fadingEdges(),
                        contentPadding = PaddingValues(horizontal = 18.dp)
                    ) {
                        item(key = "search") {
                            Column {
                                Spacer(Modifier.height(16.dp))
                                SearchField(query, { query = it }, "Search settings", Modifier.fillMaxWidth())
                                Spacer(Modifier.height(18.dp))
                            }
                        }

                        if (query.isBlank()) { item(key = "status") { Column {
                            StatusHero(activeCount = facts.checks.count { it }, total = facts.checks.size, aiReady = apiKey.isNotBlank(), assistant = facts.assistant)
                            Spacer(Modifier.height(22.dp))
                        } } }

                        item(key = "feedback") {
                        AnimatedVisibility(visible = feedback != null) {
                            Text(rememberLast(feedback).orEmpty(), color = FreakyColors.Ice, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, bottom = 12.dp))
                        }
                        }

                        if (visible("ai", "gemini", "key", "groq", "backup", "brain")) { item(key = "ai") { Column {
                            SectionLabel("AI brain")
                            SettingsGroup {
                                ApiKeyRow(preferenceManager, prefVersion, keyDraft, scope) { prefVersion++ }
                                GroupDivider()
                                BackupKeyRow(preferenceManager, prefVersion, backupDraft) { prefVersion++ }
                            }
                            Spacer(Modifier.height(22.dp))
                        } } }

                        if (visible("language", "tamil", "thanglish", "english", "voice")) { item(key = "language") { Column {
                            SectionLabel("Language")
                            SettingsGroup {
                                var mode by remember { mutableStateOf(com.freaky.assistant.FreakyLanguage.load(context)) }
                                com.freaky.assistant.FreakyLanguage.Mode.entries.forEachIndexed { i, m ->
                                    if (i > 0) GroupDivider()
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .pressable {
                                                mode = m
                                                com.freaky.assistant.FreakyLanguage.set(context, m)
                                            }
                                            .padding(vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(m.label, color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                            Text(m.subtitle, color = FreakyColors.TextSecondary, fontSize = 12.sp)
                                        }
                                        SelectDot(mode == m)
                                    }
                                }
                            }
                            Spacer(Modifier.height(22.dp))
                        } } }

                        if (visible("voice", "speak", "jarvis", "tamil")) { item(key = "voice") { Column {
                            VoiceSection(voices) { page = it }
                            Spacer(Modifier.height(22.dp))
                        } } }

                        val showAssistant = visible("assistant", "power button", "default")
                        val showWake = visible("hey freaky", "wake word", "listen", "voice")
                        val showShizuku = visible("shizuku", "off-screen", "background", "automation")
                        if (showAssistant || showWake || showShizuku) { item(key = "assistant") { Column {
                            SectionLabel("Assistant")
                            SettingsGroup {
                                if (showAssistant) {
                                    SettingsRow(
                                        icon = FreakyIcon.Logo,
                                        title = "Default assistant",
                                        subtitle = if (facts.assistant) "Long-press power opens Freaky" else "Use Freaky for the power button",
                                        trailing = { StatusOrAction(facts.assistant, "Set up") { if (!FreakySystemActions.openDefaultAssistantSettings(context)) feedback = "Couldn't open assistant settings on this phone." } }
                                    )
                                }
                                if (showWake) {
                                    if (showAssistant) GroupDivider()
                                    WakeWordRow(wakeOn = facts.wakeOn, onToggle = { enable ->
                                        if (!enable) {
                                            FreakySystemActions.setWakeWordListening(context, false)
                                            refresh++
                                        } else {
                                            val needed = buildList {
                                                if (!FreakySystemActions.hasPermission(context, Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                                    !FreakySystemActions.hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                                                ) add(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                            if (needed.isNotEmpty()) {
                                                permLauncher.launch(needed.toTypedArray())
                                            } else if (FreakyVoskModelManager.isModelReady(context)) {
                                                FreakySystemActions.setWakeWordListening(context, true)
                                                refresh++
                                            } else {
                                                feedback = "Downloading the offline wake model…"
                                                scope.launch {
                                                    val dir = FreakyVoskModelManager.ensureModelReady(context) { pct -> feedback = "Downloading the offline wake model… $pct%" }
                                                    feedback = if (dir != null) {
                                                        FreakySystemActions.setWakeWordListening(context, true)
                                                        "\"Hey Freaky\" is listening."
                                                    } else {
                                                        "Couldn't download the wake model. Check your internet and try again."
                                                    }
                                                    refresh++
                                                }
                                            }
                                        }
                                    })
                                }
                                if (showShizuku) {
                                    if (showAssistant || showWake) GroupDivider()
                                    SettingsRow(
                                        icon = FreakyIcon.Bolt,
                                        title = "Background automation",
                                        subtitle = when {
                                            facts.shizukuGranted -> "Runs app tasks off-screen via Shizuku"
                                            facts.shizukuRunning -> "Shizuku is running - authorise Freaky"
                                            facts.shizukuInstalled -> "Start Shizuku to enable"
                                            else -> "Needs the Shizuku app"
                                        },
                                        trailing = {
                                            StatusOrAction(
                                                facts.shizukuGranted,
                                                when {
                                                    facts.shizukuRunning -> "Authorise"
                                                    facts.shizukuInstalled -> "Open"
                                                    else -> "Get"
                                                }
                                            ) {
                                                if (facts.shizukuRunning) {
                                                    FreakyShizukuOffscreen.requestPermission()
                                                    refresh++
                                                } else {
                                                    feedback = FreakyShizukuOffscreen.openShizukuOrDownload(context).second
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                            Spacer(Modifier.height(22.dp))
                        } } }

                        class Perm(val icon: FreakyIcon, val title: String, val sub: String, val key: String, val granted: Boolean, val keys: List<String>, val allow: () -> Unit)
                        val perms = listOf(
                            Perm(FreakyIcon.Bell, "Notifications", "Read and reply to messages", FreakySwitches.NOTIFICATIONS, facts.notificationsAllowed, listOf("notification", "message", "reply"))
                            { FreakyNotificationListenerService.openNotificationAccessSettings(context) },
                            Perm(FreakyIcon.Mic, "Microphone", "Talk to Freaky", FreakySwitches.MICROPHONE, facts.allowed(Manifest.permission.RECORD_AUDIO), listOf("mic", "microphone", "voice"))
                            { permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) },
                            Perm(FreakyIcon.Search, "Contacts", "Call and text people by name", FreakySwitches.CONTACTS, facts.allowed(Manifest.permission.READ_CONTACTS) && facts.allowed(Manifest.permission.WRITE_CONTACTS), listOf("contacts", "call", "sms"))
                            { permLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) },
                            Perm(FreakyIcon.Phone, "Phone calls", "Call directly instead of opening the dialer", FreakySwitches.CALLS, facts.allowed(Manifest.permission.CALL_PHONE), listOf("phone", "call", "dialer"))
                            { permLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE)) },
                            Perm(FreakyIcon.Bolt, "Bluetooth status", "Check what's connected", FreakySwitches.BLUETOOTH, Build.VERSION.SDK_INT < Build.VERSION_CODES.S || facts.allowed(Manifest.permission.BLUETOOTH_CONNECT), listOf("bluetooth"))
                            { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) permLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT)) },
                            Perm(FreakyIcon.Settings, "System settings", "Brightness and auto-rotate", FreakySwitches.SYSTEM, facts.systemAllowed, listOf("system", "brightness", "rotate", "modify"))
                            { FreakySystemActions.openWriteSettingsPermission(context) },
                            Perm(FreakyIcon.Bell, "Do Not Disturb", "DND and silent mode", FreakySwitches.DND, facts.dndAllowed, listOf("dnd", "do not disturb", "silent"))
                            { FreakySystemActions.openNotificationPolicySettings(context) },
                            Perm(FreakyIcon.Apps, "Photos", "Count and look at your images", FreakySwitches.PHOTOS, facts.allowed(SettingsFacts.photoPermission), listOf("photos", "images", "gallery"))
                            { permLauncher.launch(arrayOf(SettingsFacts.photoPermission)) },
                            Perm(FreakyIcon.Search, "Location", "Weather where you are. Approximate only", FreakySwitches.LOCATION, facts.allowed(Manifest.permission.ACCESS_COARSE_LOCATION), listOf("location", "weather", "gps"))
                            { permLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)) }
                        ).filter { p -> visible(p.title, p.sub, *p.keys.toTypedArray()) }
                        val showControl = visible("Device control", "accessibility", "app automation", "payment", "bank")

                        if (perms.isNotEmpty() || showControl) { item(key = "permissions") { Column {
                            SectionLabel("Permissions")
                            SettingsGroup {
                                if (showControl) {
                                    val openControl = rememberControlOpener()
                                    val had = facts.accessibility || facts.hadControl
                                    SettingsRow(
                                        FreakyIcon.Shield, "Device control",
                                        if (had && !facts.accessibility) "Off. Switch it on yourself in Android's Accessibility page" else "Taps and types in apps for you",
                                        trailing = {
                                            if (!had) FreakyButton("Allow", FreakyButtonStyle.Primary, onClick = openControl)
                                            else FreakySwitch(facts.accessibility) { on ->
                                                if (on) openControl()
                                                else { com.freaky.assistant.FreakyAccessibilityService.instance?.switchOff(); refresh++ }
                                            }
                                        }
                                    )
                                }
                                perms.forEachIndexed { i, p ->
                                    if (i > 0 || showControl) GroupDivider()
                                    val on = p.granted && p.key !in facts.switchedOff
                                    SettingsRow(p.icon, p.title, if (p.granted && !on) "Off in Freaky" else p.sub, trailing = {
                                        if (p.granted) FreakySwitch(on) { v -> FreakySwitches.set(context, p.key, v); refresh++ }
                                        else FreakyButton("Allow", FreakyButtonStyle.Primary) { FreakySwitches.set(context, p.key, true); p.allow() }
                                    })
                                }
                            }
                            Text(
                                "Device control switches itself off when a payment app opens. Off here stops Freaky from using something; Android's own permission stays until you remove it.",
                                color = FreakyColors.TextTertiary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp)
                            )
                            FreakyButton("Open Android's app settings", FreakyButtonStyle.Secondary) { FreakySystemActions.openAppDetails(context) }
                            Spacer(Modifier.height(22.dp))
                        } } }

                        val cats = appCategories.filter { visible(it.label, "default apps", "apps") }
                        if (cats.isNotEmpty()) { item(key = "apps") { Column {
                            SectionLabel("Default apps")
                            SettingsGroup {
                                cats.forEachIndexed { i, cat ->
                                    if (i > 0) GroupDivider()
                                    val pkg = remember(prefVersion, cat.key) { preferenceManager.getPreferredPackage(cat.key) }
                                    val app = installedApps.firstOrNull { it.packageName == pkg }
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .morphSource("row:app:${cat.key}")
                                            .pressable { page = "app:${cat.key}" }
                                            .padding(vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AppIcon(appManager, app?.packageName, cat.icon, 36.dp)
                                        Spacer(Modifier.width(14.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(cat.label, color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                            Text(
                                                app?.name ?: if (appsLoaded) "System default" else "Loading…",
                                                color = if (app != null) FreakyColors.Ice else FreakyColors.TextTertiary,
                                                fontSize = 12.sp
                                            )
                                        }
                                        FreakyIconView(FreakyIcon.ChevronRight, FreakyColors.TextTertiary, 16.dp)
                                    }
                                }
                            }
                            Spacer(Modifier.height(22.dp))
                        } } }

                        if (visible("update", "version", "new")) { item(key = "updates") { Column {
                            SectionLabel("Updates")
                            UpdateSection(refresh)
                            Spacer(Modifier.height(22.dp))
                        } } }

                        if (visible("privacy", "terms", "licence", "license", "permissions", "delete", "data", "report", "problem", "help", "about", "contact")) { item(key = "about") { Column {
                            SectionLabel("About and legal")
                            SettingsGroup {
                                infoPages.forEachIndexed { i, info ->
                                    if (i > 0) GroupDivider()
                                    Box(Modifier.fillMaxWidth().morphSource("row:info:${info.id}").pressable { page = "info:${info.id}" }) {
                                        SettingsRow(info.icon, info.title, info.subtitle) { FreakyIconView(FreakyIcon.ChevronRight, FreakyColors.TextTertiary, 16.dp) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(22.dp))
                        } } }

                        if (query.isBlank()) { item(key = "footer") { Column {
                            Text(
                                "Freaky v${com.freaky.assistant.BuildConfig.VERSION_NAME}",
                                color = FreakyColors.TextTertiary,
                                fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                            Text(
                                androidx.compose.ui.text.buildAnnotatedString {
                                    append("by ")
                                    withStyle(androidx.compose.ui.text.SpanStyle(
                                        brush = Brush.horizontalGradient(listOf(FreakyColors.Cyan, FreakyColors.Violet, Color(0xFFFF7AD9))),
                                        fontWeight = FontWeight.SemiBold
                                    )) { append("Sharvan") }
                                },
                                color = FreakyColors.TextTertiary,
                                fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 18.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        } } }
                    }
                }
            }
        }
    }
}

/** What the phone allows right now. Slow enough to ask that it is read once per visit, not once per page. */
private class SettingsFacts(context: android.content.Context, prefs: FreakyPreferenceManager) {
    private val granted = (listOf(
        Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS, Manifest.permission.CALL_PHONE,
        Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_COARSE_LOCATION, photoPermission
    ) + listOfNotNull(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else null))
        .filter { FreakySystemActions.isGranted(context, it) }.toSet()
    fun allowed(permission: String) = permission in granted

    val notificationsAllowed = FreakyNotificationListenerService.isGranted(context)
    val systemAllowed = android.provider.Settings.System.canWrite(context)
    val dndAllowed = context.getSystemService(android.app.NotificationManager::class.java).isNotificationPolicyAccessGranted
    val switchedOff = listOf(
        FreakySwitches.NOTIFICATIONS, FreakySwitches.MICROPHONE, FreakySwitches.CONTACTS, FreakySwitches.CALLS,
        FreakySwitches.BLUETOOTH, FreakySwitches.SYSTEM, FreakySwitches.DND, FreakySwitches.PHOTOS, FreakySwitches.LOCATION
    ).filter { FreakySwitches.isOff(context, it) }.toSet()
    val hadControl = FreakySwitches.hadControl(context)

    val accessibility = FreakySystemActions.isAccessibilityEnabled(context)
    val assistant = FreakySystemActions.isDefaultAssistant(context)
    val wakeOn = prefs.isWakeWordEnabled() && FreakyWakeWordService.isRunning
    val shizukuGranted = FreakyShizukuOffscreen.hasPermission()
    val shizukuRunning = FreakyShizukuOffscreen.isShizukuRunning()
    val shizukuInstalled = FreakyShizukuOffscreen.isShizukuInstalled(context)

    val checks = listOf(
        accessibility, FreakyNotificationListenerService.hasNotificationAccess(context), assistant,
        FreakySystemActions.hasPermission(context, Manifest.permission.RECORD_AUDIO),
        FreakySystemActions.hasPermission(context, Manifest.permission.READ_CONTACTS) && FreakySystemActions.hasPermission(context, Manifest.permission.WRITE_CONTACTS),
        FreakySystemActions.hasPermission(context, Manifest.permission.CALL_PHONE),
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || FreakySystemActions.hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT),
        FreakySystemActions.canWriteSystemSettings(context), FreakySystemActions.hasDndAccess(context), FreakySystemActions.hasPermission(context, photoPermission)
    )

    companion object {
        val photoPermission =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_IMAGES
            else Manifest.permission.READ_EXTERNAL_STORAGE
    }
}

/** A key being typed. Kept outside its row, which goes away when it is scrolled off the screen. */
internal class KeyDraft {
    var expanded by mutableStateOf<Boolean?>(null)
    var input by mutableStateOf("")
    var note by mutableStateOf<Pair<String, Boolean>?>(null)
    var busy by mutableStateOf(false)
}

@Composable
private fun StatusHero(activeCount: Int, total: Int, aiReady: Boolean, assistant: Boolean) {
    val fraction by animateFloatAsState(activeCount / total.toFloat(), tween(900, easing = FastOutSlowInEasing), label = "heroRing")
    val ready = aiReady && activeCount == total
    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, padding = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val sw = 6.dp.toPx()
                    drawArc(Color(0x22FFFFFF), -90f, 360f, false, style = Stroke(sw, cap = StrokeCap.Round))
                    drawArc(
                        Brush.sweepGradient(listOf(FreakyColors.Cyan, FreakyColors.Blue, FreakyColors.Violet, FreakyColors.Cyan)),
                        -90f, 360f * fraction, false, style = Stroke(sw, cap = StrokeCap.Round)
                    )
                }
                Text("$activeCount/$total", color = FreakyColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (ready) "Freaky is fully set up" else "Finish setting up Freaky",
                    color = FreakyColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    buildString {
                        append(if (aiReady) "AI connected" else "AI key missing")
                        append(" · ")
                        append(if (assistant) "Power button ready" else "Not the default assistant")
                    },
                    color = FreakyColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
internal fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    GlassCard(Modifier.fillMaxWidth().animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)), corner = 22.dp, padding = 0.dp) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), content = content)
    }
}

@Composable
internal fun GroupDivider() {
    Box(Modifier.fillMaxWidth().padding(start = 50.dp).height(1.dp).background(FreakyColors.Stroke))
}

@Composable
internal fun SettingsRow(
    icon: FreakyIcon,
    title: String,
    subtitle: String,
    trailing: @Composable () -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(FreakyColors.Glass),
            contentAlignment = Alignment.Center
        ) { FreakyIconView(icon, FreakyColors.Ice, 18.dp) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = FreakyColors.TextSecondary, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        trailing()
    }
}

/** "On" chip when granted, otherwise an action pill. */
@Composable
internal fun StatusOrAction(on: Boolean, actionLabel: String, onAction: () -> Unit) {
    AnimatedContent(targetState = on, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "status") { granted ->
        if (granted) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(FreakyColors.Success.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FreakyIconView(FreakyIcon.Check, FreakyColors.Success, 12.dp)
                Spacer(Modifier.width(4.dp))
                Text("On", color = FreakyColors.Success, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        } else {
            FreakyButton(actionLabel, FreakyButtonStyle.Primary, onClick = onAction)
        }
    }
}

@Composable
internal fun FreakySwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val knob by animateDpAsState(if (checked) 22.dp else 2.dp, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium), label = "knob")
    val track by animateColorAsState(if (checked) FreakyColors.Blue else Color(0x33FFFFFF), tween(220), label = "track")
    Box(
        Modifier
            .size(width = 48.dp, height = 28.dp)
            .pressable { onChange(!checked) }
            .clip(RoundedCornerShape(999.dp))
            .background(track)
    ) {
        Box(
            Modifier
                .offset(x = knob, y = 2.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

/** Version, progress and the one permission Android wants before an app may update itself. */
@Composable
private fun UpdateSection(refresh: Int) {
    val context = LocalContext.current
    val u = com.freaky.assistant.FreakyUpdater
    var auto by remember { mutableStateOf(u.isAutomatic(context)) }
    val allowed = remember(refresh, u.phase) { u.isAllowed(context) }
    LaunchedEffect(Unit) { u.checkInBackground(context) }
    SettingsGroup {
        val next = u.update
        SettingsRow(
            icon = FreakyIcon.Bolt,
            title = if (next != null) "New update available" else "Freaky ${com.freaky.assistant.BuildConfig.VERSION_NAME}",
            subtitle = when (u.phase) {
                com.freaky.assistant.FreakyUpdater.Phase.Checking -> "Checking…"
                com.freaky.assistant.FreakyUpdater.Phase.Downloading -> "Downloading ${u.percent}%"
                com.freaky.assistant.FreakyUpdater.Phase.Installing -> "Installing…"
                com.freaky.assistant.FreakyUpdater.Phase.Failed -> if (next != null) "The update didn't finish. Try again." else "Couldn't check. Try again."
                com.freaky.assistant.FreakyUpdater.Phase.UpToDate -> "You have the newest version"
                else -> if (next != null) "Version ${next.name}" else "Checks by itself"
            },
            trailing = {
                val working = u.phase in setOf(
                    com.freaky.assistant.FreakyUpdater.Phase.Checking, com.freaky.assistant.FreakyUpdater.Phase.Downloading, com.freaky.assistant.FreakyUpdater.Phase.Installing
                )
                if (next != null) FreakyButton("Update", FreakyButtonStyle.Primary, enabled = !working) { u.updateNow(context) }
                else FreakyButton("Check", FreakyButtonStyle.Secondary, enabled = !working) { u.checkInBackground(context, force = true) }
            }
        )
        GroupDivider()
        SettingsRow(
            icon = FreakyIcon.Check,
            title = "Update automatically",
            subtitle = when {
                !auto -> "You choose when to update"
                !allowed -> "Android needs your OK first"
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> "Your phone asks before each update"
                else -> "Over Wi-Fi, while you're not using Freaky"
            },
            trailing = {
                if (auto && !allowed) FreakyButton("Allow", FreakyButtonStyle.Primary) { u.askPermission(context) }
                else FreakySwitch(auto) { on -> u.setAutomatic(context, on); auto = on }
            }
        )
    }
}

@Composable
private fun WakeWordRow(wakeOn: Boolean, onToggle: (Boolean) -> Unit) {
    SettingsRow(
        icon = FreakyIcon.Mic,
        title = "\"Hey Freaky\"",
        subtitle = if (wakeOn) "Listening offline for your wake word" else "Wake Freaky hands-free",
        trailing = { FreakySwitch(wakeOn, onToggle) }
    )
}

@Composable
internal fun ApiKeyRow(
    prefs: FreakyPreferenceManager,
    version: Int,
    draft: KeyDraft = remember { KeyDraft() },
    scope: CoroutineScope = rememberCoroutineScope(),
    onChanged: () -> Unit
) {
    val active = remember(version) { prefs.getGeminiApiKey() }
    val custom = remember(version) { prefs.hasCustomGeminiApiKey() }
    val expanded = draft.expanded ?: active.isBlank()

    Column {
        Row(
            Modifier.fillMaxWidth().pressable { draft.expanded = !expanded }.padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(FreakyColors.Glass), contentAlignment = Alignment.Center) {
                FreakyIconView(FreakyIcon.Key, FreakyColors.Ice, 18.dp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Gemini API key", color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    if (active.isBlank()) "Required for AI answers" else "${active.take(4)}••••${active.takeLast(4)}",
                    color = FreakyColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
            StatusChip(active.isNotBlank(), "Connected", "Missing")
            Spacer(Modifier.width(8.dp))
            val rot by animateFloatAsState(if (expanded) 90f else 0f, label = "chev")
            FreakyIconView(FreakyIcon.ChevronRight, FreakyColors.TextTertiary, 16.dp, Modifier.graphicsLayer { rotationZ = rot })
        }
        AnimatedVisibility(visible = expanded, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(Modifier.padding(start = 50.dp, bottom = 14.dp)) {
                SecretField(draft.input, { draft.input = it; draft.note = null }, "Paste key (AIza…)")
                Spacer(Modifier.height(8.dp))
                Text(
                    "With a free key, Google may use what is sent to improve its products, and people may review it. Ages 18 and over.",
                    color = FreakyColors.TextTertiary, fontSize = 12.sp, lineHeight = 16.sp
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FreakyButton(if (draft.busy) "Checking…" else "Verify & save", FreakyButtonStyle.Primary) {
                        if (draft.busy || draft.input.isBlank()) return@FreakyButton
                        draft.busy = true
                        draft.expanded = true // stays open, so the result can be read
                        scope.launch {
                            val (ok, msg) = FreakyGeminiClient.verifyApiKey(draft.input.trim())
                            draft.busy = false
                            if (ok) {
                                prefs.setGeminiApiKey(draft.input.trim())
                                draft.input = ""
                                onChanged()
                            }
                            draft.note = (if (ok && !prefs.areKeysStored()) "Your phone's secure storage isn't working, so this key lasts only until Freaky closes." else msg) to !ok
                        }
                    }
                    if (active.isNotBlank()) {
                        FreakyButton("Test", FreakyButtonStyle.Secondary) {
                            if (draft.busy) return@FreakyButton
                            draft.busy = true
                            scope.launch {
                                val (ok, msg) = FreakyGeminiClient.verifyApiKey(active)
                                draft.busy = false
                                draft.note = msg to !ok
                            }
                        }
                    }
                    if (custom) {
                        FreakyButton("Remove", FreakyButtonStyle.Danger) {
                            prefs.clearGeminiApiKey()
                            onChanged()
                            draft.note = "Key removed." to false
                        }
                    }
                }
                draft.note?.let { (msg, err) ->
                    Spacer(Modifier.height(8.dp))
                    Text(msg, color = if (err) FreakyColors.Danger else FreakyColors.Success, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun BackupKeyRow(prefs: FreakyPreferenceManager, version: Int, draft: KeyDraft, onChanged: () -> Unit) {
    val active = remember(version) { prefs.getBackupAiKey() }
    val expanded = draft.expanded ?: false
    Column {
        Row(
            Modifier.fillMaxWidth().pressable { draft.expanded = !expanded }.padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(FreakyColors.Glass), contentAlignment = Alignment.Center) {
                FreakyIconView(FreakyIcon.Shield, FreakyColors.Ice, 18.dp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Backup key", color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    if (active.isBlank()) "Optional · used when Gemini is rate-limited"
                    else "${if (active.startsWith("gsk_", true)) "Groq" else "Gemini"} · ${active.take(4)}••••${active.takeLast(4)}",
                    color = FreakyColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
            if (active.isNotBlank()) StatusChip(true, "Active", "")
            Spacer(Modifier.width(8.dp))
            val rot by animateFloatAsState(if (expanded) 90f else 0f, label = "chev2")
            FreakyIconView(FreakyIcon.ChevronRight, FreakyColors.TextTertiary, 16.dp, Modifier.graphicsLayer { rotationZ = rot })
        }
        AnimatedVisibility(visible = expanded, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(Modifier.padding(start = 50.dp, bottom = 14.dp)) {
                SecretField(draft.input, { draft.input = it }, "Groq (gsk_…) or 2nd Gemini key")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FreakyButton("Save", FreakyButtonStyle.Primary) {
                        if (draft.input.isBlank()) return@FreakyButton
                        prefs.setBackupAiKey(draft.input)
                        draft.input = ""
                        onChanged()
                    }
                    if (active.isNotBlank()) {
                        FreakyButton("Remove", FreakyButtonStyle.Danger) {
                            prefs.clearBackupAiKey()
                            onChanged()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(ok: Boolean, okText: String, badText: String) {
    val color = if (ok) FreakyColors.Success else FreakyColors.Danger
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(if (ok) okText else badText, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, placeholder: String) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0x0FFFFFFF))
            .border(1.dp, FreakyColors.Stroke, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        if (value.isEmpty()) Text(placeholder, color = FreakyColors.TextTertiary, fontSize = 14.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            textStyle = TextStyle(color = FreakyColors.TextPrimary, fontSize = 14.sp),
            cursorBrush = SolidColor(FreakyColors.Ice),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun AppIcon(appManager: FreakyAppManager, packageName: String?, fallback: FreakyIcon, size: Dp) {
    var bmp by remember(packageName) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(packageName) {
        bmp = if (packageName.isNullOrBlank()) null else withContext(Dispatchers.IO) { appManager.loadAppIcon(packageName) }
    }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(FreakyColors.Glass),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.fillMaxSize().padding(3.dp).clip(RoundedCornerShape(size * 0.25f)))
        else FreakyIconView(fallback, FreakyColors.Ice, size * 0.5f)
    }
}

@Composable
private fun AppPickerPage(
    category: AppCategory,
    apps: List<FreakyApp>,
    loaded: Boolean,
    appManager: FreakyAppManager,
    selected: String?,
    onPick: (FreakyApp?) -> Unit,
    onBack: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) { if (query.isBlank()) apps else apps.filter { it.name.contains(query.trim(), true) } }
    val recommended = remember(filtered, category) { filtered.filter { appManager.isRecommendedForCategory(it, category.key) } }
    val others = remember(filtered, category) { filtered.filterNot { appManager.isRecommendedForCategory(it, category.key) } }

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
            Column(Modifier.weight(1f)) {
                Text(category.label, color = FreakyColors.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("Choose the app Freaky opens", color = FreakyColors.TextSecondary, fontSize = 12.sp)
            }
            if (selected != null) {
                FreakyButton("Reset", FreakyButtonStyle.Secondary) { onPick(null) }
            }
        }
        Spacer(Modifier.height(14.dp))
        SearchField(query, { query = it }, "Search apps", Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 18.dp))
        Spacer(Modifier.height(6.dp))
        LazyColumn(
            Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth().fadingEdges(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!loaded) {
                item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { ThinkingDots() } }
            }
            if (recommended.isNotEmpty()) {
                item(key = "rec") { SectionLabel("Suggested", Modifier.padding(top = 6.dp)) }
                items(recommended, key = { "r_${it.packageName}" }) { app -> PickerRow(app, appManager, app.packageName == selected) { onPick(app) } }
            }
            if (others.isNotEmpty()) {
                item(key = "all") { SectionLabel("All apps", Modifier.padding(top = 12.dp)) }
                items(others, key = { "a_${it.packageName}" }) { app -> PickerRow(app, appManager, app.packageName == selected) { onPick(app) } }
            }
        }
    }
}

@Composable
private fun PickerRow(app: FreakyApp, appManager: FreakyAppManager, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .clip(shape)
            .background(if (selected) FreakyColors.Blue.copy(alpha = 0.18f) else FreakyColors.Glass)
            .border(1.dp, if (selected) FreakyColors.Blue.copy(alpha = 0.6f) else FreakyColors.Stroke, shape)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(appManager, app.packageName, FreakyIcon.Apps, 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(app.name, color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(app.packageName, color = FreakyColors.TextTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AnimatedVisibility(visible = selected) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(FreakyColors.AccentBrush), contentAlignment = Alignment.Center) {
                FreakyIconView(FreakyIcon.Check, Color.White, 14.dp)
            }
        }
    }
}

private const val ROOT = "root"

/** The phone's speech engine and the voices picked on it, shared by Settings and the voice page. */
private class VoiceState(context: android.content.Context) {
    // Starting a speech engine is slow, so it waits until the page has finished opening.
    private val lazySpeaker = lazy { com.freaky.assistant.FreakySpeaker(context) }
    val speaker by lazySpeaker
    fun close() { if (lazySpeaker.isInitialized()) speaker.shutdown() }
    var options by mutableStateOf<List<FreakyVoices.Option>>(emptyList())
    var loaded by mutableStateOf(false)
    var tamilMissing by mutableStateOf(false)
    var english by mutableStateOf<String?>(null)
    var tamil by mutableStateOf<String?>(null)
    /** The voice being tried out; its button reads "Stop". */
    var playing by mutableStateOf<String?>(null)
    fun stopPreview() {
        playing = null
        if (lazySpeaker.isInitialized()) speaker.stop()
    }
    fun chosen(ta: Boolean) = options.firstOrNull { it.tamil == ta && (if (ta) tamil else english) in listOf(it.voice.name, it.offline?.name) }
}

@Composable
private fun rememberVoiceState(): VoiceState {
    val context = LocalContext.current
    val state = remember { VoiceState(context) }
    DisposableEffect(Unit) { onDispose { state.close() } }
    val settled = rememberPageSettled()
    LaunchedEffect(settled) {
        if (!settled) return@LaunchedEffect
        repeat(40) {
            val engine = state.speaker.engine
            if (engine != null) {
                // Asking the speech engine for its voices is slow; never on the UI thread.
                withContext(Dispatchers.IO) {
                    val options = FreakyVoices.options(engine)
                    val missing = !FreakyVoices.tamilAvailable(engine)
                    val en = FreakyVoices.chosen(context, engine, tamil = false)?.name
                    val ta = FreakyVoices.chosen(context, engine, tamil = true)?.name
                    withContext(Dispatchers.Main) {
                        state.options = options
                        state.tamilMissing = missing
                        state.english = en
                        state.tamil = ta
                    }
                }
                state.loaded = true
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(150)
        }
        state.loaded = true
    }
    return state
}

/** Two rows, one per language; the full list of voices lives on its own page. */
@Composable
private fun VoiceSection(state: VoiceState, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    @Composable
    fun row(ta: Boolean) {
        val picked = state.chosen(ta)
        val natural = if (ta) com.freaky.assistant.FreakyAiVoice.chosen(context) else null
        val pageId = if (ta) "voice:ta" else "voice:en"
        Box(Modifier.fillMaxWidth().morphSource("row:$pageId").pressable { onOpen(pageId) }) {
            SettingsRow(
                icon = FreakyIcon.Mic,
                title = if (ta) "Tamil & Thanglish voice" else "English voice",
                subtitle = natural?.let { "Natural · ${it.label}" } ?: picked?.let { "${it.region} · ${it.label}" } ?: if (state.loaded) "Phone default" else "Loading…",
                trailing = { FreakyIconView(FreakyIcon.ChevronRight, FreakyColors.TextTertiary, 16.dp) }
            )
        }
    }
    SectionLabel("Voice")
    SettingsGroup {
        row(false)
        GroupDivider()
        if (state.loaded && state.tamilMissing) {
            SettingsRow(
                icon = FreakyIcon.Mic,
                title = "Tamil voice",
                subtitle = "Not installed. Tamil and Thanglish will sound unnatural.",
                trailing = {
                    FreakyButton("Install", FreakyButtonStyle.Primary) {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                }
            )
        } else {
            row(true)
        }
    }
}

@Composable
private fun VoicePage(state: VoiceState, tamil: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    var natural by remember { mutableStateOf(if (tamil) com.freaky.assistant.FreakyAiVoice.chosen(context) else null) }
    var note by remember { mutableStateOf<String?>(null) }
    val selected = if (natural == null) state.chosen(tamil)?.voice?.name else null
    val groups = remember(state.options, tamil) { state.options.filter { it.tamil == tamil }.groupBy { it.region } }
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
            Column(Modifier.weight(1f)) {
                Text(if (tamil) "Tamil & Thanglish voice" else "English voice", color = FreakyColors.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("Choose how Freaky sounds", color = FreakyColors.TextSecondary, fontSize = 12.sp)
            }
        }
        Column(
            Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth().fadingEdges()
                .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
        ) {
            Spacer(Modifier.height(22.dp))
            if (tamil) {
                val hello = "வணக்கம்! நான் Freaky. உங்களுக்கு என்ன help வேணும், சொல்லுங்க."
                fun play(who: com.freaky.assistant.FreakyAiVoice.Speaker) {
                    note = null
                    if (state.playing == who.id) { state.stopPreview(); return }
                    state.playing = who.id
                    state.speaker.previewNatural(who, hello) { spoke ->
                        state.playing = null
                        if (!spoke) note = if (com.freaky.assistant.FreakyAiVoice.isUsedUp(context)) com.freaky.assistant.FreakyAiVoice.limitText()
                        else "Couldn't reach the natural voice. Check your internet and Gemini key, or try again later."
                    }
                }
                SectionLabel("Natural")
                SettingsGroup {
                    com.freaky.assistant.FreakyAiVoice.speakers.forEachIndexed { i, who ->
                        if (i > 0) GroupDivider()
                        VoiceRow(who.label, who.detail, natural?.id == who.id, state.playing == who.id, onPreview = { play(who) }, onSelect = {
                            com.freaky.assistant.FreakyAiVoice.choose(context, who)
                            natural = who
                            if (state.playing != who.id) play(who)
                        })
                    }
                }
                AnimatedVisibility(visible = note != null) {
                    Text(rememberLast(note).orEmpty(), color = FreakyColors.Ice, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
                }
                if (note == null && com.freaky.assistant.FreakyAiVoice.isUsedUp(context)) {
                    Text(com.freaky.assistant.FreakyAiVoice.limitText(), color = FreakyColors.Ice, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp))
                }
                Text(
                    "Needs internet. A free Gemini key speaks about 20 replies a day this way; after that, the phone voice speaks.",
                    color = FreakyColors.TextTertiary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp)
                )
                Spacer(Modifier.height(22.dp))
            }
            if (!state.loaded) {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { ThinkingDots() }
            } else if (groups.isEmpty()) {
                Text("No voices found on this phone.", color = FreakyColors.TextSecondary, fontSize = 14.sp)
            }
            fun play(opt: FreakyVoices.Option, line: String) {
                state.playing = opt.voice.name
                state.speaker.preview(opt.voice, line) { state.playing = null }
            }
            groups.forEach { (region, voices) ->
                SectionLabel(if (tamil) "Phone voices" else region)
                SettingsGroup {
                    voices.forEachIndexed { i, opt ->
                        if (i > 0) GroupDivider()
                        VoiceRow(
                            opt.label, opt.detail, opt.voice.name == selected, state.playing == opt.voice.name,
                            onPreview = {
                                if (state.playing == opt.voice.name) state.stopPreview() else play(
                                    opt,
                                    if (tamil) "வணக்கம், நான் Freaky. உங்களுக்கு என்ன உதவி வேணும்?"
                                    else "Hello, I'm Freaky. Everything is under control. How can I help you?"
                                )
                            },
                            onSelect = {
                                FreakyVoices.save(context, opt.voice, tamil)
                                if (tamil) {
                                    com.freaky.assistant.FreakyAiVoice.choose(context, null)
                                    natural = null
                                }
                                if (tamil) state.tamil = opt.voice.name else state.english = opt.voice.name
                                play(opt, if (tamil) "சரி, இந்த குரல் தான்." else "Voice selected.")
                            }
                        )
                    }
                }
                Spacer(Modifier.height(22.dp))
            }
        }
    }
}

@Composable
private fun VoiceRow(label: String, detail: String, selected: Boolean, playing: Boolean, onPreview: () -> Unit, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().pressable(onClick = onSelect).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SelectDot(selected)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = FreakyColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(detail, color = FreakyColors.TextSecondary, fontSize = 12.sp)
        }
        FreakyButton(if (playing) "Stop" else "Play", if (playing) FreakyButtonStyle.Danger else FreakyButtonStyle.Secondary, onClick = onPreview)
    }
}
