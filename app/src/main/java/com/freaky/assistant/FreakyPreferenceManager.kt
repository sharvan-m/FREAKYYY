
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
        private val unsaved = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val opened = java.util.concurrent.ConcurrentHashMap<String, String>()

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

    // ---- API keys: encrypted with a key held in the Android Keystore (never leaves the phone) ----

    private val secretAlias = "freaky_api_keys"

    private fun secretKey(): javax.crypto.SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(secretAlias, null) as? javax.crypto.SecretKey)?.let { return it }
        val gen = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                secretAlias,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun readSecret(name: String): String {
        unsaved[name]?.let { return it }
        val enc = preferences.getString("${name}_enc", null)
        if (!enc.isNullOrBlank()) {
            // The secure hardware takes tens of milliseconds, so each stored value is opened once per run.
            opened[enc]?.let { return it }
            return try {
                val (iv, data) = enc.split(':').map { android.util.Base64.decode(it, android.util.Base64.NO_WRAP) }
                val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                c.init(javax.crypto.Cipher.DECRYPT_MODE, secretKey(), javax.crypto.spec.GCMParameterSpec(128, iv))
                String(c.doFinal(data), Charsets.UTF_8).also { opened[enc] = it }
            } catch (_: Exception) { "" }
        }
        // Older versions stored keys in plain text: move them into encrypted storage once.
        val plain = preferences.getString(name, null)?.trim().orEmpty()
        if (plain.isNotBlank()) writeSecret(name, plain)
        return plain
    }

    private fun writeSecret(name: String, value: String) {
        val trimmed = value.trim()
        unsaved.remove(name)
        if (trimmed.isEmpty()) {
            preferences.edit().remove(name).remove("${name}_enc").apply()
            return
        }
        try {
            val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey())
            val enc = android.util.Base64.encodeToString(c.iv, android.util.Base64.NO_WRAP) + ":" +
                android.util.Base64.encodeToString(c.doFinal(trimmed.toByteArray(Charsets.UTF_8)), android.util.Base64.NO_WRAP)
            preferences.edit().putString("${name}_enc", enc).remove(name).apply()
        } catch (_: Exception) {
            // The secure storage is unavailable: the key works until Freaky closes, and is never written down readable.
            unsaved[name] = trimmed
        }
    }

    /** False when the phone could not store the key safely, so it is lost when Freaky closes. */
    fun areKeysStored(): Boolean = unsaved.isEmpty()

    /** Returns the user-saved API key, falling back to local.properties BuildConfig if set. */
    fun getGeminiApiKey(): String = readSecret(KEY_GEMINI_API_KEY).ifBlank { BuildConfig.GEMINI_API_KEY.trim() }

    fun hasCustomGeminiApiKey(): Boolean = readSecret(KEY_GEMINI_API_KEY).isNotBlank()

    fun setGeminiApiKey(apiKey: String) = writeSecret(KEY_GEMINI_API_KEY, apiKey)

    fun clearGeminiApiKey() = writeSecret(KEY_GEMINI_API_KEY, "")

    fun getBackupAiKey(): String = readSecret(KEY_BACKUP_AI_KEY)

    fun setBackupAiKey(apiKey: String) = writeSecret(KEY_BACKUP_AI_KEY, apiKey)

    fun clearBackupAiKey() = writeSecret(KEY_BACKUP_AI_KEY, "")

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
