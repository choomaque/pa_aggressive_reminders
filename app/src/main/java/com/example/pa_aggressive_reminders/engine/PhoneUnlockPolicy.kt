package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.ComboMode
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.Trigger

/** Why a routine can't be saved with its phone-unlock trigger. */
enum class PhoneUnlockIssue {
    DUPLICATE_TRIGGER_IN_ROUTINE,
    SECOND_STANDALONE_ROUTINE,

    /** Another routine shows on any unlock through [ComboMode.ANY]. */
    CONFLICTS_WITH_EXISTING_ANY,
    MUST_COMBINE_WITH_ALL,
}

/**
 * Lets only one routine show on every unlock. While a routine has phone unlock as its only trigger type, all others must
 * combine theirs with another trigger using [ComboMode.ALL]. Disabled routines count, as they can be enabled anytime.
 */
object PhoneUnlockPolicy {

    /** Null if [candidate] may be saved. [savedRoutines] may include its previous version. */
    fun findIssue(candidate: Routine, savedRoutines: List<Routine>): PhoneUnlockIssue? {
        val unlockCount = candidate.triggers.count { it is Trigger.PhoneUnlock }
        if (unlockCount == 0) return null
        if (unlockCount > 1) return PhoneUnlockIssue.DUPLICATE_TRIGGER_IN_ROUTINE

        val others = savedRoutines.filter { it.id != candidate.id && it.usesPhoneUnlock }
        val standaloneExists = others.any { it.isStandalone }
        return when {
            candidate.isStandalone && standaloneExists -> PhoneUnlockIssue.SECOND_STANDALONE_ROUTINE
            candidate.isStandalone && others.any { it.comboMode != ComboMode.ALL } ->
                PhoneUnlockIssue.CONFLICTS_WITH_EXISTING_ANY

            !candidate.isStandalone && standaloneExists && candidate.comboMode != ComboMode.ALL ->
                PhoneUnlockIssue.MUST_COMBINE_WITH_ALL

            else -> null
        }
    }

    private val Routine.usesPhoneUnlock get() = triggers.any { it is Trigger.PhoneUnlock }

    private val Routine.isStandalone get() = usesPhoneUnlock && triggers.all { it is Trigger.PhoneUnlock }
}
