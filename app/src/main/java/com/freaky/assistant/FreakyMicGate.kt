package com.freaky.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Decides when the "Hey Freaky" wake listener must stay quiet.
 *
 * Before this, the wake loop restarted as soon as Freaky stopped listening, so it heard
 * Freaky's own voice reading an answer and opened a second session on top of the first
 * (and popped the overlay over the open app after "go ahead"). Every part of Freaky that
 * is busy - the app being open, the overlay showing, listening, speaking - holds the gate.
 */
object FreakyMicGate {
    private val holds = mutableSetOf<String>()
    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    @Synchronized
    fun hold(context: Context, tag: String) {
        appContext = context.applicationContext
        main.removeCallbacksAndMessages(tag)
        if (holds.add(tag)) sync()
    }

    /** Releases [tag], optionally after [delayMs] (e.g. to let the last words of speech finish). */
    @Synchronized
    fun release(context: Context, tag: String, delayMs: Long = 0L) {
        appContext = context.applicationContext
        main.removeCallbacksAndMessages(tag)
        if (delayMs <= 0L) {
            if (holds.remove(tag)) sync()
        } else {
            main.postAtTime({
                synchronized(this) { if (holds.remove(tag)) sync() }
            }, tag, android.os.SystemClock.uptimeMillis() + delayMs)
        }
    }

    @Synchronized
    fun isHeld(): Boolean = holds.isNotEmpty()

    private fun sync() {
        val ctx = appContext ?: return
        FreakyWakeWordService.setPausedForActiveMic(ctx, holds.isNotEmpty())
    }
}
