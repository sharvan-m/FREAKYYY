package com.freaky.assistant

import android.content.Context

/**
 * Settings Freaky never opens or changes, whoever asks: Accessibility, Developer options, device
 * admin, unknown apps, the screen lock and factory reset. The user does those by hand.
 *
 * Checked in code before every way in (commands, the planner, saved routes, off-screen tasks) and
 * again on the page itself, because a prompt alone is only a request.
 */
object FreakyGuard {

    private class Area(val name: String, val words: Regex, vararg val resources: String)

    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val areas = listOf(
        Area("Accessibility", rx("""\baccessibility\b|\btalkback\b"""), "accessibility_settings", "accessibility_settings_title"),
        Area(
            "Developer options",
            rx("""\bdeveloper\s+(?:options?|mode|settings?)\b|\b(?:usb|wireless|wi-?fi|adb)\s+debug(?:ging)?\b|\boem\s+unlock(?:ing)?\b|\bmock\s+(?:location|modem)\b"""),
            "development_settings_title", "adb_wireless_settings", "enable_adb", "enable_adb_wireless", "oem_unlock_enable"
        ),
        Area("Device admin apps", rx("""\bdevice\s+admin(?:istrator)?s?\b"""), "device_admin_settings_title", "device_admin_add_title", "manage_device_admin"),
        Area("Install unknown apps", rx("""\b(?:install(?:ing)?\s+)?unknown\s+(?:apps?|sources?)\b"""), "install_other_apps", "install_unknown_apps"),
        Area(
            "Screen lock",
            rx("""\bscreen\s*lock\b|\block\s*screen\s+(?:password|pin|pattern)\b|\b(?:phone|device|screen|mobile)(?:'?s)?\s+(?:password|passcode|pin|pattern)\b|\b(?:fingerprint|face)\s+(?:unlock|id)\b|\bbiometrics?\b"""),
            "unlock_set_unlock_launch_picker_title", "lock_settings_picker_title", "security_settings_fingerprint_preference_title",
            "security_settings_face_preference_title", "security_settings_biometric_preference_title"
        ),
        Area(
            "Factory reset",
            rx("""\bfactory\s+(?:data\s+)?reset\b|\berase\s+all\s+data\b|\breset\s+(?:my\s+|the\s+|this\s+)?(?:phone|mobile|device)\b"""),
            "main_clear_title", "master_clear_title"
        )
    )

    private val DOES = rx("""\b(open|go\s+to|take\s+me|launch|show|turn|switch|enable|disable|activate|start|change|set|remove|reset|erase|do|allow|install|on|off|pannu|podu|thira|thirandhu|maathu)\b""")
    private val ASKS = rx("""^(?:how|what|whats|what's|why|who|when|is|are|does|explain|tell me (?:about|how|what|why)|search|google|find out)\b""")
    private val ELSEWHERE = rx("""\b(send|message|msg|text|reply|email|mail|whatsapp|remind|reminder|note|youtube|video|google|search\s+(?:for|the web)|remember|call)\b""")

    /** The off-limits area a spoken or typed command wants to go to, or null. Questions are fine. */
    fun refusedByCommand(text: String): String? {
        val t = text.trim()
        if (ASKS.containsMatchIn(t) || ELSEWHERE.containsMatchIn(t) || !DOES.containsMatchIn(t)) return null
        return areaIn(t)
    }

    /** The off-limits area a task goal is about. A message that merely mentions one is fine. */
    fun refusedByGoal(goal: String): String? = if (ELSEWHERE.containsMatchIn(goal)) null else areaIn(goal)

    /** Names in the words of a Settings page or button. */
    fun areaIn(text: String): String? = areas.firstOrNull { it.words.containsMatchIn(text) }?.name

    fun message(area: String) = "I stay out of $area, to keep your phone safe. You can open it yourself in Settings."

    fun isSettingsApp(packageName: String) =
        packageName.endsWith(".settings") || packageName.contains("settings.") || packageName in SECURITY_APPS

    private val SECURITY_APPS = setOf(
        "com.vivo.imanager", "com.iqoo.secure", "com.miui.securitycenter", "com.coloros.safecenter", "com.oplus.safecenter",
        "com.samsung.android.lool", "com.huawei.systemmanager", "com.google.android.permissioncontroller", "com.android.permissioncontroller"
    )

    /** Page titles as this phone writes them, in its own language, read from its Settings app. */
    @Volatile
    private var localNames: Pair<String, Map<String, String>>? = null

    private fun titles(context: Context): Map<String, String> {
        val lang = context.resources.configuration.locales.toLanguageTags()
        localNames?.takeIf { it.first == lang }?.let { return it.second }
        val found = HashMap<String, String>()
        try {
            val res = context.packageManager.getResourcesForApplication("com.android.settings")
            for (area in areas) for (name in area.resources) {
                @Suppress("DiscouragedApi")
                val id = res.getIdentifier(name, "string", "com.android.settings")
                if (id != 0) res.getString(id).trim().lowercase().takeIf { it.length > 2 }?.let { found[it] = area.name }
            }
        } catch (_: Exception) {
            // Then only the English words above are recognised.
        }
        localNames = lang to found
        return found
    }

    /** What tapping [label] inside a Settings app would lead to. */
    fun refusedLabel(context: Context, label: String): String? {
        if (label.isBlank() || label.length > 160) return null
        val first = label.substringBefore('\n').substringBefore(',').trim()
        return titles(context)[first.lowercase()] ?: areaIn(first)
    }

    /** The off-limits page that is open right now, judged by its title: the topmost words on it. */
    fun refusedPage(context: Context, screen: ScreenSnapshot): String? {
        if (!isSettingsApp(screen.packageName)) return null
        val title = screen.elements
            .filter { it.label.isNotBlank() && !it.editable && it.nodeInfo.packageName?.toString() == screen.packageName }
            .filterNot { it.clickable && BACK.matches(it.label.trim()) }
            .minByOrNull { it.bounds.top } ?: return null
        return refusedLabel(context, title.label)
    }

    private val BACK = rx("""(?:back|navigate up|go back|return|close|more options|search.*)""")
}
