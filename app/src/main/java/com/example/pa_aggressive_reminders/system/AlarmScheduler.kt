package com.example.pa_aggressive_reminders.system

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/** Holds at most one pending alarm; scheduling again replaces it. */
class AlarmScheduler(private val context: Context) {

    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    private val wakeIntent: PendingIntent
        get() = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** Wakes [AlarmReceiver] at [atMillis], or a little later without the exact-alarm permission. */
    fun schedule(atMillis: Long) {
        if (alarmManager.canScheduleExactAlarms()) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, wakeIntent)
                return
            } catch (_: SecurityException) {
                // The permission was revoked after the check.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, wakeIntent)
    }

    fun cancel() = alarmManager.cancel(wakeIntent)
}
