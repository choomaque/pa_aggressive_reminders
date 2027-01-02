package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.MessageOrder
import com.example.pa_aggressive_reminders.data.NagMessage
import com.example.pa_aggressive_reminders.data.UnlockMessageCursor
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageRotatorTest {

    @Test
    fun emptyPoolHasNothingToPick() {
        for (order in MessageOrder.entries) {
            assertNull("$order", MessageRotator.pickNext(emptyList(), order, UnlockMessageCursor(nextIndex = 3)))
        }
    }

    @Test
    fun singleMessageRepeats() {
        for (order in MessageOrder.entries) {
            assertEquals("$order", listOf(0, 0, 0), draw(pool(1), order, count = 3).first)
        }
    }

    @Test
    fun roundRobinWrapsAround() {
        val (picked, cursor) = draw(pool(3), MessageOrder.ROUND_ROBIN, count = 7)

        assertEquals(listOf(0, 1, 2, 0, 1, 2, 0), picked)
        assertEquals(UnlockMessageCursor(nextIndex = 1, lastIndex = 0), cursor)
    }

    @Test
    fun roundRobinSurvivesShrinkingAndGrowingPools() {
        val cursor = UnlockMessageCursor(nextIndex = 4, lastIndex = 3)

        assertEquals(1, draw(pool(3), MessageOrder.ROUND_ROBIN, cursor).first.single())
        assertEquals(4, draw(pool(6), MessageOrder.ROUND_ROBIN, cursor).first.single())
        assertEquals(2, draw(pool(3), MessageOrder.ROUND_ROBIN, UnlockMessageCursor(nextIndex = -1)).first.single())
    }

    @Test
    fun shuffledShowsEveryMessageOncePerCycleWithoutRepeatingAcrossCycles() {
        for (size in 2..5) {
            for (seed in 0 until 200) {
                val picked = draw(pool(size), MessageOrder.SHUFFLED, count = size * 6, random = Random(seed)).first

                for (cycle in picked.chunked(size)) assertEquals("seed $seed", pool(size).indices.toList(), cycle.sorted())
                for ((previous, next) in picked.zipWithNext()) assertNotEquals("seed $seed: $picked", previous, next)
            }
        }
    }

    @Test
    fun shuffledUsesDifferentOrders() {
        val firstCycles = (0 until 200).map { draw(pool(3), MessageOrder.SHUFFLED, count = 3, random = Random(it)).first }

        assertEquals(6, firstCycles.distinct().size)
    }

    @Test
    fun shuffledDropsRemovedAndDuplicateIndices() {
        val cursor = UnlockMessageCursor(remainingBag = listOf(5, 1, 1, -1, 0), lastIndex = 2)

        val (picked, updated) = draw(pool(3), MessageOrder.SHUFFLED, cursor)

        assertEquals(listOf(1), picked)
        assertEquals(UnlockMessageCursor(remainingBag = listOf(0), lastIndex = 1), updated)
    }

    @Test
    fun shuffledRefillsWhenOnlyRemovedMessagesAreLeft() {
        val cursor = UnlockMessageCursor(remainingBag = listOf(4, 3), lastIndex = 1)

        for (seed in 0 until 50) {
            val picked = draw(pool(3), MessageOrder.SHUFFLED, cursor, count = 3, random = Random(seed)).first

            assertEquals(listOf(0, 1, 2), picked.sorted())
            assertNotEquals(1, picked.first())
        }
    }

    @Test
    fun shuffledPicksUpAddedMessagesOnTheNextRefill() {
        val midCycle = UnlockMessageCursor(remainingBag = listOf(2, 0), lastIndex = 1)

        val picked = draw(pool(4), MessageOrder.SHUFFLED, midCycle, count = 6).first

        assertEquals(listOf(2, 0), picked.take(2))
        assertEquals(listOf(0, 1, 2, 3), picked.drop(2).sorted())
    }

    @Test
    fun switchingToShuffledDoesNotRepeatTheLastMessage() {
        val (inOrder, cursor) = draw(pool(3), MessageOrder.ROUND_ROBIN, count = 2)
        assertEquals(listOf(0, 1), inOrder)

        for (seed in 0 until 50) {
            assertNotEquals(1, draw(pool(3), MessageOrder.SHUFFLED, cursor, random = Random(seed)).first.single())
        }
    }

    @Test
    fun roundRobinDiscardsTheShuffledBag() {
        val midCycle = UnlockMessageCursor(remainingBag = listOf(2, 0), lastIndex = 1)

        val (picked, cursor) = draw(pool(3), MessageOrder.ROUND_ROBIN, midCycle)

        assertEquals(listOf(0), picked)
        assertEquals(UnlockMessageCursor(nextIndex = 1, lastIndex = 0), cursor)
    }

    private fun pool(size: Int) = List(size) { NagMessage("Message $it", "Text $it") }

    /** Indices of the next [count] messages, and the cursor after them. */
    private fun draw(
        messages: List<NagMessage>,
        order: MessageOrder,
        start: UnlockMessageCursor = UnlockMessageCursor(),
        count: Int = 1,
        random: Random = Random(1),
    ): Pair<List<Int>, UnlockMessageCursor> {
        var cursor = start
        val picked = List(count) {
            val pick = MessageRotator.pickNext(messages, order, cursor, random)!!
            cursor = pick.updatedCursor
            messages.indexOf(pick.message)
        }
        return picked to cursor
    }
}
