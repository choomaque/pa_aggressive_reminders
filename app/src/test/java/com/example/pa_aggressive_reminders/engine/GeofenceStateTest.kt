package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.RuntimeState
import org.junit.Assert.assertEquals
import org.junit.Test

class GeofenceStateTest {

    private val shop1 = GeofenceSelector.shopRequestId("g1", "e1")
    private val shop2 = GeofenceSelector.shopRequestId("g1", "e2")
    private val otherShop = GeofenceSelector.shopRequestId("g2", "e3")

    @Test
    fun triggerStaysInsideUntilItsLastShopIsLeft() {
        val both = GeofenceState.applyTransition(emptySet(), listOf(shop1, shop2), isEnter = true)
        assertEquals(setOf(shop1, shop2), both.keys)
        assertEquals(setOf("g1"), both.triggerIds)

        val onlySecond = GeofenceState.applyTransition(both.keys, listOf(shop1), isEnter = false)
        assertEquals(setOf(shop2), onlySecond.keys)
        assertEquals(setOf("g1"), onlySecond.triggerIds)

        val none = GeofenceState.applyTransition(onlySecond.keys, listOf(shop2), isEnter = false)
        assertEquals(InsideGeofences(emptySet()), none)
        assertEquals(emptySet<String>(), none.triggerIds)
    }

    @Test
    fun repeatedTransitionsChangeNothing() {
        assertEquals(setOf(shop1), GeofenceState.applyTransition(setOf(shop1), listOf(shop1), isEnter = true).keys)
        assertEquals(setOf(shop1), GeofenceState.applyTransition(setOf(shop1), listOf(shop2), isEnter = false).keys)
    }

    @Test
    fun recenterBubbleIsIgnored() {
        for (isEnter in listOf(true, false)) {
            val ids = listOf(GeofenceSelector.RECENTER_REQUEST_ID)
            assertEquals(setOf(shop1), GeofenceState.applyTransition(setOf(shop1), ids, isEnter).keys)
        }
    }

    @Test
    fun pruningDropsKeysThatAreNoLongerValid() {
        val pruned = GeofenceState.prune(setOf(shop1, otherShop), validKeys = setOf(otherShop, shop2))

        assertEquals(setOf(otherShop), pruned.keys)
        assertEquals(setOf("g2"), pruned.triggerIds)
        assertEquals(emptySet<String>(), GeofenceState.prune(setOf(shop1), emptySet()).triggerIds)
    }

    @Test
    fun runtimeStateKeepsItsOtherFields() {
        val state = RuntimeState(pendingRoutineIds = listOf("r1"), insideGeofenceTriggerIds = setOf("old"))

        assertEquals(
            state.copy(insideGeofenceKeys = setOf(shop1), insideGeofenceTriggerIds = setOf("g1")),
            state.withInside(InsideGeofences(setOf(shop1))),
        )
    }
}
