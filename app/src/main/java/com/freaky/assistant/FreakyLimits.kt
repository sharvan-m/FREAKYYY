package com.freaky.assistant

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Google's free limits: some last a minute, others until midnight in California. */
object FreakyLimits {

    /** True when a "too many requests" reply is about the whole day, not just this minute. */
    fun isDaily(body: String): Boolean =
        Regex("""per[ _-]?day|perday|requests_per_day|\bdaily\b""", RegexOption.IGNORE_CASE).containsMatchIn(body)

    fun nextReset(now: Long = System.currentTimeMillis()): Long =
        Calendar.getInstance(TimeZone.getTimeZone("America/Los_Angeles")).apply {
            timeInMillis = now
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** The reset in the phone's own time, like "1:30 PM". */
    fun resetTime(now: Long = System.currentTimeMillis()): String =
        java.text.SimpleDateFormat("h:mm a", Locale.ENGLISH).format(java.util.Date(nextReset(now)))
}
