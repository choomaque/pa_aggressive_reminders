package com.example.pa_aggressive_reminders.system

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.engine.UsageEventRecord
import com.example.pa_aggressive_reminders.engine.UsageEventType
import com.example.pa_aggressive_reminders.engine.UsageStreakTracker

/** Feeds the system's usage events to [UsageStreakTracker]. Not thread-safe; make one call at a time. */
class UsageMonitor(private val context: Context) {

    /** Start of the next query, just after the last event seen. 0 until the first query. */
    private var nextQueryFromMs = 0L

    /** Returns [currentStreaks] brought up to [nowMs], or unchanged if usage events can't be read. */
    fun updateStreaks(
        triggers: List<Trigger.AppUsage>,
        currentStreaks: Map<String, Long>,
        nowMs: Long,
    ): Map<String, Long> {
        if (!PermissionStatus.read(context).isGranted(AppPermission.USAGE_ACCESS)) return currentStreaks

        val oldestMs = nowMs - MAX_LOOKBACK_MS
        // Also starts over after a long gap, or when the clock was set back.
        val replayFromScratch = nextQueryFromMs !in oldestMs..nowMs + 1
        val fromMs = if (replayFromScratch) {
            // Go back far enough to rebuild the stored streaks instead of trusting them.
            val lookbackMs = ((triggers.maxOfOrNull { it.thresholdMinutes } ?: 0) + 5) * 60_000L
            minOf(nowMs - lookbackMs, currentStreaks.values.minOrNull() ?: nowMs).coerceAtLeast(oldestMs)
        } else {
            nextQueryFromMs
        }

        val events = queryEvents(fromMs, nowMs) ?: return currentStreaks
        nextQueryFromMs = maxOf(fromMs, events.maxOfOrNull { it.timeEpochMs + 1 } ?: 0L)
        return UsageStreakTracker.applyEvents(
            triggers = triggers,
            currentStreaks = if (replayFromScratch) emptyMap() else currentStreaks,
            events = events,
        )
    }

    private fun queryEvents(fromMs: Long, toMs: Long): List<UsageEventRecord>? {
        // Null while the user is locked after a reboot.
        val events: UsageEvents =
            context.getSystemService(UsageStatsManager::class.java).queryEvents(fromMs, toMs) ?: return null
        return buildList {
            val event = UsageEvents.Event()
            while (events.getNextEvent(event)) {
                add(UsageEventRecord(event.timeStamp, event.eventType.toUsageEventType(), event.packageName))
            }
        }
    }

    private fun Int.toUsageEventType() = when (this) {
        UsageEvents.Event.ACTIVITY_RESUMED -> UsageEventType.ACTIVITY_RESUMED
        UsageEvents.Event.SCREEN_NON_INTERACTIVE -> UsageEventType.SCREEN_NON_INTERACTIVE
        UsageEvents.Event.KEYGUARD_SHOWN -> UsageEventType.KEYGUARD_SHOWN
        else -> UsageEventType.OTHER
    }

    private companion object {
        const val MAX_LOOKBACK_MS = 24 * 60 * 60_000L
    }
}

data class LaunchableApp(val packageName: String, val label: String)

/** Every app with a launcher icon except this one, sorted by label. Slow; call it off the main thread. */
fun loadLaunchableApps(context: Context): List<LaunchableApp> {
    val packageManager = context.packageManager
    return packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .distinctBy { it.activityInfo.packageName }
        .filter { it.activityInfo.packageName != context.packageName }
        .map { LaunchableApp(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, LaunchableApp::label).thenBy { it.packageName })
}
