package com.mantz_it.rfanalyzer

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import com.mantz_it.rfanalyzer_ipc.digiext.DigitalExtensionApps
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * <h1>RF Analyzer - App Diagnostics</h1>
 *
 * Module:      AppDiagnostics.kt
 * Description: What a support log needs to know about the app and the phone, logged once per
 *              process start: versions, the phone's USB host support, the installed extension,
 *              and how the previous processes ended (crash, native crash, ANR, killed for memory).
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
object AppDiagnostics {
    private const val TAG = "AppDiagnostics"
    private const val PREFS = "diagnostics"
    private const val KEY_LAST_EXIT = "lastLoggedExitTimestamp"

    fun logProcessStart(context: Context) {
        try {
            logEnvironment(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) logPreviousExits(context)
        } catch (e: RuntimeException) {
            Log.w(TAG, "logProcessStart: $e")
        }
    }

    private fun logEnvironment(context: Context) {
        val pm = context.packageManager
        val device = if (Build.MODEL.startsWith(Build.MANUFACTURER, ignoreCase = true)) Build.MODEL else "${Build.MANUFACTURER} ${Build.MODEL}"
        Log.i(TAG, "RF Analyzer ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.FLAVOR} ${BuildConfig.BUILD_TYPE}) " +
            "on $device (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), " +
            "ABI ${Build.SUPPORTED_ABIS.firstOrNull()}, max heap ${Runtime.getRuntime().maxMemory() / 1024 / 1024} MB, " +
            "USB host: ${if (pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) "yes" else "NO"}")
        val extension = try {
            pm.getPackageInfo(DigitalExtensionApps.EXTENSION_PACKAGE, 0).let { "${it.versionName} (${PackageInfoCompat.getLongVersionCode(it)})" }
        } catch (_: PackageManager.NameNotFoundException) {
            "not installed"
        }
        Log.i(TAG, "RFA Digital: $extension")
    }

    private fun logPreviousExits(context: Context) {
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastLogged = prefs.getLong(KEY_LAST_EXIT, 0L)
        val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
            .filter { it.timestamp > lastLogged }
            .sortedBy { it.timestamp }
        if (exits.isEmpty()) return
        val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT).withZone(ZoneId.systemDefault())
        for (exit in exits) {
            Log.i(TAG, "Previous process ${exit.pid} ended ${format.format(Instant.ofEpochMilli(exit.timestamp))}: " +
                "${reasonName(exit.reason)} (status ${exit.status}, ${importanceName(exit.importance)}" +
                (if (exit.pss > 0) ", pss ${exit.pss / 1024} MB, rss ${exit.rss / 1024} MB)" else ")") +
                (exit.description?.let { ": $it" } ?: ""))
        }
        prefs.edit { putLong(KEY_LAST_EXIT, exits.last().timestamp) }
    }

    private fun reasonName(reason: Int) = when (reason) {
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE CRASH"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency died"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource usage"
        ApplicationExitInfo.REASON_EXIT_SELF -> "exited by itself"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization failure"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "killed: low memory"
        ApplicationExitInfo.REASON_OTHER -> "killed by the system (other)"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission change"
        ApplicationExitInfo.REASON_SIGNALED -> "signaled"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "user requested (force stop, update or swipe)"
        ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
        14 -> "freezer" // REASON_FREEZER, API 33
        15 -> "package state change" // REASON_PACKAGE_STATE_CHANGE, API 34
        16 -> "package updated" // REASON_PACKAGE_UPDATED, API 34
        else -> "reason $reason"
    }

    private fun importanceName(importance: Int) = when (importance) {
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "foreground"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "foreground service"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "visible"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "perceptible"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "background service"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "cached"
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE -> "gone"
        else -> "importance $importance"
    }
}
