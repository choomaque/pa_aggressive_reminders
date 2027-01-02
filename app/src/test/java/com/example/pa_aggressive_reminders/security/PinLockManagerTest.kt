package com.example.pa_aggressive_reminders.security

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.pa_aggressive_reminders.data.PinLoadState
import com.example.pa_aggressive_reminders.data.PinRecord
import com.example.pa_aggressive_reminders.data.PinStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinLockManagerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy {
        PinStore(
            PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "pin_prefs.preferences_pb") },
            logError = { _, _ -> },
        )
    }
    private var now = 1_800_000_000_000L
    private var autoLockCount = 0

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun settingAPinKeepsTheSessionUnlocked() = runTest {
        val manager = newManager()
        assertEquals(PinResult.ACCEPTED, manager.setInitialPin(PIN))

        assertTrue(manager.isUnlocked.value)
        assertTrue(PinCrypto.verifyPin(PIN, savedRecord()))
        assertEquals(PIN.length, savedRecord().pinLength)
        assertEquals(PinResult.IGNORED, manager.setInitialPin(NEW_PIN))
    }

    @Test
    fun startsLockedAndUnlocksWithTheRightPin() = runTest {
        val manager = managerWithPin()
        assertFalse(manager.isUnlocked.value)

        assertEquals(PinResult.WRONG_PIN, manager.unlock(WRONG_PIN))
        assertFalse(manager.isUnlocked.value)
        assertEquals(PinResult.ACCEPTED, manager.unlock(PIN))
        assertTrue(manager.isUnlocked.value)
        assertEquals(0, savedRecord().failedAttempts)
    }

    @Test
    fun unlockChangeAndDisableShareOneBackoff() = runTest {
        val manager = managerWithPin()
        repeat(2) { assertEquals(PinResult.WRONG_PIN, manager.unlock(WRONG_PIN)) }
        repeat(2) { assertEquals(PinResult.WRONG_PIN, manager.changePin(WRONG_PIN, NEW_PIN)) }
        assertEquals(0L, savedRecord().lockedUntilEpochMillis)
        assertEquals(PinResult.WRONG_PIN, manager.disablePin(WRONG_PIN))
        assertEquals(now + 30_000L, savedRecord().lockedUntilEpochMillis)

        now += 29_999L
        assertEquals(PinResult.IGNORED, manager.unlock(PIN))
        assertEquals(5, savedRecord().failedAttempts)

        now += 1L
        assertEquals(PinResult.WRONG_PIN, manager.unlock(WRONG_PIN))
        assertEquals(now + 60_000L, savedRecord().lockedUntilEpochMillis)

        now += 60_000L
        assertEquals(PinResult.ACCEPTED, manager.unlock(PIN))
        assertEquals(0, savedRecord().failedAttempts)
        assertEquals(0L, savedRecord().lockedUntilEpochMillis)
    }

    @Test
    fun secondSubmitIsIgnoredWhileTheFirstIsRunning() = runTest {
        val manager = managerWithPin()
        val first = scope.async(start = CoroutineStart.UNDISPATCHED) { manager.unlock(WRONG_PIN) }
        assertEquals(PinResult.IGNORED, manager.unlock(WRONG_PIN))

        assertEquals(PinResult.WRONG_PIN, first.await())
        assertEquals(1, savedRecord().failedAttempts)
        assertFalse(manager.isBusy.value)
    }

    @Test
    fun changeAndDisableReplaceThePin() = runTest {
        val manager = managerWithPin()
        assertEquals(PIN.length, savedRecord().pinLength)
        assertEquals(PinResult.ACCEPTED, manager.changePin(PIN, NEW_PIN))
        assertEquals(NEW_PIN.length, savedRecord().pinLength)
        assertEquals(PinResult.WRONG_PIN, manager.unlock(PIN))

        assertEquals(PinResult.ACCEPTED, manager.disablePin(NEW_PIN))
        assertEquals(PinLoadState.Unset, store.state.first())
    }

    @Test
    fun pinFromEarlierRulesKeepsWorkingButCannotBeSetAgain() = runTest {
        for (oldPin in listOf("Older−Pin-12", "Пароль-дом-١")) {
            assertFalse(oldPin, PinPolicy.isValidPin(oldPin))
            store.save(PinCrypto.hashPin(oldPin, iterations = 10))
            val manager = newManager()
            manager.loadState.first { it is PinLoadState.Set }

            assertEquals(oldPin, PinResult.ACCEPTED, manager.unlock(oldPin))
            assertEquals(oldPin, PinResult.IGNORED, manager.changePin(oldPin, oldPin))
            assertEquals(oldPin, PinResult.ACCEPTED, manager.disablePin(oldPin))
            assertEquals(oldPin, PinResult.IGNORED, manager.setInitialPin(oldPin))
        }
    }

    @Test
    fun pinOfAnImpossibleLengthIsNotAnAttempt() = runTest {
        val manager = managerWithPin()
        assertEquals(PinResult.IGNORED, manager.unlock("Short-12345"))
        assertEquals(PinResult.IGNORED, manager.unlock(PIN.padEnd(257, 'x')))
        assertEquals(0, savedRecord().failedAttempts)

        assertEquals(PinResult.WRONG_PIN, manager.unlock("only letters"))
        assertEquals(1, savedRecord().failedAttempts)
    }

    @Test
    fun locksWhenTheScreenTurnsOff() = runTest {
        val manager = managerWithPin().apply { unlock(PIN) }
        manager.onScreenOff()

        assertFalse(manager.isUnlocked.value)
        assertEquals(1, autoLockCount)
        manager.onActivityResume(0L) // Already locked, so this isn't another lock.
        assertEquals(1, autoLockCount)
    }

    @Test
    fun locksAfterTwoMinutesInTheBackgroundButNotOnRotation() = runTest {
        val manager = managerWithPin().apply { unlock(PIN) }
        manager.onActivityStop(0L, isChangingConfigurations = true)
        manager.onActivityResume(500_000L)
        assertTrue(manager.isUnlocked.value)

        manager.onActivityStop(500_000L, isChangingConfigurations = false)
        manager.onActivityResume(619_999L)
        assertTrue(manager.isUnlocked.value)

        manager.onActivityStop(700_000L, isChangingConfigurations = false)
        manager.onActivityResume(820_000L)
        assertFalse(manager.isUnlocked.value)
        assertEquals(1, autoLockCount)
    }

    @Test
    fun screenOffDuringAnUnlockLocksOnResume() = runTest {
        // Slow enough for the screen to turn off before the check finishes.
        val manager = managerWithPin(iterations = PinCrypto.DEFAULT_ITERATIONS)
        val unlock = scope.async(start = CoroutineStart.UNDISPATCHED) { manager.unlock(PIN) }
        manager.onScreenOff()
        assertEquals(PinResult.ACCEPTED, unlock.await())

        manager.onActivityResume(1_000L)
        assertFalse(manager.isUnlocked.value)
    }

    @Test
    fun neverLocksWithoutAPin() = runTest {
        val manager = newManager()
        manager.loadState.first { it == PinLoadState.Unset }
        manager.onActivityStop(0L, isChangingConfigurations = false)
        manager.onScreenOff()
        manager.onActivityResume(500_000L)
        assertEquals(0, autoLockCount)
    }

    @Test
    fun lockoutEndsWithinFifteenMinutesAfterTheClockWasSetBack() = runTest {
        val oneYearMs = 365L * 24 * 3_600_000
        val manager = managerWithPin { it.copy(failedAttempts = 5, lockedUntilEpochMillis = now + oneYearMs) }
        manager.onActivityResume(0L)
        store.state.first { it is PinLoadState.Set && it.record.lockedUntilEpochMillis == now + 900_000L }

        now += 900_000L
        assertEquals(PinResult.ACCEPTED, manager.unlock(PIN))
    }

    private fun newManager() = PinLockManager(store, scope, nowEpochMs = { now }).also { manager ->
        manager.onAutoLocked = { autoLockCount++ }
    }

    private suspend fun managerWithPin(iterations: Int = 10, edit: (PinRecord) -> PinRecord = { it }): PinLockManager {
        store.save(edit(PinCrypto.hashPin(PIN, iterations)))
        return newManager().also { manager -> manager.loadState.first { it is PinLoadState.Set } }
    }

    private suspend fun savedRecord() = (store.state.first() as PinLoadState.Set).record

    private fun runTest(block: suspend () -> Unit) = runBlocking { withTimeout(20_000L) { block() } }

    private companion object {
        const val PIN = "Correct-1234"
        const val WRONG_PIN = "Incorrect-00"
        const val NEW_PIN = "Longer×÷√€Pin-5678"
    }
}
