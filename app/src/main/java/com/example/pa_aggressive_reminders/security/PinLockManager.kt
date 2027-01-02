package com.example.pa_aggressive_reminders.security

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.example.pa_aggressive_reminders.data.PinLoadState
import com.example.pa_aggressive_reminders.data.PinStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class PinResult {
    ACCEPTED,
    WRONG_PIN,

    /** Nothing was checked or changed, for example during a lockout or while another attempt is running. */
    IGNORED,
}

/**
 * Knows whether the app's screens are locked, and makes every use of the PIN share one failed-attempt counter.
 * Call the `on...` functions on the main thread.
 */
class PinLockManager(
    private val pinStore: PinStore,
    private val scope: CoroutineScope,
    private val nowEpochMs: () -> Long = System::currentTimeMillis,
) {
    val loadState: StateFlow<PinLoadState> =
        pinStore.state.stateIn(scope, SharingStarted.Eagerly, PinLoadState.Loading)

    private val mutableIsUnlocked = MutableStateFlow(false)

    /** Only matters while a PIN is set. */
    val isUnlocked: StateFlow<Boolean> = mutableIsUnlocked.asStateFlow()

    private val mutableIsBusy = MutableStateFlow(false)

    /** True while a PIN is being checked or saved. Further attempts are ignored until then. */
    val isBusy: StateFlow<Boolean> = mutableIsBusy.asStateFlow()

    /** Called on the main thread when the app locks itself, while its screens are still there. */
    var onAutoLocked: (() -> Unit)? = null

    private val mutex = Mutex()
    private var backgroundedAtElapsedMs: Long? = null

    /** Also catches the screen turning off during an attempt that unlocks the app a moment later. */
    @Volatile
    private var screenTurnedOff = false

    suspend fun unlock(pin: String): PinResult = attempt {
        checkPin(pin).also { if (it == PinResult.ACCEPTED) mutableIsUnlocked.value = true }
    }

    suspend fun setInitialPin(pin: String): PinResult = attempt {
        if (!PinPolicy.isValidPin(pin) || pinStore.state.first() != PinLoadState.Unset) return@attempt PinResult.IGNORED
        val record = PinCrypto.hashPin(pin)
        mutableIsUnlocked.value = true // Before saving, or the lock screen would flash up.
        pinStore.save(record)
        PinResult.ACCEPTED
    }

    suspend fun changePin(currentPin: String, newPin: String): PinResult = attempt {
        if (!PinPolicy.isValidPin(newPin)) return@attempt PinResult.IGNORED
        checkPin(currentPin).also { if (it == PinResult.ACCEPTED) pinStore.save(PinCrypto.hashPin(newPin)) }
    }

    suspend fun disablePin(currentPin: String): PinResult = attempt {
        checkPin(currentPin).also { if (it == PinResult.ACCEPTED) pinStore.clear() }
    }

    fun onActivityResume(nowElapsedMs: Long) {
        val shouldLock = PinPolicy.shouldLockOnResume(
            hasPin = loadState.value is PinLoadState.Set,
            isUnlocked = isUnlocked.value,
            screenTurnedOff = screenTurnedOff,
            backgroundedAtElapsedMs = backgroundedAtElapsedMs,
            nowElapsedMs = nowElapsedMs,
        )
        backgroundedAtElapsedMs = null
        screenTurnedOff = false
        if (shouldLock) lock()
        scope.launch { capLockout() }
    }

    fun onActivityStop(nowElapsedMs: Long, isChangingConfigurations: Boolean) {
        if (!isChangingConfigurations) backgroundedAtElapsedMs = nowElapsedMs
    }

    fun onScreenOff() {
        screenTurnedOff = true
        if (loadState.value is PinLoadState.Set) lock()
    }

    /** Call once per process. GuardService can't do this, as it only runs while a routine is enabled. */
    fun registerScreenOffReceiver(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onScreenOff()
        }
        // Exporting is safe: only the system may send this action.
        context.applicationContext.registerReceiver(
            receiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            Context.RECEIVER_EXPORTED,
        )
    }

    private fun lock() {
        if (mutableIsUnlocked.compareAndSet(expect = true, update = false)) onAutoLocked?.invoke()
    }

    private suspend fun attempt(block: suspend () -> PinResult): PinResult {
        if (!mutableIsBusy.compareAndSet(expect = false, update = true)) return PinResult.IGNORED
        screenTurnedOff = false
        // Not in the caller's scope: closing the screen mustn't keep a failed attempt from being counted.
        return scope.async(Dispatchers.Default) {
            try {
                mutex.withLock { block() }
            } finally {
                mutableIsBusy.value = false
            }
        }.await()
    }

    /** Compares [pin] with the stored one and saves the outcome. */
    private suspend fun checkPin(pin: String): PinResult {
        val record = (pinStore.state.first() as? PinLoadState.Set)?.record ?: return PinResult.IGNORED
        val isLockedOut = PinPolicy.remainingLockoutMillis(record.lockedUntilEpochMillis, nowEpochMs()) > 0L
        if (isLockedOut || !PinPolicy.hasValidLength(pin)) return PinResult.IGNORED

        val isCorrect = PinCrypto.verifyPin(pin, record)
        val failedAttempts = if (isCorrect) 0 else record.failedAttempts + 1
        pinStore.save(
            record.copy(
                failedAttempts = failedAttempts,
                lockedUntilEpochMillis = PinPolicy.lockedUntilMillis(failedAttempts, nowEpochMs()),
            ),
        )
        return if (isCorrect) PinResult.ACCEPTED else PinResult.WRONG_PIN
    }

    /** Shortens a lockout that would outlast the longest wait because the clock was set back. */
    private suspend fun capLockout() = mutex.withLock {
        val record = (pinStore.state.first() as? PinLoadState.Set)?.record ?: return@withLock
        val latestEnd = nowEpochMs() + PinPolicy.MAX_BACKOFF_MS
        if (record.lockedUntilEpochMillis > latestEnd) pinStore.save(record.copy(lockedUntilEpochMillis = latestEnd))
    }
}
