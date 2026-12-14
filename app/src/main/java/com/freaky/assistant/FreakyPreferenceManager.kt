
package com.freaky.assistant

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

class FreakyPreferenceManager(context: Context) {

    private val appContext = context.applicationContext

    private val preferences = appContext.getSharedPreferences(
        "freaky_app_preferences",
        Context.MODE_PRIVATE
    )

    companion object {
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_BACKUP_AI_KEY = "backup_ai_api_key"
        private const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
        private const val KEY_ONBOARDED = "onboarding_done_v1"
    }

    /** True once the first-launch welcome and permission walkthrough has been completed. */
    fun isOnboarded(): Boolean = preferences.getBoolean(KEY_ONBOARDED, false)

    fun setOnboarded(done: Boolean) {
        preferences.edit().putBoolean(KEY_ONBOARDED, done).apply()
    }

    fun isWakeWordEnabled(): Boolean =
        preferences.getBoolean(KEY_WAKE_WORD_ENABLED, false)

    fun setWakeWordEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_WAKE_WORD_ENABLED, enabled).apply()
    }

    /** Returns the user-saved API key, falling back to local.properties BuildConfig if set. */
    fun getGeminiApiKey(): String {
        val stored = preferences.getString(KEY_GEMINI_API_KEY, null)?.trim().orEmpty()
        return stored.ifBlank { BuildConfig.GEMINI_API_KEY.trim() }
    }

    fun hasCustomGeminiApiKey(): Boolean {
        return !preferences.getString(KEY_GEMINI_API_KEY, null).isNullOrBlank()
    }

    fun setGeminiApiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        preferences.edit().apply {
            if (trimmed.isEmpty()) {
                remove(KEY_GEMINI_API_KEY)
            } else {
                putString(KEY_GEMINI_API_KEY, trimmed)
            }
        }.apply()
    }

    fun clearGeminiApiKey() {
        preferences.edit().remove(KEY_GEMINI_API_KEY).apply()
    }

    fun getBackupAiKey(): String {
        return preferences.getString(KEY_BACKUP_AI_KEY, null)?.trim().orEmpty()
    }

    fun setBackupAiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        preferences.edit().apply {
            if (trimmed.isEmpty()) remove(KEY_BACKUP_AI_KEY) else putString(KEY_BACKUP_AI_KEY, trimmed)
        }.apply()
    }

    fun clearBackupAiKey() {
        preferences.edit().remove(KEY_BACKUP_AI_KEY).apply()
    }

    // Save the user's preferred app
    fun setPreferredApp(category: String, app: FreakyApp) {
        preferences.edit()
            .putString(category.lowercase(), app.packageName)
            .apply()
    }

    // Retrieve the saved preferred app
    fun getPreferredPackage(category: String): String? {
        return preferences.getString(category.lowercase(), null)
    }

    // Clear a saved preference
    fun clearPreference(category: String) {
        preferences.edit()
            .remove(category.lowercase())
            .apply()
    }

    // Detect the browser Android resolves as the default
    fun getDefaultBrowserPackage(): String? {
        return try {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://example.com")
            ).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }

            val resolved = appContext.packageManager.resolveActivity(
                intent,
                PackageManager.MATCH_DEFAULT_ONLY
            )

            val activity = resolved?.activityInfo
                ?: return null

            val className = activity.name

            if (
                className.contains("ResolverActivity") ||
                className.contains("ChooserActivity")
            ) {
                null
            } else {
                activity.packageName
            }

        } catch (e: Exception) {
            null
        }
    }
}
