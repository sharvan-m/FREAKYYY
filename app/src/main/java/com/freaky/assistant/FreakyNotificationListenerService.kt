package com.freaky.assistant

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

data class FreakyNotificationItem(
    val key: String,
    val packageName: String,
    val appName: String,
    val sender: String,
    val text: String,
    val timestamp: Long,
    val replyAction: Notification.Action?
)

/**
 * Listens to incoming device notifications in the background so Freaky can read unread
 * messages aloud/in chat and send inline RemoteInput replies without opening apps.
 */
class FreakyNotificationListenerService : NotificationListenerService() {

    companion object {
        private const val MAX_BUFFER = 40

        @Volatile
        var instance: FreakyNotificationListenerService? = null
            private set

        private val recentItems = CopyOnWriteArrayList<FreakyNotificationItem>()

        fun hasNotificationAccess(context: Context): Boolean {
            if (FreakySwitches.isOff(context, FreakySwitches.NOTIFICATIONS)) return false
            return isGranted(context)
        }

        /** Switched off in Freaky: forget what was read and let Android disconnect the listener. */
        fun disconnect() {
            recentItems.clear()
            runCatching { instance?.requestUnbind() }
        }

        fun isGranted(context: Context): Boolean {
            return try {
                NotificationManagerCompat.getEnabledListenerPackages(context)
                    .contains(context.packageName)
            } catch (_: Exception) {
                false
            }
        }

        fun openNotificationAccessSettings(context: Context) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            } catch (_: Exception) {
            }
        }

        fun readRecentMessages(
            context: Context,
            filter: String = "",
            limit: Int = 5
        ): SystemActionOutcome {
            if (!hasNotificationAccess(context)) {
                openNotificationAccessSettings(context)
                return SystemActionOutcome(
                    false,
                    "Enable Notification Access for Freaky in Settings so I can read messages."
                )
            }

            instance?.refreshFromActive()
            val normFilter = filter.trim().lowercase(Locale.ROOT)
            val items = recentItems
                .sortedByDescending { it.timestamp }
                .filter { item ->
                    if (normFilter.isBlank()) true
                    else item.appName.lowercase(Locale.ROOT).contains(normFilter) ||
                        item.packageName.lowercase(Locale.ROOT).contains(normFilter) ||
                        item.sender.lowercase(Locale.ROOT).contains(normFilter) ||
                        item.text.lowercase(Locale.ROOT).contains(normFilter)
                }
                .distinctBy { "${it.packageName}|${it.sender}|${it.text}" }
                .take(limit.coerceIn(1, 8))

            if (items.isEmpty()) {
                val scope = if (normFilter.isBlank()) "any app" else filter.trim()
                return SystemActionOutcome(true, "No recent notifications for $scope.")
            }

            val summary = items.joinToString("\n") { item ->
                "• ${item.appName} (${item.sender}): ${summarizeMessageText(item.text)}"
            }
            return SystemActionOutcome(true, summary)
        }

        suspend fun readSummarizedMessages(
            context: Context,
            filter: String = "",
            apiKey: String = "",
            backupApiKey: String = "",
            limit: Int = 5
        ): SystemActionOutcome {
            val base = readRecentMessages(context, filter, limit)
            if (!base.success || base.message.startsWith("No recent notifications")) {
                return base
            }
            if (apiKey.isBlank() && backupApiKey.isBlank()) {
                return base
            }
            val aiDigest = FreakyGeminiClient.summarizeNotifications(
                rawDigest = base.message,
                apiKey = apiKey,
                backupApiKey = backupApiKey
            )
            return if (!aiDigest.isNullOrBlank()) {
                SystemActionOutcome(true, aiDigest)
            } else {
                base
            }
        }

        internal fun summarizeMessageText(rawText: String, maxChars: Int = 78): String {
            val lines = rawText
                .replace("\u00A0", " ")
                .lines()
                .map { it.replace(Regex("""\s+"""), " ").trim() }
                .filter { it.isNotBlank() }
            if (lines.isEmpty()) return ""

            // Skip generic email salutations like "Dear Candidate," so the actual topic comes first
            val meaningful = lines.firstOrNull { line ->
                !line.matches(Regex("""^(?:dear|hi|hello|greetings)\b.*""", RegexOption.IGNORE_CASE))
            } ?: lines.first()

            val firstSentence = meaningful.split(Regex("""(?<=[.!?])\s+""")).firstOrNull()?.trim().orEmpty()
                .ifBlank { meaningful }
            if (firstSentence.length <= maxChars) return firstSentence
            val clipped = firstSentence.take(maxChars)
            return clipped.substringBeforeLast(' ', clipped).trimEnd(',', '.', ' ') + "…"
        }

        fun replyToRecentMessage(
            context: Context,
            targetFilter: String,
            replyText: String
        ): SystemActionOutcome {
            if (!hasNotificationAccess(context)) {
                openNotificationAccessSettings(context)
                return SystemActionOutcome(
                    false,
                    "Enable Notification Access for Freaky on the screen that opened so I can reply to messages."
                )
            }

            val body = replyText.trim()
            if (body.isBlank()) {
                return SystemActionOutcome(false, "Tell me what message you want me to reply with.")
            }

            instance?.refreshFromActive()
            val normTarget = targetFilter.trim().lowercase(Locale.ROOT)
            val candidates = recentItems
                .sortedByDescending { it.timestamp }
                .filter { it.replyAction != null }

            val matched = if (normTarget.isBlank()) {
                candidates.firstOrNull()
            } else {
                candidates.firstOrNull { item ->
                    item.sender.lowercase(Locale.ROOT).contains(normTarget) ||
                        item.appName.lowercase(Locale.ROOT).contains(normTarget) ||
                        item.packageName.lowercase(Locale.ROOT).contains(normTarget)
                }
            }

            if (matched == null) {
                val targetLabel = if (normTarget.isBlank()) "any recent message" else "\"$targetFilter\""
                return SystemActionOutcome(
                    false,
                    "I couldn't find a replyable notification for $targetLabel."
                )
            }

            val action = matched.replyAction
                ?: return SystemActionOutcome(false, "That notification doesn't support inline replies.")
            val remoteInputs = action.remoteInputs
            if (remoteInputs.isNullOrEmpty()) {
                return SystemActionOutcome(false, "That notification doesn't expose a reply field.")
            }

            return try {
                val fillIntent = Intent()
                val bundle = Bundle()
                for (remoteInput in remoteInputs) {
                    bundle.putCharSequence(remoteInput.resultKey, body)
                }
                RemoteInput.addResultsToIntent(remoteInputs, fillIntent, bundle)
                action.actionIntent.send(context, 0, fillIntent)
                SystemActionOutcome(
                    true,
                    "Replied to ${matched.sender} on ${matched.appName}: \"$body\"."
                )
            } catch (_: PendingIntent.CanceledException) {
                SystemActionOutcome(false, "That reply action expired before I could send it.")
            } catch (e: Exception) {
                SystemActionOutcome(false, "Failed to send reply: ${e.message ?: "unknown error"}")
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        if (FreakySwitches.isOff(this, FreakySwitches.NOTIFICATIONS)) { disconnect(); return } // e.g. after a restart
        refreshFromActive()
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        recordNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        recentItems.removeAll { it.key == sbn.key }
    }

    fun refreshFromActive() {
        try {
            val active = activeNotifications ?: return
            for (sbn in active) {
                recordNotification(sbn)
            }
        } catch (_: Exception) {
        }
    }

    private fun recordNotification(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || FreakySwitches.isOff(this, FreakySwitches.NOTIFICATIONS)) return
        val notification = sbn.notification ?: return
        val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val isSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val replyAction = findReplyAction(notification)
        if ((isOngoing || isSummary) && replyAction == null) return
        if (notification.category == Notification.CATEGORY_PROGRESS) return

        val extras = notification.extras ?: return
        val title = (
            extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)
            )?.toString()?.trim().orEmpty()

        val text = extractNotificationText(extras).trim()
        if (title.isBlank() && text.isBlank()) return

        val appName = resolveAppLabel(sbn.packageName)
        val item = FreakyNotificationItem(
            key = sbn.key,
            packageName = sbn.packageName,
            appName = appName,
            sender = title.ifBlank { appName },
            text = text.ifBlank { title },
            timestamp = sbn.postTime,
            replyAction = replyAction
        )

        recentItems.removeAll { it.key == item.key }
        recentItems.add(0, item)
        while (recentItems.size > MAX_BUFFER) {
            recentItems.removeAt(recentItems.lastIndex)
        }
    }

    private fun extractNotificationText(extras: Bundle): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { // older phones use the plain text below
            @Suppress("DEPRECATION")
            val rawMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (!rawMessages.isNullOrEmpty()) {
                val parsed = Notification.MessagingStyle.Message
                    .getMessagesFromBundleArray(rawMessages)
                    .takeLast(2)
                    .mapNotNull { msg ->
                        val body = msg.text?.toString()?.trim().orEmpty()
                        if (body.isBlank()) null
                        else {
                            val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                msg.senderPerson?.name?.toString()?.trim().orEmpty()
                            } else {
                                @Suppress("DEPRECATION")
                                msg.sender?.toString()?.trim().orEmpty()
                            }
                            if (sender.isNotBlank()) "$sender: $body" else body
                        }
                    }
                if (parsed.isNotEmpty()) {
                    return parsed.joinToString(" | ")
                }
            }
        }
        return (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
            )?.toString().orEmpty()
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val actions = notification.actions ?: return null
        val withInput = actions.filter { !it.remoteInputs.isNullOrEmpty() && it.actionIntent != null }
        if (withInput.isEmpty()) return null
        return withInput.firstOrNull {
            val label = it.title?.toString()?.lowercase(Locale.ROOT).orEmpty()
            label.contains("reply") || label.contains("respond") || label.contains("answer")
        } ?: withInput.first()
    }

    private fun resolveAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString().ifBlank { pkg }
        } catch (_: Exception) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}
