package com.freaky.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restarts the "Hey Freaky" wake-word listener after boot or package update
 * when the user has wake-word mode enabled.
 */
class FreakyBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_USER_UNLOCKED
        ) {
            if (action == Intent.ACTION_MY_PACKAGE_REPLACED) FreakyUpdater.onUpdated(context)
            if (FreakyPreferenceManager(context).isWakeWordEnabled() && FreakyWakeWordService.canStartFromBackground(context)) {
                FreakyWakeWordService.start(context)
            }
        }
    }
}
