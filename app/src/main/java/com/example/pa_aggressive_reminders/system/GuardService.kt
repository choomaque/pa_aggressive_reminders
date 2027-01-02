package com.example.pa_aggressive_reminders.system

import android.app.ForegroundServiceStartNotAllowedException
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.example.pa_aggressive_reminders.MainActivity
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.ReminderApp
import com.example.pa_aggressive_reminders.data.NagMessage
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.data.UnlockMessageCursor
import com.example.pa_aggressive_reminders.engine.MessageRotator
import com.example.pa_aggressive_reminders.engine.RoutineEvaluator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Shows due routines above other apps. Stops itself once no routine is enabled. */
class GuardService : Service() {

    private val container by lazy { (application as ReminderApp).container }
    private val powerManager by lazy { getSystemService(PowerManager::class.java) }
    private val keyguardManager by lazy { getSystemService(KeyguardManager::class.java) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val evaluationMutex = Mutex()
    private var pollJob: Job? = null
    private var isGuarding = false
    private var lastStartId = 0

    /** Changed only under [evaluationMutex], so an evaluation never sees a half-finished close. */
    private var shownRoutineId: String? = null

    private val systemEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                LocationManager.PROVIDERS_CHANGED_ACTION -> container.syncGeofences(force = true)
                Intent.ACTION_SCREEN_OFF -> stopPolling()
                // Only acts if the last attempt failed, for example because there was no location fix after booting.
                else -> container.syncGeofences()
            }
            requestEvaluation(phoneUnlocked = intent.action == Intent.ACTION_USER_PRESENT)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!enterForeground()) {
            stopSelf()
            return
        }
        isGuarding = true
        val systemEvents = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
            // Waking the phone before it locks itself sends no ACTION_USER_PRESENT.
            addAction(Intent.ACTION_SCREEN_ON)
            // Android 17 doesn't deliver this one to receivers declared in the manifest.
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
        }
        // SystemUI sends ACTION_USER_PRESENT under its own uid, so a non-exported receiver never gets it.
        // Exporting is safe: only the system may send these actions.
        registerReceiver(systemEventReceiver, systemEvents, RECEIVER_EXPORTED)
        scope.launch {
            container.routineStore.routines.collect { routines ->
                // Both outlive this service, which the evaluation stops once nothing is enabled.
                container.locationResolver.resolvePending(routines)
                container.syncGeofences()
                evaluateNow()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isGuarding) return START_NOT_STICKY
        lastStartId = startId
        if (intent?.getBooleanExtra(EXTRA_RESYNC_GEOFENCES, false) == true) container.syncGeofences(force = true)
        requestEvaluation()
        return START_STICKY
    }

    override fun onDestroy() {
        if (isGuarding) unregisterReceiver(systemEventReceiver)
        scope.cancel()
        // Nothing would handle its Close button anymore.
        if (shownRoutineId != null) container.overlayController.dismiss()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun requestEvaluation(phoneUnlocked: Boolean = false) {
        scope.launch { evaluateNow(phoneUnlocked = phoneUnlocked) }
    }

    private suspend fun evaluateNow(
        mayShow: Boolean = true,
        phoneUnlocked: Boolean = false,
    ) = evaluationMutex.withLock {
        val routines = container.routineStore.routines.first().filter { it.enabled }
        if (shownRoutineId != null && routines.none { it.id == shownRoutineId }) {
            shownRoutineId = null
            container.overlayController.dismiss()
        }
        if (routines.isEmpty()) {
            container.alarmScheduler.cancel()
            stopPolling()
            stopSelf(lastStartId) // Keeps running if another start is already on its way.
            return@withLock
        }

        val usageTriggers = routines.flatMap { it.triggers }.filterIsInstance<Trigger.AppUsage>()
        val permissions = PermissionStatus.read(this)
        val tracksUsage = usageTriggers.isNotEmpty() && permissions.isGranted(AppPermission.USAGE_ACCESS)

        val storedState = container.runtimeStateStore.state.first()
        val streaks = if (tracksUsage && isUnlocked()) {
            withContext(Dispatchers.IO) {
                container.usageMonitor.updateStreaks(
                    usageTriggers,
                    storedState.usageStreakStartedAtMillis,
                    System.currentTimeMillis(),
                )
            }
        } else {
            emptyMap()
        }

        val result = RoutineEvaluator.evaluate(
            routines = routines,
            state = storedState.copy(usageStreakStartedAtMillis = streaks),
            nowMs = System.currentTimeMillis(),
            currentlyShowingRoutineId = shownRoutineId,
            canShowOverlay = mayShow && isUnlocked() && permissions.isGranted(AppPermission.OVERLAY) &&
                !container.overlayController.isShowing, // The test overlay may be up.
            phoneUnlocked = phoneUnlocked,
        )
        val cursorUpdate = result.routineToShow?.let {
            show(it, result.showUnlockMessage, storedState.unlockMessageCursors)
        }
        if (result.updatedState != storedState || cursorUpdate != null) {
            // Only what was computed here: a geofence transition may have been saved in the meantime.
            container.runtimeStateStore.update {
                it.copy(
                    pendingRoutineIds = result.updatedState.pendingRoutineIds,
                    pendingUnlockRoutineIds = result.updatedState.pendingUnlockRoutineIds,
                    usageStreakStartedAtMillis = result.updatedState.usageStreakStartedAtMillis,
                    unlockMessageCursors = it.unlockMessageCursors + listOfNotNull(cursorUpdate),
                )
            }
        }

        val nextWakeAtMillis = result.nextWakeAtMillis
        if (nextWakeAtMillis == null) {
            container.alarmScheduler.cancel()
        } else {
            container.alarmScheduler.schedule(nextWakeAtMillis)
        }
        if (tracksUsage && isUnlocked()) startPolling() else stopPolling()
    }

    /**
     * With [showUnlockMessage], shows the routine's next phone-unlock message instead of its own text, if it has any.
     * Returns the advanced cursor with its trigger id, or null if no such message was shown.
     */
    private fun show(
        routine: Routine,
        showUnlockMessage: Boolean,
        cursors: Map<String, UnlockMessageCursor>,
    ): Pair<String, UnlockMessageCursor>? {
        val trigger = routine.triggers.filterIsInstance<Trigger.PhoneUnlock>()
            .firstOrNull { it.messages.isNotEmpty() }
            .takeIf { showUnlockMessage }
        val pick = trigger?.let {
            MessageRotator.pickNext(it.messages, it.order, cursors[it.id] ?: UnlockMessageCursor())
        }
        val message = pick?.message ?: NagMessage(routine.title, routine.description)
        val shown = container.overlayController.show(
            title = message.title,
            description = message.description,
            cooldownSeconds = routine.cooldownSeconds,
            onClosed = { dismissedByUser -> onOverlayClosed(routine.id, dismissedByUser) },
        )
        if (!shown) return null
        shownRoutineId = routine.id
        container.alertNotifier.alert(routine, message.title, message.description)
        return pick?.let { trigger.id to it.updatedCursor }
    }

    private fun onOverlayClosed(routineId: String, dismissedByUser: Boolean) {
        val closedAtMillis = System.currentTimeMillis()
        container.alertNotifier.clear()
        scope.launch {
            evaluationMutex.withLock {
                if (shownRoutineId == routineId) shownRoutineId = null
                if (dismissedByUser) {
                    container.runtimeStateStore.update { RoutineEvaluator.markDismissed(it, routineId, closedAtMillis) }
                }
            }
            // If the system removed the overlay, wait for the next poll or alarm instead of fighting it in a loop.
            evaluateNow(mayShow = dismissedByUser)
        }
    }

    private fun isUnlocked() = powerManager.isInteractive && !keyguardManager.isKeyguardLocked

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                delay(POLL_INTERVAL_MS)
                requestEvaluation() // In its own job, so stopping the poll can't cut an evaluation short.
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun enterForeground(): Boolean {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.guard_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.guard_notification_title))
            .setContentText(getString(R.string.guard_notification_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
        return try {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            true
        } catch (e: ForegroundServiceStartNotAllowedException) {
            Log.w(TAG, "Not allowed to run in the foreground right now", e)
            false
        }
    }

    companion object {
        private const val TAG = "GuardService"
        private const val CHANNEL_ID = "guard_status"
        private const val NOTIFICATION_ID = 1
        private const val POLL_INTERVAL_MS = 15_000L
        private const val EXTRA_RESYNC_GEOFENCES = "resync_geofences"

        /** Starts the service, or makes a running one evaluate again. */
        fun start(context: Context, resyncGeofences: Boolean = false) {
            val intent = Intent(context, GuardService::class.java).putExtra(EXTRA_RESYNC_GEOFENCES, resyncGeofences)
            try {
                context.startForegroundService(intent)
            } catch (e: ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "Not allowed to start from the background right now", e)
            }
        }
    }
}
