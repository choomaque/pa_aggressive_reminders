package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.MessageOrder
import com.example.pa_aggressive_reminders.data.NagMessage
import com.example.pa_aggressive_reminders.data.UnlockMessageCursor
import kotlin.random.Random

/** [updatedCursor] is where the rotation goes on once [message] was shown. */
data class MessagePick(val message: NagMessage, val updatedCursor: UnlockMessageCursor)

/** Picks the next message of a phone-unlock trigger. */
object MessageRotator {

    /**
     * Returns null if [messages] is empty. The messages may have been edited since [cursor] was stored, so it can hold
     * indices that no longer exist.
     */
    fun pickNext(
        messages: List<NagMessage>,
        order: MessageOrder,
        cursor: UnlockMessageCursor,
        random: Random = Random.Default,
    ): MessagePick? {
        if (messages.isEmpty()) return null
        return when (order) {
            MessageOrder.ROUND_ROBIN -> {
                val picked = cursor.nextIndex.mod(messages.size)
                MessagePick(
                    messages[picked],
                    UnlockMessageCursor(nextIndex = (picked + 1) % messages.size, lastIndex = picked),
                )
            }

            MessageOrder.SHUFFLED -> {
                val bag = cursor.remainingBag.filter { it in messages.indices }.distinct()
                    .ifEmpty { refill(messages.size, cursor.lastIndex, random) }
                val picked = bag.first()
                MessagePick(messages[picked], UnlockMessageCursor(remainingBag = bag.drop(1), lastIndex = picked))
            }
        }
    }

    /** Every index once in random order. Doesn't start with [lastIndex] unless it's the only one. */
    private fun refill(size: Int, lastIndex: Int?, random: Random): List<Int> {
        val bag = (0 until size).shuffled(random).toMutableList()
        if (size > 1 && bag[0] == lastIndex) {
            val other = random.nextInt(1, size)
            bag[0] = bag[other]
            bag[other] = lastIndex
        }
        return bag
    }
}
