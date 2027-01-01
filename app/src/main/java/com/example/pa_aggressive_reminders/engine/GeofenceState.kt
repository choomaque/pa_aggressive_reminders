package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.RuntimeState

/** Request ids of the shop geofences the device is inside. */
data class InsideGeofences(val keys: Set<String>) {
    /** A trigger counts as inside while the device is in at least one of its locations. */
    val triggerIds: Set<String> = keys.mapNotNullTo(mutableSetOf(), GeofenceSelector::triggerIdOf)
}

/** Tracks each location on its own, so leaving one shop doesn't end a trigger that is still inside another. */
object GeofenceState {

    /** Ignores ids that don't belong to a shop, such as the re-center bubble. */
    fun applyTransition(currentKeys: Set<String>, requestIds: Collection<String>, isEnter: Boolean): InsideGeofences {
        val shopIds = requestIds.filterTo(mutableSetOf()) { GeofenceSelector.triggerIdOf(it) != null }
        return InsideGeofences(if (isEnter) currentKeys + shopIds else currentKeys - shopIds)
    }

    /** Drops every key not in [validKeys]. No exit event will ever arrive for those. */
    fun prune(currentKeys: Set<String>, validKeys: Set<String>) = InsideGeofences(currentKeys intersect validKeys)
}

fun RuntimeState.withInside(inside: InsideGeofences): RuntimeState =
    copy(insideGeofenceKeys = inside.keys, insideGeofenceTriggerIds = inside.triggerIds)
