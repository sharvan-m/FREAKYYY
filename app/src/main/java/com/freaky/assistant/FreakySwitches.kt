package com.freaky.assistant

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService

/**
 * The on/off switches in Settings. Android's permission stays as it is; off means Freaky behaves
 * as if it had never been given, everywhere, until the user switches it on again.
 */
object FreakySwitches {
    const val NOTIFICATIONS = "notifications"
    const val MICROPHONE = "microphone"
    const val CONTACTS = "contacts"
    const val CALLS = "calls"
    const val BLUETOOTH = "bluetooth"
    const val SYSTEM = "system"
    const val DND = "dnd"
    const val PHOTOS = "photos"
    const val LOCATION = "location"

    private val titles = mapOf(
        NOTIFICATIONS to "Notifications", MICROPHONE to "Microphone", CONTACTS to "Contacts", CALLS to "Phone calls",
        BLUETOOTH to "Bluetooth status", SYSTEM to "System settings", DND to "Do Not Disturb", PHOTOS to "Photos",
        LOCATION to "Location"
    )

    private fun prefs(c: Context) = c.getSharedPreferences("freaky_switches", Context.MODE_PRIVATE)

    fun isOff(c: Context, key: String): Boolean = prefs(c).getBoolean("off_$key", false)

    fun set(c: Context, key: String, on: Boolean) {
        prefs(c).edit().putBoolean("off_$key", !on).apply()
        when (key) {
            // Android really disconnects the listener, so nothing arrives while it is off.
            NOTIFICATIONS -> if (on) runCatching {
                NotificationListenerService.requestRebind(ComponentName(c, FreakyNotificationListenerService::class.java))
            } else FreakyNotificationListenerService.disconnect()
            MICROPHONE -> if (!on) FreakyWakeWordService.stop(c)
                else if (FreakyPreferenceManager(c).isWakeWordEnabled()) FreakyWakeWordService.start(c)
        }
    }

    /** Device control was allowed at some point, so its row shows a switch instead of "Allow". */
    fun noteControl(c: Context) = prefs(c).edit().putBoolean("had_control", true).apply()
    fun hadControl(c: Context): Boolean = prefs(c).getBoolean("had_control", false)

    fun keyFor(permission: String): String? = when (permission) {
        Manifest.permission.RECORD_AUDIO -> MICROPHONE
        Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS -> CONTACTS
        Manifest.permission.CALL_PHONE -> CALLS
        Manifest.permission.BLUETOOTH_CONNECT -> BLUETOOTH
        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_EXTERNAL_STORAGE -> PHOTOS
        Manifest.permission.ACCESS_COARSE_LOCATION -> LOCATION
        else -> null
    }

    internal fun neededByToggle(name: String): String? = when (name.trim().lowercase().replace(Regex("[\\s-]+"), "_")) {
        "dnd", "do_not_disturb", "silent", "vibrate" -> DND
        "auto_rotate", "autorotate", "rotation", "brightness" -> SYSTEM
        else -> null
    }

    /** For the functions that change a setting themselves, so no caller can get past a switch. */
    internal fun blocked(c: Context, key: String?): SystemActionOutcome? =
        key?.takeIf { isOff(c, it) }?.let { SystemActionOutcome(false, offMessage(it)) }

    /** The switch a command can't do without. */
    internal fun neededBy(cmd: FreakyCommand): String? = when (cmd.type) {
        FreakyCommandType.READ_NOTIFICATIONS, FreakyCommandType.REPLY_NOTIFICATION -> NOTIFICATIONS
        FreakyCommandType.CALL, FreakyCommandType.SMS -> if (cmd.phoneNumber.isBlank() && cmd.contactQuery.isNotBlank()) CONTACTS else null
        FreakyCommandType.SAVE_CONTACT -> CONTACTS
        FreakyCommandType.MEDIA_COUNT -> PHOTOS
        FreakyCommandType.SCREEN_TIMEOUT, FreakyCommandType.BRIGHTNESS -> SYSTEM
        FreakyCommandType.DND, FreakyCommandType.RINGER_MODE -> DND
        FreakyCommandType.DEVICE_TOGGLE -> neededByToggle(cmd.target)
        FreakyCommandType.WAKE_WORD -> if (cmd.enabled) MICROPHONE else null
        else -> null
    }

    fun offMessage(key: String) = "${titles.getValue(key)} is off in Freaky, you can switch it on in my Settings."

    fun refusal(c: Context, cmd: FreakyCommand): String? = neededBy(cmd)?.takeIf { isOff(c, it) }?.let(::offMessage)
}
