package com.example.pa_aggressive_reminders.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Re-evaluates routines on [AlarmScheduler]'s alarm and when the exact-alarm permission is granted. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = GuardService.start(context)
}
