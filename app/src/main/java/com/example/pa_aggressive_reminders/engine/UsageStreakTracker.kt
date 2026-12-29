package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.Trigger

enum class UsageEventType { ACTIVITY_RESUMED, SCREEN_NON_INTERACTIVE, KEYGUARD_SHOWN, OTHER }

data class UsageEventRecord(
    val timeEpochMs: Long,
    val type: UsageEventType,
    val packageName: String?,
)

/** Tracks unbroken use of each trigger's apps, with no grace period for leaving them. */
object UsageStreakTracker {

    /**
     * Returns trigger id to streak start after replaying [events] on top of [currentStreaks]. Triggers without
     * a running streak, or no longer in [triggers], are absent.
     */
    fun applyEvents(
        triggers: List<Trigger.AppUsage>,
        currentStreaks: Map<String, Long>,
        events: List<UsageEventRecord>,
    ): Map<String, Long> {
        val triggerIds = triggers.mapTo(mutableSetOf()) { it.id }
        val streaks = currentStreaks.filterKeys { it in triggerIds }.toMutableMap()
        for (event in events.sortedBy { it.timeEpochMs }) {
            when (event.type) {
                UsageEventType.SCREEN_NON_INTERACTIVE, UsageEventType.KEYGUARD_SHOWN -> streaks.clear()

                UsageEventType.ACTIVITY_RESUMED -> {
                    val packageName = event.packageName ?: continue
                    for (trigger in triggers) {
                        if (packageName in trigger.packageNames) {
                            streaks.putIfAbsent(trigger.id, event.timeEpochMs)
                        } else {
                            streaks.remove(trigger.id)
                        }
                    }
                }

                // Includes pauses, which also happen when moving between screens of the same app.
                UsageEventType.OTHER -> Unit
            }
        }
        return streaks
    }
}
