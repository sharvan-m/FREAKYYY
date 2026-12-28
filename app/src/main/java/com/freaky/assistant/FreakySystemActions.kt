package com.freaky.assistant

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.role.RoleManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

data class SystemActionOutcome(
    val success: Boolean,
    val message: String
)

enum class NetworkQuality {
    GOOD,
    LOW,
    OFFLINE
}

data class ResolvedContact(
    val displayName: String,
    val phoneNumber: String
)

/**
 * Unified Android device controller handling direct system APIs, intents,
 * contacts lookup, and Accessibility-backed toggles for protected OS switches.
 */
object FreakySystemActions {

    fun hasPermission(context: Context, permission: String): Boolean {
        return FreakySwitches.keyFor(permission)?.let { FreakySwitches.isOff(context, it) } != true && isGranted(context, permission)
    }

    /** Android's own answer, whatever Freaky's switch says. */
    fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun canWriteSystemSettings(context: Context): Boolean {
        return !FreakySwitches.isOff(context, FreakySwitches.SYSTEM) && Settings.System.canWrite(context)
    }

    fun openAppDetails(context: Context) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }

    fun hasDndAccess(context: Context): Boolean {
        if (FreakySwitches.isOff(context, FreakySwitches.DND)) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    fun isAccessibilityEnabled(context: Context? = null): Boolean {
        if (FreakyAccessibilityService.isConnected()) return true
        if (context == null) return false
        return try {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                ?: return false
            am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo?.serviceInfo?.packageName == context.packageName }
        } catch (_: Exception) {
            false
        }
    }

    fun isDefaultAssistant(context: Context): Boolean {
        // The secure setting names the real assistant component. Some OEM builds answered
        // isRoleHeld()=true for Freaky while another app was the assistant, so trust it first.
        try {
            val component = Settings.Secure.getString(context.contentResolver, "voice_interaction_service")
                ?.takeIf { it.isNotBlank() }
                ?: Settings.Secure.getString(context.contentResolver, "assistant")?.takeIf { it.isNotBlank() }
            if (component != null) return component.substringBefore('/') == context.packageName
        } catch (_: Exception) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            }
        }
        return try {
            val assistant = Settings.Secure.getString(context.contentResolver, "assistant")
            assistant?.contains(context.packageName) == true
        } catch (_: Exception) {
            false
        }
    }

    fun checkNetworkQuality(context: Context): NetworkQuality {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return NetworkQuality.OFFLINE
            val active = cm.activeNetwork ?: return NetworkQuality.OFFLINE
            val caps = cm.getNetworkCapabilities(active) ?: return NetworkQuality.OFFLINE
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return NetworkQuality.OFFLINE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                return NetworkQuality.LOW
            }
            val downKbps = caps.linkDownstreamBandwidthKbps
            if (downKbps in 1..750) {
                return NetworkQuality.LOW
            }
            NetworkQuality.GOOD
        } catch (_: Exception) {
            NetworkQuality.GOOD
        }
    }

    fun buildDefaultAssistantIntent(context: Context): Intent {
        val candidates = listOf(
            Settings.ACTION_VOICE_INPUT_SETTINGS,
            Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
            Settings.ACTION_SETTINGS
        )
        for (action in candidates) {
            val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            if (intent.resolveActivity(context.packageManager) != null) {
                return intent
            }
        }
        return Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    }

    fun openDefaultAssistantSettings(context: Context): Boolean {
        val candidates = listOf(
            Settings.ACTION_VOICE_INPUT_SETTINGS,
            Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
            Settings.ACTION_SETTINGS
        )
        for (action in candidates) {
            try {
                val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(intent)
                return true
            } catch (_: Exception) {
            }
        }
        return false
    }

    fun setWakeWordListening(context: Context, enabled: Boolean): SystemActionOutcome {
        val prefs = FreakyPreferenceManager(context)
        if (!enabled) {
            prefs.setWakeWordEnabled(false)
            FreakyWakeWordService.stop(context)
            return SystemActionOutcome(true, "Hey Freaky wake word listener turned off.")
        }
        if (!hasPermission(context, Manifest.permission.RECORD_AUDIO)) {
            return SystemActionOutcome(
                false,
                "Grant Microphone permission first, then enable Hey Freaky Wake Word in Settings."
            )
        }
        prefs.setWakeWordEnabled(true)
        val started = FreakyWakeWordService.start(context)
        return if (started) {
            SystemActionOutcome(true, "Hey Freaky wake word listener is now active in the background.")
        } else {
            SystemActionOutcome(false, "Couldn't start the background wake word listener.")
        }
    }

    fun setAlarm(
        context: Context,
        hour: Int,
        minute: Int,
        message: String = ""
    ): SystemActionOutcome {
        if (hour !in 0..23 || minute !in 0..59) {
            return SystemActionOutcome(false, "Tell me a valid time for the alarm.")
        }

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (message.isNotBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            context.startActivity(intent)
            SystemActionOutcome(true, "Alarm set for ${formatTime(hour, minute)}.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't find a Clock app to set that alarm.")
        }
    }

    fun setTimer(
        context: Context,
        durationSeconds: Int,
        message: String = ""
    ): SystemActionOutcome {
        if (durationSeconds <= 0) {
            return SystemActionOutcome(false, "Tell me how long the timer should be.")
        }
        if (durationSeconds > 86_400) return SystemActionOutcome(false, "A timer can run for 24 hours at most. I can set an alarm instead.")

        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, durationSeconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (message.isNotBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            context.startActivity(intent)
            SystemActionOutcome(true, "Timer set for ${formatDuration(durationSeconds)}.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't find a Clock app to start that timer.")
        }
    }

    fun setFlashlight(context: Context, enabled: Boolean): SystemActionOutcome {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return SystemActionOutcome(false, "Camera flashlight service is unavailable.")

            val flashCameraId = cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val isBack = chars.get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
                hasFlash && isBack
            } ?: cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return SystemActionOutcome(false, "No flashlight was found on this device.")

            cameraManager.setTorchMode(flashCameraId, enabled)
            SystemActionOutcome(true, if (enabled) "Flashlight turned on." else "Flashlight turned off.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't change the flashlight right now.")
        }
    }

    /**
     * Every contact whose name matches [query], best match first, de-duplicated by number.
     * Ranking: exact name, then name starting with the query, then a word starting with it,
     * then any substring match.
     */
    fun findContacts(context: Context, query: String, limit: Int = 8): List<ResolvedContact> {
        val trimmed = query.trim()
        if (trimmed.isBlank() || !hasPermission(context, Manifest.permission.READ_CONTACTS)) return emptyList()
        val lower = trimmed.lowercase(Locale.ROOT)
        val found = linkedMapOf<String, Pair<Int, ResolvedContact>>()
        return try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$trimmed%"),
                null
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol)?.trim().orEmpty()
                    val number = cursor.getString(numCol)?.trim().orEmpty()
                    if (name.isBlank() || number.isBlank()) continue
                    val digits = number.filter { it.isDigit() }.takeLast(10)
                    if (digits.isBlank()) continue
                    val nameLower = name.lowercase(Locale.ROOT)
                    val rank = when {
                        nameLower == lower -> 0
                        nameLower.startsWith(lower) -> 1
                        nameLower.split(' ', '.', '-').any { it.startsWith(lower) } -> 2
                        else -> 3
                    }
                    val key = "${nameLower}|$digits"
                    if (key !in found) found[key] = rank to ResolvedContact(name, number)
                }
            }
            found.values.sortedWith(compareBy({ it.first }, { it.second.displayName.length }))
                .map { it.second }
                .take(limit)
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Starts or stops the phone's built-in screen recorder through its Quick Settings tile
     * (there is no public API for it). Confirms the "Start" dialog some ROMs show.
     */
    suspend fun toggleScreenRecording(context: Context, start: Boolean): SystemActionOutcome {
        val svc = FreakyAccessibilityService.instance
            ?: return SystemActionOutcome(false, "Turn on Freaky Device Control so I can use the screen recorder.")
        val tileWords = listOf("screen record", "screen recording", "screen recorder", "record screen", "screenrecord")
        svc.performGlobal("quick_settings")
        delay(900L)
        repeat(3) { page ->
            val snap = svc.captureScreenState(140)
            val tile = snap.elements.firstOrNull { el ->
                val l = el.label.lowercase(Locale.ROOT)
                tileWords.any { l.contains(it) }
            }
            if (tile != null) {
                svc.clickNode(tile)
                delay(1100L)
                if (start) {
                    // Some recorders ask first ("Start recording?").
                    svc.findAndClickLabel(listOf("start recording", "start now", "start"), timeoutMs = 1500L)
                }
                delay(300L)
                svc.performGlobal("back")
                return SystemActionOutcome(true, if (start) "Screen recording started." else "Screen recording stopped.")
            }
            // Tile may be on the next Quick Settings page.
            svc.scroll("right")
            delay(500L)
        }
        svc.performGlobal("back")
        return SystemActionOutcome(false, "I couldn't find the Screen recording tile in Quick Settings.")
    }

    /**
     * Opens a chat app, shows its unread chats and summarises them from the chat list
     * (who wrote and the gist), without opening each conversation.
     */
    suspend fun summarizeUnreadInApp(
        context: Context,
        appName: String,
        appMatcher: FreakyAppMatcher,
        appManager: FreakyAppManager,
        apiKey: String,
        backupApiKey: String,
        onProgress: (String) -> Unit = {}
    ): SystemActionOutcome {
        val svc = FreakyAccessibilityService.instance
            ?: return SystemActionOutcome(false, "Turn on Freaky Device Control so I can read your chats.")
        // "Messages" means the SMS app, not whatever the default messaging app is (often WhatsApp).
        val smsPackages = listOf("com.google.android.apps.messaging", "com.android.mms", "com.vivo.mms", "com.samsung.android.messaging")
        val app = if (appName == "messages") {
            appManager.getInstalledApps().firstOrNull { it.packageName in smsPackages }
                ?: appManager.getInstalledApps().firstOrNull { it.name.equals("Messages", ignoreCase = true) }
        } else {
            appMatcher.match(appName).apps.firstOrNull()
        } ?: return SystemActionOutcome(false, "I couldn't find $appName on your phone.")
        svc.showStatusOverlay("Step 1", "Opening ${app.name}…")
        onProgress("Step 1: Opening ${app.name}…")
        if (!appManager.launchApp(app)) {
            svc.hideStatusOverlay(false)
            return SystemActionOutcome(false, "I couldn't open ${app.name}.")
        }
        delay(1700L)
        svc.showStatusOverlay("Step 2", "Finding unread chats…")
        onProgress("Step 2: Finding unread chats…")
        // WhatsApp and many chat apps have an "Unread" filter chip.
        svc.findAndClickLabel(listOf("unread"), timeoutMs = 1200L)
        delay(900L)
        svc.showStatusOverlay("Step 3", "Reading the chat list…")
        onProgress("Step 3: Reading the chat list…")
        // Unread chats sit at the top of the list: read the screen as it opens, no scrolling.
        val screenText = svc.captureScreenState(140).summary
        val summary = FreakyGeminiClient.summarizeChatList(app.name, screenText, apiKey, backupApiKey)
        svc.hideStatusOverlay(summary != null)
        summary
            ?: return SystemActionOutcome(false, "I opened ${app.name} but couldn't summarise the chats.")
        return SystemActionOutcome(true, summary)
    }

    /**
     * Opens the phone's System update screen directly (no Settings search) and reads the
     * result. Returns success=false if the screen can't be opened, so the agent can try.
     */
    suspend fun checkSystemUpdate(
        context: Context,
        apiKey: String,
        backupApiKey: String,
        onProgress: (String) -> Unit = {}
    ): SystemActionOutcome {
        val svc = FreakyAccessibilityService.instance
            ?: return SystemActionOutcome(false, "Turn on Freaky Device Control first.")
        svc.showStatusOverlay("Step 1", "Opening System update…")
        onProgress("Step 1: Opening System update…")
        // The standard intent first, then the updater apps of common brands
        // (vivo/iQOO, Samsung, Xiaomi, OPPO/realme/OnePlus, Motorola, Huawei, Google).
        val updaterPackages = listOf(
            "com.bbk.updater", "com.wssyncmldm", "com.sec.android.soagent", "com.android.updater",
            "com.oplus.ota", "com.oppo.ota", "com.coloros.sau", "com.oneplus.opbackup",
            "com.motorola.ccc.ota", "com.huawei.android.hwouc"
        )
        val candidates = (listOf(Intent("android.settings.SYSTEM_UPDATE_SETTINGS")) +
            updaterPackages
                .mapNotNull { context.packageManager.getLaunchIntentForPackage(it) })
        var opened = false
        for (intent in candidates) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                opened = true
                break
            } catch (_: Exception) {
            }
        }
        if (!opened) {
            svc.hideStatusOverlay()
            return SystemActionOutcome(false, "No direct update screen.")
        }
        // Let the updater finish its own check.
        svc.showStatusOverlay("Step 2", "Checking for updates…")
        onProgress("Step 2: Checking for updates…")
        var text = ""
        for (attempt in 0 until 6) {
            delay(1200L)
            text = svc.captureScreenState(80).summary
            val lower = text.lowercase(Locale.ROOT)
            val settled = listOf("latest", "up to date", "download", "install", "available", "new version")
                .any { lower.contains(it) } && !lower.contains("checking")
            if (settled) break
        }
        val shot = svc.captureScreenshotBase64()?.base64Jpeg
        svc.showStatusOverlay("Step 3", "Reading the result…")
        val answer = FreakyGeminiClient.summarizeScreen(
            "This is the phone's System update page. Tell the user whether an update is available (and its version if shown).",
            text, apiKey, backupApiKey, screenshotBase64 = shot
        )
        // When this fails the task goes on another way, so the island just stays.
        if (answer != null) svc.hideStatusOverlay(true) else svc.hideStatusOverlay()
        answer ?: return SystemActionOutcome(false, "Couldn't read the update screen.")
        return SystemActionOutcome(true, answer)
    }

    const val WHATSAPP_SELF_CHAT_GOAL =
        "Open the user's OWN WhatsApp chat (the chat with themselves). In WhatsApp tap the search bar " +
            "and type \"You\"; open the chat whose name ends with \"(You)\" or is labelled \"Message yourself\". " +
            "A group (even one named just \"You\") is the WRONG chat: go back and pick the right one. " +
            "Return done the moment that chat is open. Do not type or send anything."

    /**
     * Opens the WhatsApp chat with the user's own number - the "(You)" / "Message yourself" chat -
     * via wa.me, when Freaky knows that number from memory ("my number is ..."). Returns
     * success=false when the number is unknown so the caller can fall back to UI automation.
     */
    fun openWhatsAppSelfChat(context: Context): SystemActionOutcome {
        val store = FreakyMemoryStore(context)
        val raw = listOf("phone number", "number", "mobile number", "mobile", "phone", "whatsapp number", "my number")
            .firstNotNullOfOrNull { key -> store.recall(key)?.takeIf { v -> v.count { it.isDigit() } >= 10 } }
            ?: return SystemActionOutcome(false, "Own number unknown.")
        var digits = raw.filter { it.isDigit() }
        if (digits.length == 10) digits = "91$digits"
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkgName ->
            try {
                context.packageManager.getPackageInfo(pkgName, 0)
                true
            } catch (_: Exception) {
                false
            }
        } ?: return SystemActionOutcome(false, "WhatsApp is not installed.")
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits")).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            SystemActionOutcome(true, "Opened your own chat in WhatsApp.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "Couldn't open WhatsApp directly.")
        }
    }

    fun resolveContact(context: Context, query: String): ResolvedContact? {
        val trimmed = query.trim()
        if (trimmed.isBlank() || !hasPermission(context, Manifest.permission.READ_CONTACTS)) {
            return null
        }

        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%$trimmed%")

        return try {
            context.contentResolver.query(uri, projection, selection, args, null)?.use { cursor ->
                val nameCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                var bestMatch: ResolvedContact? = null
                val lowerQuery = trimmed.lowercase(Locale.ROOT)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol)?.trim().orEmpty()
                    val number = cursor.getString(numCol)?.trim().orEmpty()
                    if (number.isBlank()) continue
                    if (name.lowercase(Locale.ROOT) == lowerQuery) {
                        return ResolvedContact(name, number)
                    }
                    if (bestMatch == null) {
                        bestMatch = ResolvedContact(name.ifBlank { trimmed }, number)
                    }
                }
                bestMatch
            }
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun dialNumber(
        context: Context,
        phoneNumber: String,
        contactQuery: String = ""
    ): SystemActionOutcome {
        var resolvedName = contactQuery.trim()
        var targetNumber = phoneNumber.trim()

        if (targetNumber.isBlank() && resolvedName.isNotBlank()) {
            if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) {
                return SystemActionOutcome(
                    false,
                    "Grant Contacts permission in Settings so I can look up $resolvedName, or say the phone number."
                )
            }
            val contact = resolveContact(context, resolvedName)
                ?: return SystemActionOutcome(false, "I couldn't find $resolvedName in your contacts.")
            resolvedName = contact.displayName
            targetNumber = contact.phoneNumber
        }

        val cleaned = targetNumber.replace(Regex("""[^\d+*#]"""), "")
        if (cleaned.isBlank()) {
            return SystemActionOutcome(false, "Tell me the phone number or contact name to call.")
        }

        val canCallDirectly = hasPermission(context, Manifest.permission.CALL_PHONE)
        val action = if (canCallDirectly) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(cleaned)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val targetLabel = if (resolvedName.isNotBlank()) "$resolvedName ($cleaned)" else cleaned

        return try {
            context.startActivity(intent)
            SystemActionOutcome(
                true,
                if (canCallDirectly) "Calling $targetLabel." else "Opening dialer for $targetLabel."
            )
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't start the phone call.")
        }
    }

    fun composeSms(
        context: Context,
        phoneNumber: String,
        message: String = "",
        contactQuery: String = ""
    ): SystemActionOutcome {
        var resolvedName = contactQuery.trim()
        var targetNumber = phoneNumber.trim()

        if (targetNumber.isBlank() && resolvedName.isNotBlank()) {
            if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) {
                return SystemActionOutcome(
                    false,
                    "Grant Contacts permission in Settings so I can message $resolvedName, or say the number."
                )
            }
            val contact = resolveContact(context, resolvedName)
                ?: return SystemActionOutcome(false, "I couldn't find $resolvedName in your contacts.")
            resolvedName = contact.displayName
            targetNumber = contact.phoneNumber
        }

        val cleaned = targetNumber.replace(Regex("""[^\d+]"""), "")
        if (cleaned.isBlank()) {
            return SystemActionOutcome(false, "Tell me the contact name or number for the SMS.")
        }

        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$cleaned")).apply {
            if (message.isNotBlank()) {
                putExtra("sms_body", message)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val targetLabel = if (resolvedName.isNotBlank()) "$resolvedName ($cleaned)" else cleaned

        return try {
            context.startActivity(intent)
            SystemActionOutcome(true, "Opening SMS composer for $targetLabel.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't open your SMS app.")
        }
    }

    fun composeEmail(
        context: Context,
        recipient: String,
        subject: String = "",
        body: String = ""
    ): SystemActionOutcome {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(recipient.trim())}")).apply {
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            SystemActionOutcome(
                true,
                if (recipient.isNotBlank()) "Opening email draft to ${recipient.trim()}." else "Opening email composer."
            )
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't find an email app.")
        }
    }

    suspend fun openQrScanner(context: Context): SystemActionOutcome {
        val service = FreakyAccessibilityService.instance
        if (service == null) {
            return SystemActionOutcome(
                false,
                FreakyAutomationAgent.CONTROL_OFF
            )
        }
        service.performGlobal("quick_settings")
        delay(320L)
        val clicked = service.findAndClickLabel(
            candidateLabels = listOf("Scan code", "QR scanner", "Scan QR", "QR code", "Scanner"),
            timeoutMs = 1800L
        )
        return if (clicked) {
            SystemActionOutcome(true, "Opening Scan code.")
        } else {
            service.performGlobal("back")
            SystemActionOutcome(false, "I couldn't find the Scan code tile in Control Centre.")
        }
    }

    suspend fun getConnectedWifiInfo(context: Context): SystemActionOutcome {
        // ConnectivityService throws SecurityException when ACCESS_NETWORK_STATE is absent
        // or revoked by the OEM, which would otherwise crash the whole app.
        val onWifi = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.getNetworkCapabilities(cm.activeNetwork)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } catch (_: Exception) {
            null
        }
        if (onWifi == false) {
            return SystemActionOutcome(true, "Wi-Fi is not connected right now.")
        }

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val rawSsid = try {
            wifiManager?.connectionInfo?.ssid?.trim()?.removeSurrounding("\"")
        } catch (_: Exception) {
            null
        }
        if (!rawSsid.isNullOrBlank() &&
            !rawSsid.equals("<unknown ssid>", ignoreCase = true)
        ) {
            return SystemActionOutcome(true, "Connected to Wi-Fi: $rawSsid.")
        }

        val service = FreakyAccessibilityService.instance
        if (service != null) {
            // 1. Quick Settings tile: cheapest, barely disturbs the screen.
            service.performGlobal("quick_settings")
            delay(300L)
            val tileLabel = service.findNodeLabelContaining(
                substrings = listOf("Wi-Fi-Connected", "Wi-Fi", "WLAN"),
                timeoutMs = 1800L
            )
            service.performGlobal("back")
            if (!tileLabel.isNullOrBlank()) {
                val parsed = parseWifiNameFromTileLabel(tileLabel)
                if (parsed.isNotBlank()) {
                    return SystemActionOutcome(true, "Connected to Wi-Fi: $parsed.")
                }
            }

            // 2. Open Wi-Fi settings, read the connected row, come straight back.
            val rowLabel = readLabelFromScreen(
                context = context,
                settingsAction = Settings.ACTION_WIFI_SETTINGS,
                matchSubstrings = listOf(",connected")
            )
            val ssid = rowLabel?.let { parseWifiNameFromSettingsRow(it) }.orEmpty()
            if (ssid.isNotBlank()) {
                return SystemActionOutcome(true, "Connected to Wi-Fi: $ssid.")
            }
        }

        openSettingsPage(context, "wifi")
        return SystemActionOutcome(
            true,
            "Wi-Fi is connected. Opened Wi-Fi settings because Android hid the network name."
        )
    }

    /**
     * Opens a Settings screen, reads one matching label off it, then returns to Freaky.
     * Used for facts Android will not expose through an API, so the user gets the answer
     * in the chat instead of being dumped on a Settings page.
     */
    private suspend fun readLabelFromScreen(
        context: Context,
        settingsAction: String,
        matchSubstrings: List<String>,
        timeoutMs: Long = 2600L
    ): String? {
        val service = FreakyAccessibilityService.instance ?: return null
        if (!openSettingsPageFallbackIntent(context, settingsAction)) return null
        delay(650L)
        val label = service.findNodeLabelContaining(matchSubstrings, timeoutMs)
        returnToFreaky(context)
        return label
    }

    /** Brings Freaky's own window back to the front after a detour through another app. */
    fun returnToFreaky(context: Context) {
        try {
            val intent = context.packageManager
                .getLaunchIntentForPackage(context.packageName)
                ?.apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                } ?: return
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    /**
     * vivo Wi-Fi settings renders the connected row as one composite description:
     * "HomeNet,Wi-Fi,Secure network. 2.4G network. Signal strength: 4 bars/4 bars.,Connected (tap to share)"
     * The SSID is the field before the first comma.
     */
    internal fun parseWifiNameFromSettingsRow(label: String): String {
        if (!label.contains(",connected", ignoreCase = true)) return ""
        val candidate = label.substringBefore(',').trim()
        if (candidate.isBlank() || candidate.contains("connected", ignoreCase = true)) return ""
        return candidate
    }

    internal fun parseWifiNameFromTileLabel(label: String): String {
        // Vivo Control Centre format: "Wi-Fi-ConnectedHomeNet-Signal strength: 4 bars of 4 bars"
        val vivoMatch = Regex("""Wi-?Fi-Connected(.+?)(?:-Signal|$)""", RegexOption.IGNORE_CASE)
            .find(label)
        if (vivoMatch != null) {
            return vivoMatch.groupValues[1].trim()
        }
        val clean = label
            .replace(Regex("""Wi-?Fi|WLAN|Connected|,|Signal strength.*""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return clean
    }

    fun searchInYouTubeApp(
        context: Context,
        query: String,
        appManager: FreakyAppManager = FreakyAppManager(context)
    ): SystemActionOutcome {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            return SystemActionOutcome(false, "Tell me what to search on YouTube.")
        }

        val installed = appManager.getInstalledApps()
        val preferredVideoPkg = FreakyPreferenceManager(context).getPreferredPackage("video")
        val candidateApps = buildList {
            preferredVideoPkg?.let { pkg ->
                installed.firstOrNull { it.packageName == pkg && it.packageName.contains("youtube", true) }
                    ?.let { add(it) }
            }
            installed.filter {
                (it.name.contains("youtube", ignoreCase = true) ||
                    it.packageName.contains("youtube", ignoreCase = true)) &&
                    !it.name.contains("music", ignoreCase = true) &&
                    !it.packageName.contains("music", ignoreCase = true)
            }.sortedBy { app ->
                when (app.packageName) {
                    "app.morphe.android.youtube" -> 0
                    "com.google.android.youtube" -> 1
                    else -> 2
                }
            }.forEach { app ->
                if (none { it.packageName == app.packageName }) add(app)
            }
        }

        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val targetUri = Uri.parse("https://www.youtube.com/results?search_query=$encoded")

        for (ytApp in candidateApps) {
            val viewInYtIntent = Intent(Intent.ACTION_VIEW, targetUri).apply {
                setPackage(ytApp.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(viewInYtIntent)
                return SystemActionOutcome(true, "Searching \"$trimmed\" in ${ytApp.name}.")
            } catch (_: Exception) {
            }

            val searchIntent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage(ytApp.packageName)
                putExtra("query", trimmed)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(searchIntent)
                return SystemActionOutcome(true, "Searching \"$trimmed\" in ${ytApp.name}.")
            } catch (_: Exception) {
            }
        }

        return webSearchOrOpenUrl(context, targetUri.toString())
    }

    fun webSearchOrOpenUrl(
        context: Context,
        queryOrUrl: String,
        appHint: String = "",
        appMatcher: FreakyAppMatcher? = null
    ): SystemActionOutcome {
        val trimmed = queryOrUrl.trim()
        if (trimmed.isBlank()) {
            return SystemActionOutcome(false, "Tell me what you want to search or open.")
        }

        val looksLikeUrl = trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            (!trimmed.contains(' ') && trimmed.contains('.') && trimmed.length > 3)

        val targetUri = if (looksLikeUrl) {
            val normalized = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                trimmed
            } else {
                "https://$trimmed"
            }
            Uri.parse(normalized)
        } else {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            Uri.parse("https://www.google.com/search?q=$encoded")
        }

        val targetPackage = if (appHint.isNotBlank() && appMatcher != null) {
            appMatcher.match(appHint).apps.firstOrNull()?.packageName
        } else {
            null
        }

        val intent = Intent(Intent.ACTION_VIEW, targetUri).apply {
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val appSuffix = if (!targetPackage.isNullOrBlank()) " in ${appHint.trim()}" else ""
            SystemActionOutcome(
                true,
                if (looksLikeUrl) "Opening $trimmed$appSuffix." else "Searching the web for \"$trimmed\"$appSuffix."
            )
        } catch (_: Exception) {
            if (!targetPackage.isNullOrBlank()) {
                return try {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, targetUri).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    )
                    SystemActionOutcome(true, "Opening $trimmed.")
                } catch (_: Exception) {
                    SystemActionOutcome(false, "I couldn't open a web browser.")
                }
            }
            SystemActionOutcome(false, "I couldn't open a web browser.")
        }
    }

    fun createCalendarEvent(
        context: Context,
        title: String,
        location: String = "",
        description: String = "",
        startMillis: Long = -1L
    ): SystemActionOutcome {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            if (title.isNotBlank()) putExtra(CalendarContract.Events.TITLE, title)
            if (location.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            if (description.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, description)
            if (startMillis > 0L) {
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMillis + 60L * 60L * 1000L)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val label = title.ifBlank { "new event" }
            SystemActionOutcome(true, "Opening Calendar to add \"$label\".")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't open a Calendar app.")
        }
    }

    fun openCamera(context: Context, videoMode: Boolean = false): SystemActionOutcome {
        val action = if (videoMode) {
            MediaStore.ACTION_VIDEO_CAPTURE
        } else {
            MediaStore.ACTION_IMAGE_CAPTURE
        }
        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            SystemActionOutcome(true, if (videoMode) "Opening camera for video." else "Opening camera.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't launch the camera.")
        }
    }

    /**
     * Sets a volume and returns where it really ended up. vivo's per-app volume and Android 17's
     * audio rules can silently ignore the call, so then move the slider in Sound settings instead.
     */
    private suspend fun moveVolume(context: Context, audio: AudioManager, stream: Int, target: Int): Int {
        audio.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
        delay(80L)
        if (audio.getStreamVolume(stream) == target) return target

        val slider = when (stream) {
            AudioManager.STREAM_MUSIC -> "Media"
            AudioManager.STREAM_RING -> "Ringtone"
            AudioManager.STREAM_NOTIFICATION -> "Notifications"
            AudioManager.STREAM_ALARM -> "Alarm"
            else -> return audio.getStreamVolume(stream)
        }
        val service = FreakyAccessibilityService.instance ?: return audio.getStreamVolume(stream)
        context.startActivity(
            Intent(Settings.ACTION_SOUND_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        service.setSlider(slider, target.toFloat() / audio.getStreamMaxVolume(stream).coerceAtLeast(1)) {
            audio.getStreamVolume(stream) == target
        }
        service.performGlobal("back")
        return audio.getStreamVolume(stream)
    }

    private fun blocked(streamLabel: String) =
        SystemActionOutcome(false, "Your phone blocked the $streamLabel volume change. Try the volume keys.")

    /** Part of the RAM is held back for the hardware, so the total is rounded up to the size it was sold as. */
    internal fun ramInGb(total: Long, advertised: Long): Int {
        val gb = maxOf(total, advertised) / 1_073_741_824.0
        return listOf(1, 2, 3, 4, 6, 8, 12, 16, 18, 24, 32).firstOrNull { gb <= it + 0.05 } ?: Math.ceil(gb).toInt()
    }

    /** Facts about this phone, read directly instead of asking the AI or opening Settings. */
    fun deviceInfo(context: Context, what: String): SystemActionOutcome = when (what) {
        "battery" -> {
            val status = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = status?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = status?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            val charging = (status?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            if (level < 0) SystemActionOutcome(false, "I couldn't read the battery level.")
            else SystemActionOutcome(true, "Battery is at ${level * 100 / scale.coerceAtLeast(1)}%${if (charging) " and plugged in" else ""}.")
        }
        "ram" -> {
            val m = android.app.ActivityManager.MemoryInfo()
            context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(m)
            val advertised = if (android.os.Build.VERSION.SDK_INT >= 34) m.advertisedMem else 0L
            SystemActionOutcome(true, "Your phone has ${ramInGb(m.totalMem, advertised)} GB of RAM.")
        }
        "storage" -> {
            val free = android.os.StatFs(android.os.Environment.getDataDirectory().path).availableBytes
            SystemActionOutcome(true, "${android.text.format.Formatter.formatShortFileSize(context, free)} is free.")
        }
        "alarm" -> {
            val next = (context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager)?.nextAlarmClock?.triggerTime
            SystemActionOutcome(
                true,
                if (next == null) "You have no alarm set."
                else "Your next alarm is ${java.text.SimpleDateFormat("EEEE 'at' h:mm a", Locale.ENGLISH).format(java.util.Date(next))}."
            )
        }
        "android" -> SystemActionOutcome(true, "You're on Android ${android.os.Build.VERSION.RELEASE}.")
        "model" -> SystemActionOutcome(true, "This is a ${phoneName()}.")
        else -> {
            val setting = what.removePrefix("state:")
            when (readToggleState(context, setting)) {
                true -> SystemActionOutcome(true, "${toggleName(setting)} is on.")
                false -> SystemActionOutcome(true, "${toggleName(setting)} is off.")
                null -> SystemActionOutcome(false, "I can't read whether ${toggleName(setting)} is on.")
            }
        }
    }

    fun phoneName(): String {
        val maker = android.os.Build.MANUFACTURER.orEmpty()
        val model = android.os.Build.MODEL.orEmpty()
        return if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model"
    }

    suspend fun adjustVolume(
        context: Context,
        streamName: String = "media",
        operation: String = "up",
        levelPercent: Int = -1
    ): SystemActionOutcome {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return SystemActionOutcome(false, "Audio service is unavailable.")

        val streamType = when (streamName.trim().lowercase(Locale.ROOT)) {
            "ring", "ringer", "call_ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification", "notifications" -> AudioManager.STREAM_NOTIFICATION
            "voice", "call" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        val streamLabel = when (streamType) {
            AudioManager.STREAM_RING -> "Ring"
            AudioManager.STREAM_ALARM -> "Alarm"
            AudioManager.STREAM_NOTIFICATION -> "Notification"
            AudioManager.STREAM_VOICE_CALL -> "Call"
            else -> "Media"
        }

        val maxVol = audioManager.getStreamMaxVolume(streamType).coerceAtLeast(1)
        val flags = AudioManager.FLAG_SHOW_UI

        return try {
            when (operation.trim().lowercase(Locale.ROOT)) {
                "mute", "off" -> {
                    audioManager.adjustStreamVolume(streamType, AudioManager.ADJUST_MUTE, flags)
                    if (audioManager.isStreamMute(streamType) || moveVolume(context, audioManager, streamType, 0) == 0) {
                        SystemActionOutcome(true, "$streamLabel volume muted.")
                    } else {
                        blocked(streamLabel)
                    }
                }
                "unmute", "on" -> {
                    audioManager.adjustStreamVolume(streamType, AudioManager.ADJUST_UNMUTE, flags)
                    if (audioManager.isStreamMute(streamType)) blocked(streamLabel)
                    else SystemActionOutcome(true, "$streamLabel volume unmuted.")
                }
                else -> {
                    val current = audioManager.getStreamVolume(streamType)
                    val step = (maxVol / 7).coerceAtLeast(1)
                    val op = operation.trim().lowercase(Locale.ROOT)
                    val target = when (op) {
                        "max", "full" -> maxVol
                        "set" -> ((levelPercent.coerceIn(0, 100) / 100f) * maxVol).roundToInt()
                        "down", "decrease", "lower" -> current - step
                        else -> current + step
                    }.coerceIn(0, maxVol)
                    val now = moveVolume(context, audioManager, streamType, target)
                    val pct = if (op == "set" && now == target) levelPercent.coerceIn(0, 100)
                    else ((now.toFloat() / maxVol) * 100f).roundToInt()
                    when {
                        now != target && now == current -> blocked(streamLabel)
                        op == "set" || op == "max" || op == "full" ->
                            SystemActionOutcome(true, "$streamLabel volume set to $pct%.")
                        target < current -> SystemActionOutcome(true, "$streamLabel volume decreased to $pct%.")
                        target > current -> SystemActionOutcome(true, "$streamLabel volume increased to $pct%.")
                        else -> SystemActionOutcome(true, "$streamLabel volume is already at $pct%.")
                    }
                }
            }
        } catch (_: SecurityException) {
            FreakySwitches.blocked(context, FreakySwitches.DND)?.let { return it }
            openNotificationPolicySettings(context)
            SystemActionOutcome(
                false,
                "Grant Do Not Disturb access so Freaky can mute or change ringer volume."
            )
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't change the $streamLabel volume.")
        }
    }

    fun setRingerMode(context: Context, mode: String): SystemActionOutcome {
        FreakySwitches.blocked(context, FreakySwitches.DND)?.let { return it }
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return SystemActionOutcome(false, "Audio service is unavailable.")

        val targetMode = when (mode.trim().lowercase(Locale.ROOT)) {
            "silent", "mute" -> AudioManager.RINGER_MODE_SILENT
            "vibrate", "vibration" -> AudioManager.RINGER_MODE_VIBRATE
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        val label = when (targetMode) {
            AudioManager.RINGER_MODE_SILENT -> "Silent"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
            else -> "Ring"
        }

        if (targetMode == AudioManager.RINGER_MODE_SILENT && !hasDndAccess(context)) {
            openNotificationPolicySettings(context)
            return SystemActionOutcome(
                false,
                "Grant Do Not Disturb access on the screen that just opened so Freaky can set Silent mode."
            )
        }

        return try {
            audioManager.ringerMode = targetMode
            SystemActionOutcome(true, "Sound mode set to $label.")
        } catch (_: SecurityException) {
            openNotificationPolicySettings(context)
            SystemActionOutcome(
                false,
                "Grant Do Not Disturb access so Freaky can change sound mode."
            )
        }
    }

    fun setDoNotDisturb(context: Context, enabled: Boolean): SystemActionOutcome {
        FreakySwitches.blocked(context, FreakySwitches.DND)?.let { return it }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return SystemActionOutcome(false, "Notification service is unavailable.")

        if (!nm.isNotificationPolicyAccessGranted) {
            openNotificationPolicySettings(context)
            return SystemActionOutcome(
                false,
                "Grant Do Not Disturb access on the screen that opened so Freaky can toggle Do Not Disturb."
            )
        }

        return try {
            val filter = if (enabled) {
                NotificationManager.INTERRUPTION_FILTER_PRIORITY
            } else {
                NotificationManager.INTERRUPTION_FILTER_ALL
            }
            nm.setInterruptionFilter(filter)
            SystemActionOutcome(
                true,
                if (enabled) "Do Not Disturb turned on." else "Do Not Disturb turned off."
            )
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't change Do Not Disturb right now.")
        }
    }

    fun setBrightness(
        context: Context,
        operation: String = "set",
        levelPercent: Int = 50
    ): SystemActionOutcome {
        FreakySwitches.blocked(context, FreakySwitches.SYSTEM)?.let { return it }
        if (!Settings.System.canWrite(context)) {
            openWriteSettingsPermission(context)
            return SystemActionOutcome(
                false,
                "Enable 'Allow modifying system settings' for Freaky on the screen that opened."
            )
        }

        val resolver = context.contentResolver
        return try {
            val op = operation.trim().lowercase(Locale.ROOT)
            if (op == "auto") {
                Settings.System.putInt(
                    resolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                )
                return SystemActionOutcome(true, "Adaptive brightness turned on.")
            }

            Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val current = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val target = when (op) {
                "up", "increase" -> (current + 45).coerceAtMost(255)
                "down", "decrease" -> (current - 45).coerceAtLeast(15)
                "max", "full" -> 255
                "min", "low" -> 20
                else -> ((levelPercent.coerceIn(5, 100) / 100f) * 255f).roundToInt().coerceIn(10, 255)
            }
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, target)
            val pct = ((target / 255f) * 100f).roundToInt()
            SystemActionOutcome(true, "Screen brightness set to $pct%.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't change the screen brightness.")
        }
    }

    fun controlMedia(context: Context, action: String): SystemActionOutcome {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return SystemActionOutcome(false, "Audio service is unavailable.")

        val (keyCode, label) = when (action.trim().lowercase(Locale.ROOT)) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY to "Resumed media playback."
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE to "Paused media playback."
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT to "Skipped to the next track."
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS to "Went to the previous track."
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP to "Stopped media playback."
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "Toggled media playback."
        }

        return try {
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            SystemActionOutcome(true, label)
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't control media playback right now.")
        }
    }

    fun executeGlobalAction(context: Context, action: String): SystemActionOutcome {
        val service = FreakyAccessibilityService.instance
            ?: run {
                return SystemActionOutcome(
                    false,
                    FreakyAutomationAgent.CONTROL_OFF
                )
            }

        val success = service.performGlobal(action)
        return if (success) {
            SystemActionOutcome(true, "Executed ${action.replace('_', ' ')}.")
        } else {
            SystemActionOutcome(false, "This device doesn't support global action '$action'.")
        }
    }

    fun openSettingsPage(context: Context, target: String): SystemActionOutcome {
        val normalized = target.trim().lowercase(Locale.ROOT)
        val area = if (normalized.startsWith("developer")) "Developer options" else FreakyGuard.areaIn(normalized.replace('_', ' '))
        if (area != null) return SystemActionOutcome(false, FreakyGuard.message(area))
        val action = when (normalized) {
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "wifi", "wi-fi", "wlan" -> Settings.ACTION_WIFI_SETTINGS
            "internet", "connectivity" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            } else {
                Settings.ACTION_WIFI_SETTINGS
            }
            "data_usage", "data usage", "internet_usage" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Settings.ACTION_DATA_USAGE_SETTINGS
            } else {
                Settings.ACTION_WIRELESS_SETTINGS
            }
            "mobile_data", "cellular", "data", "sim" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "hotspot", "tethering" -> Settings.ACTION_WIRELESS_SETTINGS
            "airplane", "airplane_mode", "flight" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "nfc" -> Settings.ACTION_NFC_SETTINGS
            "display", "brightness", "dark_mode", "auto_rotate" -> Settings.ACTION_DISPLAY_SETTINGS
            "extra_dim", "extra dim", "reduce_bright_colors" -> "android.settings.REDUCE_BRIGHT_COLORS_SETTINGS"
            "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "battery_saver" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "security", "privacy" -> Settings.ACTION_SECURITY_SETTINGS
            "notification_history" -> "android.settings.NOTIFICATION_HISTORY"
            "notifications", "dnd" -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            "date", "time", "date_time" -> Settings.ACTION_DATE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }

        return try {
            val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(intent)
            SystemActionOutcome(true, "Opening ${normalized.replace('_', ' ')} settings.")
        } catch (_: Exception) {
            val fallbackAction = when (normalized) {
                "notification_history" -> Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS
                "extra_dim", "extra dim", "reduce_bright_colors" -> Settings.ACTION_DISPLAY_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            try {
                context.startActivity(
                    Intent(fallbackAction).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                )
                SystemActionOutcome(true, "Opening ${normalized.replace('_', ' ')} settings.")
            } catch (_: Exception) {
                SystemActionOutcome(false, "I couldn't open Settings.")
            }
        }
    }

    fun countDeviceImages(context: Context): SystemActionOutcome {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (!hasPermission(context, perm)) {
            return SystemActionOutcome(
                false,
                "Grant Photos & Images access in Settings so I can count the images on your mobile."
            )
        }
        return try {
            val count = context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                null,
                null,
                null
            )?.use { it.count } ?: 0
            SystemActionOutcome(true, "You have $count images on your phone.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't read the image count from storage.")
        }
    }

    /**
     * Toggles protected Android device settings (Bluetooth, Wi-Fi, Mobile Data, Hotspot,
     * Airplane Mode, Auto-Rotate, Location, Battery Saver, Dark Mode) using direct OS APIs
     * where allowed, or Accessibility-assisted Settings toggling with automatic return to Freaky.
     */
    private fun toggleName(setting: String) = when (setting) {
        "wifi", "wi-fi", "wlan" -> "Wi-Fi"
        "nfc" -> "NFC"
        else -> setting.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    /** The phone's real state for a toggle, or null when apps can't read it. */
    internal fun readToggleState(context: Context, setting: String): Boolean? = try {
        when (setting) {
            "bluetooth" -> readBluetoothEnabled(context)
            "wifi", "wi-fi", "wlan" ->
                (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.isWifiEnabled
            "airplane", "airplane_mode" -> readGlobalBool(context, Settings.Global.AIRPLANE_MODE_ON)
            "location", "gps" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                (context.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager)?.isLocationEnabled
            } else {
                null
            }
            "nfc" -> android.nfc.NfcAdapter.getDefaultAdapter(context)?.isEnabled
            "battery_saver", "power_saving" ->
                (context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isPowerSaveMode
            "auto_rotate", "autorotate", "rotation" ->
                Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, -1).takeIf { it >= 0 }?.let { it == 1 }
            "extra_dim", "reduce_bright_colors" -> readSecureBool(context, "reduce_bright_colors_activated")
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    /** Switches a setting, then checks the phone really changed; tries once more, else says so. */
    suspend fun toggleDeviceSetting(
        context: Context,
        settingName: String,
        enabled: Boolean
    ): SystemActionOutcome {
        val setting = settingName.trim().lowercase(Locale.ROOT)
        val name = toggleName(setting)
        val stateWord = if (enabled) "on" else "off"
        val before = readToggleState(context, setting) ?: return toggleOnce(context, settingName, enabled)
        if (before == enabled) return SystemActionOutcome(true, "$name is already $stateWord.")
        repeat(2) {
            val outcome = toggleOnce(context, settingName, enabled)
            if (!outcome.success || FreakyAccessibilityService.instance == null) return outcome
            repeat(12) {
                if (readToggleState(context, setting) == enabled) {
                    return SystemActionOutcome(true, "$name turned $stateWord.")
                }
                delay(200L)
            }
        }
        return SystemActionOutcome(false, "I tried, but $name didn't turn $stateWord.")
    }

    private suspend fun toggleOnce(
        context: Context,
        settingName: String,
        enabled: Boolean
    ): SystemActionOutcome {
        FreakySwitches.blocked(context, FreakySwitches.neededByToggle(settingName))?.let { return it }
        val setting = settingName.trim().lowercase(Locale.ROOT)
        val stateWord = if (enabled) "on" else "off"

        return when (setting) {
            "flashlight", "torch" -> setFlashlight(context, enabled)
            "dnd", "do_not_disturb" -> setDoNotDisturb(context, enabled)
            "auto_rotate", "autorotate", "rotation" -> {
                if (Settings.System.canWrite(context)) {
                    Settings.System.putInt(
                        context.contentResolver,
                        Settings.System.ACCELEROMETER_ROTATION,
                        if (enabled) 1 else 0
                    )
                    SystemActionOutcome(true, "Auto-rotate turned $stateWord.")
                } else {
                    toggleViaAccessibility(
                        context = context,
                        settingLabel = "Auto-rotate",
                        settingsAction = Settings.ACTION_DISPLAY_SETTINGS,
                        candidateLabels = listOf("Auto-rotate screen", "Auto-rotate", "Portrait"),
                        desiredEnabled = enabled,
                        knownCurrentState = null,
                        useQuickSettingsFallback = true
                    )
                }
            }
            "bluetooth" -> {
                val knownState = readBluetoothEnabled(context)
                if (knownState != null && knownState == enabled) {
                    return SystemActionOutcome(true, "Bluetooth is already $stateWord.")
                }
                toggleViaAccessibility(
                    context = context,
                    settingLabel = "Bluetooth",
                    settingsAction = Settings.ACTION_BLUETOOTH_SETTINGS,
                    candidateLabels = listOf("Bluetooth", "Use Bluetooth"),
                    desiredEnabled = enabled,
                    knownCurrentState = knownState,
                    useQuickSettingsFallback = false
                )
            }
            "wifi", "wi-fi", "wlan" -> {
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val knownState = try {
                    wifiManager?.isWifiEnabled
                } catch (_: Exception) {
                    null
                }
                if (knownState != null && knownState == enabled) {
                    return SystemActionOutcome(true, "Wi-Fi is already $stateWord.")
                }
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && wifiManager != null) {
                    if (wifiManager.setWifiEnabled(enabled)) {
                        return SystemActionOutcome(true, "Wi-Fi turned $stateWord.")
                    }
                }
                toggleViaAccessibility(
                    context = context,
                    settingLabel = "Wi-Fi",
                    settingsAction = Settings.ACTION_WIFI_SETTINGS,
                    candidateLabels = listOf("Wi-Fi", "WLAN", "Use Wi-Fi"),
                    desiredEnabled = enabled,
                    knownCurrentState = knownState,
                    useQuickSettingsFallback = true
                )
            }
            "mobile_data", "cellular", "data" -> toggleViaAccessibility(
                context = context,
                settingLabel = "Mobile data",
                settingsAction = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    Settings.ACTION_DATA_USAGE_SETTINGS
                } else {
                    Settings.ACTION_WIRELESS_SETTINGS
                },
                candidateLabels = listOf("Mobile data", "Mobile network", "Cellular data"),
                desiredEnabled = enabled,
                knownCurrentState = null,
                useQuickSettingsFallback = true,
                preferQuickSettingsFirst = true
            )
            "airplane", "airplane_mode" -> toggleViaAccessibility(
                context = context,
                settingLabel = "Airplane mode",
                settingsAction = Settings.ACTION_AIRPLANE_MODE_SETTINGS,
                candidateLabels = listOf("Airplane mode", "Flight mode"),
                desiredEnabled = enabled,
                knownCurrentState = readGlobalBool(context, Settings.Global.AIRPLANE_MODE_ON),
                useQuickSettingsFallback = true
            )
            "hotspot" -> toggleViaAccessibility(
                context = context,
                settingLabel = "Hotspot",
                settingsAction = Settings.ACTION_WIRELESS_SETTINGS,
                candidateLabels = listOf("Personal hotspot", "Wi-Fi hotspot", "Hotspot"),
                desiredEnabled = enabled,
                knownCurrentState = null,
                useQuickSettingsFallback = true,
                preferQuickSettingsFirst = true
            )
            "location", "gps" -> toggleViaAccessibility(
                context = context,
                settingLabel = "Location",
                settingsAction = Settings.ACTION_LOCATION_SOURCE_SETTINGS,
                candidateLabels = listOf("Use location", "Location", "Location access"),
                desiredEnabled = enabled,
                knownCurrentState = null,
                useQuickSettingsFallback = false
            )
            "battery_saver", "power_saving" -> toggleViaAccessibility(
                context = context,
                settingLabel = "Battery Saver",
                settingsAction = Settings.ACTION_BATTERY_SAVER_SETTINGS,
                candidateLabels = listOf("Use Battery Saver", "Battery Saver", "Power saving mode", "Super power-saving"),
                desiredEnabled = enabled,
                knownCurrentState = null,
                useQuickSettingsFallback = true
            )
            "dark_mode", "dark_theme" -> toggleViaAccessibility(
                context = context,
                settingLabel = "Dark mode",
                settingsAction = Settings.ACTION_DISPLAY_SETTINGS,
                candidateLabels = listOf("Dark theme", "Dark mode"),
                desiredEnabled = enabled,
                knownCurrentState = null,
                useQuickSettingsFallback = true
            )
            "extra_dim", "reduce_bright_colors" -> toggleViaAccessibility(
                context = context,
                settingLabel = "Extra dim",
                settingsAction = "android.settings.REDUCE_BRIGHT_COLORS_SETTINGS",
                candidateLabels = listOf("Make screen extra dim", "Extra dim", "Reduce bright colors"),
                desiredEnabled = enabled,
                knownCurrentState = readSecureBool(context, "reduce_bright_colors_activated"),
                useQuickSettingsFallback = true,
                preferQuickSettingsFirst = true
            )
            "nfc" -> toggleViaAccessibility(
                context = context,
                settingLabel = "NFC",
                settingsAction = Settings.ACTION_NFC_SETTINGS,
                candidateLabels = listOf("NFC", "Use NFC"),
                desiredEnabled = enabled,
                knownCurrentState = null,
                useQuickSettingsFallback = true
            )
            else -> openSettingsPage(context, setting)
        }
    }

    private suspend fun toggleViaAccessibility(
        context: Context,
        settingLabel: String,
        settingsAction: String,
        candidateLabels: List<String>,
        desiredEnabled: Boolean,
        knownCurrentState: Boolean?,
        useQuickSettingsFallback: Boolean,
        preferQuickSettingsFirst: Boolean = false
    ): SystemActionOutcome {
        val stateWord = if (desiredEnabled) "on" else "off"
        val service = FreakyAccessibilityService.instance

        if (service == null) {
            openSettingsPageFallbackIntent(context, settingsAction)
            return SystemActionOutcome(
                true,
                "Opened $settingLabel settings. Enable Freaky Device Control in Settings to let me toggle it automatically."
            )
        }

        if (preferQuickSettingsFirst && useQuickSettingsFallback) {
            service.performGlobal("quick_settings")
            delay(420L)
            val qsResult = service.findAndToggleSetting(
                candidateLabels = candidateLabels,
                desiredEnabled = desiredEnabled,
                timeoutMs = 1800L,
                knownCurrentState = knownCurrentState,
                allowUncertainClick = false
            )
            service.performGlobal("back")
            if (qsResult.status == ToggleAttemptStatus.ALREADY_IN_DESIRED_STATE) {
                return SystemActionOutcome(true, "$settingLabel is already $stateWord.")
            }
            if (qsResult.status == ToggleAttemptStatus.TOGGLED) {
                return SystemActionOutcome(true, "$settingLabel turned $stateWord.")
            }
        }

        if (!openSettingsPageFallbackIntent(context, settingsAction)) {
            return SystemActionOutcome(false, "I couldn't open $settingLabel settings.")
        }

        val result = service.findAndToggleSetting(
            candidateLabels = candidateLabels,
            desiredEnabled = desiredEnabled,
            timeoutMs = 3400L,
            knownCurrentState = knownCurrentState,
            allowUncertainClick = knownCurrentState != null
        )

        // Returning by intent rather than "back": a back press from a Settings sub-page
        // often lands on the launcher instead of Freaky.
        if (result.status == ToggleAttemptStatus.ALREADY_IN_DESIRED_STATE) {
            delay(180L)
            returnToFreaky(context)
            return SystemActionOutcome(true, "$settingLabel is already $stateWord.")
        }
        if (result.status == ToggleAttemptStatus.TOGGLED) {
            delay(250L)
            returnToFreaky(context)
            return SystemActionOutcome(true, "$settingLabel turned $stateWord.")
        }

        if (useQuickSettingsFallback && !preferQuickSettingsFirst) {
            service.performGlobal("back")
            delay(200L)
            service.performGlobal("quick_settings")
            delay(420L)
            val qsResult = service.findAndToggleSetting(
                candidateLabels = candidateLabels,
                desiredEnabled = desiredEnabled,
                timeoutMs = 1800L,
                knownCurrentState = knownCurrentState,
                allowUncertainClick = false
            )
            service.performGlobal("back")
            if (qsResult.status == ToggleAttemptStatus.ALREADY_IN_DESIRED_STATE) {
                return SystemActionOutcome(true, "$settingLabel is already $stateWord.")
            }
            if (qsResult.status == ToggleAttemptStatus.TOGGLED) {
                return SystemActionOutcome(true, "$settingLabel turned $stateWord.")
            }
        }

        return SystemActionOutcome(
            true,
            "Opened $settingLabel settings, but couldn't match the toggle automatically."
        )
    }

    private fun openSettingsPageFallbackIntent(context: Context, action: String): Boolean {
        return try {
            val intent = Intent(action).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun readBluetoothEnabled(context: Context): Boolean? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
            ) {
                return null
            }
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.isEnabled
        } catch (_: Exception) {
            null
        }
    }

    private fun readGlobalBool(context: Context, key: String): Boolean? {
        return try {
            Settings.Global.getInt(context.contentResolver, key, 0) == 1
        } catch (_: Exception) {
            null
        }
    }

    private fun readSecureBool(context: Context, key: String): Boolean? {
        return try {
            val value = Settings.Secure.getInt(context.contentResolver, key, -1)
            if (value == 0 || value == 1) value == 1 else null
        } catch (_: Exception) {
            null
        }
    }

    fun openAccessibilitySettings(context: Context) {
        FreakyPayments.waitForReturn(context)
        try {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    // Phones that support it scroll to Freaky's row and highlight it.
                    val row = android.content.ComponentName(context, FreakyAccessibilityService::class.java).flattenToString()
                    putExtra(":settings:fragment_args_key", row)
                    putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", row) })
                }
            )
        } catch (_: Exception) {
        }
    }

    fun openWriteSettingsPermission(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun openNotificationPolicySettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun formatTime(hour24: Int, minute: Int): String {
        val period = if (hour24 < 12) "AM" else "PM"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        return String.format(Locale.US, "%d:%02d %s", hour12, minute, period)
    }

    private fun formatDuration(totalSeconds: Int): String {
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return buildList {
            if (hours > 0) add("$hours ${if (hours == 1) "hour" else "hours"}")
            if (minutes > 0) add("$minutes ${if (minutes == 1) "minute" else "minutes"}")
            if (seconds > 0 || isEmpty()) add("$seconds ${if (seconds == 1) "second" else "seconds"}")
        }.joinToString(" ")
    }

    /** The first phone number in [text], digits and a leading + only, or "" if none. */
    internal fun extractPhoneNumber(text: String): String {
        val m = Regex("""\+?\d[\d\s().-]{5,}\d""").find(text) ?: return ""
        val raw = m.value
        val digits = raw.filter { it.isDigit() }
        if (digits.length < 7 || digits.length > 15) return ""
        return (if (raw.trimStart().startsWith("+")) "+" else "") + digits
    }

    /**
     * Saves [name] with [number] (or the number on the clipboard) as a new contact. With the
     * contacts write permission it saves directly; otherwise it opens a filled-in contact form.
     */
    fun saveContact(context: Context, name: String, number: String): SystemActionOutcome {
        val cleanName = name.trim().trim('"', '.', ',').split(Regex("\\s+"))
            .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        var phone = extractPhoneNumber(number)
        if (phone.isBlank()) {
            val clip = try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            } catch (_: Exception) { "" }
            phone = extractPhoneNumber(clip)
        }
        if (phone.isBlank()) {
            return SystemActionOutcome(false, "I couldn't find a phone number. Copy it again or say the number.")
        }
        if (cleanName.isBlank()) {
            return SystemActionOutcome(false, "What name should I save $phone as?")
        }
        if (hasPermission(context, android.Manifest.permission.WRITE_CONTACTS)) {
            try {
                val ops = arrayListOf(
                    android.content.ContentProviderOperation.newInsert(android.provider.ContactsContract.RawContacts.CONTENT_URI)
                        .withValue(android.provider.ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                        .withValue(android.provider.ContactsContract.RawContacts.ACCOUNT_NAME, null)
                        .build(),
                    android.content.ContentProviderOperation.newInsert(android.provider.ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(android.provider.ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(android.provider.ContactsContract.Data.MIMETYPE, android.provider.ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                        .withValue(android.provider.ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, cleanName)
                        .build(),
                    android.content.ContentProviderOperation.newInsert(android.provider.ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(android.provider.ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(android.provider.ContactsContract.Data.MIMETYPE, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                        .withValue(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER, phone)
                        .withValue(android.provider.ContactsContract.CommonDataKinds.Phone.TYPE, android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                        .build()
                )
                context.contentResolver.applyBatch(android.provider.ContactsContract.AUTHORITY, ops)
                return SystemActionOutcome(true, "Saved $cleanName ($phone) to your contacts.")
            } catch (_: Exception) {
                // fall through to the contact form
            }
        }
        return try {
            val intent = Intent(android.provider.ContactsContract.Intents.Insert.ACTION).apply {
                type = android.provider.ContactsContract.RawContacts.CONTENT_TYPE
                putExtra(android.provider.ContactsContract.Intents.Insert.NAME, cleanName)
                putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, phone)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            SystemActionOutcome(true, "I filled in $cleanName ($phone). Tap Save to keep it.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't open the contacts app.")
        }
    }

    /** Sets how long the screen stays on before sleeping. Needs "Modify system settings". */
    fun setScreenTimeout(context: Context, seconds: Int): SystemActionOutcome {
        FreakySwitches.blocked(context, FreakySwitches.SYSTEM)?.let { return it }
        if (seconds <= 0) return SystemActionOutcome(false, "How long should the screen stay on?")
        if (!canWriteSystemSettings(context)) {
            openWriteSettingsPermission(context)
            return SystemActionOutcome(false, "Allow Freaky to modify system settings, then ask me again.")
        }
        return try {
            val ms = (seconds.coerceIn(15, 30 * 60) * 1000)
            android.provider.Settings.System.putInt(context.contentResolver, android.provider.Settings.System.SCREEN_OFF_TIMEOUT, ms)
            val label = if (ms % 60_000 == 0) "${ms / 60_000} minute${if (ms == 60_000) "" else "s"}" else "${ms / 1000} seconds"
            SystemActionOutcome(true, "Screen timeout set to $label.")
        } catch (_: Exception) {
            SystemActionOutcome(false, "I couldn't change the screen timeout.")
        }
    }
}
