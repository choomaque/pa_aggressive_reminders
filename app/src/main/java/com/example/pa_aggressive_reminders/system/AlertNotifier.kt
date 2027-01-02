package com.example.pa_aggressive_reminders.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.data.Routine

/** Plays a routine's optional one-shot sound and vibration. */
class AlertNotifier(private val context: Context) {

    private val notificationManager by lazy { context.getSystemService(NotificationManager::class.java) }

    /** [title] and [description] are what the overlay shows, which may be a phone-unlock message. */
    fun alert(routine: Routine, title: String = routine.title, description: String = routine.description) {
        if (routine.playSound) attempt("sound") { playSound(title, description) }
        if (routine.vibrate) attempt("vibration", ::vibrate)
    }

    /** Removes the notification that [alert] posted for the sound, if any. */
    fun clear() = notificationManager.cancel(NOTIFICATION_ID)

    /**
     * Lets the system play the sound through a notification. Android 17 mutes sound the app plays itself while
     * [GuardService] was started in the background, e.g. after a reboot, and the app hasn't been opened since.
     */
    private fun playSound(title: String, description: String) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.alert_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        channel.enableVibration(false) // Each routine has its own switch for that.
        notificationManager.createNotificationChannel(channel)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(description)
            .setCategory(Notification.CATEGORY_REMINDER)
            .build()
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun vibrate() {
        // Without a usage this counts as touch feedback, which many people turn off.
        context.getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
            VibrationEffect.createOneShot(VIBRATION_MS, VibrationEffect.DEFAULT_AMPLITUDE),
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION),
        )
    }

    /** A failed alert must not stop the reminder itself. */
    private fun attempt(name: String, action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            Log.w("AlertNotifier", "Could not play the $name alert", e)
        }
    }

    private companion object {
        const val CHANNEL_ID = "reminder_alerts"
        const val NOTIFICATION_ID = 2 // GuardService uses 1.
        const val VIBRATION_MS = 400L
    }
}
