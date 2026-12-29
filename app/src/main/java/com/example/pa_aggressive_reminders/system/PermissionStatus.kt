package com.example.pa_aggressive_reminders.system

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.os.Process
import android.provider.Settings

enum class AppPermission {
    OVERLAY,
    USAGE_ACCESS,
    EXACT_ALARMS,
    NOTIFICATIONS,
    FINE_LOCATION,
    BACKGROUND_LOCATION,
    UNRESTRICTED_BATTERY,
}

/** What tapping a permission's button should do. */
enum class PermissionAction { REQUEST_AT_RUNTIME, OPEN_SETTINGS, NEEDS_FINE_LOCATION }

data class PermissionStatus(val granted: Set<AppPermission>) {

    fun isGranted(permission: AppPermission) = permission in granted

    fun actionFor(permission: AppPermission): PermissionAction = when (permission) {
        AppPermission.NOTIFICATIONS, AppPermission.FINE_LOCATION ->
            if (isGranted(permission)) PermissionAction.OPEN_SETTINGS else PermissionAction.REQUEST_AT_RUNTIME

        AppPermission.BACKGROUND_LOCATION ->
            if (isGranted(AppPermission.FINE_LOCATION)) {
                PermissionAction.OPEN_SETTINGS
            } else {
                PermissionAction.NEEDS_FINE_LOCATION
            }

        else -> PermissionAction.OPEN_SETTINGS
    }

    companion object {
        fun read(context: Context) =
            PermissionStatus(AppPermission.entries.filterTo(mutableSetOf()) { context.isPermissionGranted(it) })
    }
}

private fun Context.isPermissionGranted(permission: AppPermission): Boolean = when (permission) {
    AppPermission.OVERLAY -> Settings.canDrawOverlays(this)
    AppPermission.USAGE_ACCESS -> hasUsageAccess()
    AppPermission.EXACT_ALARMS -> getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    AppPermission.NOTIFICATIONS -> holds(Manifest.permission.POST_NOTIFICATIONS)
    AppPermission.FINE_LOCATION -> holds(Manifest.permission.ACCESS_FINE_LOCATION)
    AppPermission.BACKGROUND_LOCATION -> holds(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    AppPermission.UNRESTRICTED_BATTERY ->
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
}

private fun Context.holds(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** Usage access is granted through an app op; the manifest permission itself always reads as denied. */
private fun Context.hasUsageAccess(): Boolean {
    val mode = getSystemService(AppOpsManager::class.java)
        .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
    return mode == AppOpsManager.MODE_ALLOWED
}

/** Opens the most specific Settings screen for [permission], or this app's details page if there is none. */
fun Context.openPermissionSettings(permission: AppPermission) {
    try {
        startActivity(settingsIntent(permission))
    } catch (_: ActivityNotFoundException) {
        startActivity(appDetailsIntent())
    }
}

private fun Context.settingsIntent(permission: AppPermission): Intent = when (permission) {
    AppPermission.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri())
    AppPermission.USAGE_ACCESS -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
    AppPermission.EXACT_ALARMS -> Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri())
    AppPermission.NOTIFICATIONS ->
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

    AppPermission.FINE_LOCATION, AppPermission.BACKGROUND_LOCATION -> appDetailsIntent()

    // The request dialog closes itself when the exemption is already granted, so show the list instead.
    AppPermission.UNRESTRICTED_BATTERY ->
        if (isPermissionGranted(permission)) {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        } else {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri())
        }
}

private fun Context.appDetailsIntent() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri())

private fun Context.packageUri(): Uri = Uri.fromParts("package", packageName, null)
