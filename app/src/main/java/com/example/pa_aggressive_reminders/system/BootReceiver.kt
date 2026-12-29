package com.example.pa_aggressive_reminders.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts [GuardService] after events that stop it or invalidate its alarm: reboots, updates and clock changes. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in ACTIONS) GuardService.start(context)
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
