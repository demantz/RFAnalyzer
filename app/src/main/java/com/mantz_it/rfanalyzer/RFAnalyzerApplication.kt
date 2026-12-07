package com.mantz_it.rfanalyzer

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.system.ErrnoException
import android.system.Os
import android.util.Log
import com.mantz_it.nativedsp.NativeStderr
import com.mantz_it.rfanalyzer.database.AppStateRepository
import com.mantz_it.rfanalyzer.digiext.DigitalExtensionConnection
import com.mantz_it.rfanalyzer.digiext.DigitalFeatures
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * <h1>RF Analyzer - Application Class</h1>
 *
 * Module:      RFAnalyzerApplication.kt
 * Description: The application class of the app (uses Hilt for dependency injection).
 *
 * @author Dennis Mantz
 * Copyright (C) 2025 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */


@HiltAndroidApp
class RFAnalyzerApplication : Application() {
    @Inject lateinit var appStateRepository: AppStateRepository

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        LogcatLogger.installCrashHandler()
        AppDiagnostics.logProcessStart(this)
        // The SDR drivers' own messages (librtlsdr prints the tuner, PLL and USB errors) go to stderr
        if (!NativeStderr.redirectToLogcat()) Log.w("RFAnalyzerApplication", "onCreate: native stderr not redirected to logcat")
        // libusb logs to logcat (tag libusb) but at level NONE: its errors and warnings (transfer
        // failures, a device gone) are wanted. Read by libusb_init, before any driver opens a device.
        // Expect "API misuse! Using non-default context as implicit default" once per process when a
        // second driver opens while the first one's context lives: harmless - each driver sets a
        // default option (no device discovery) with a NULL context, which libusb reports once.
        try {
            Os.setenv("LIBUSB_DEBUG", "2", false) // LIBUSB_LOG_LEVEL_WARNING
        } catch (e: ErrnoException) {
            Log.w("RFAnalyzerApplication", "onCreate: LIBUSB_DEBUG not set: $e")
        }
        // The log file follows the setting for the whole process - not the service, which Android
        // destroys whenever the app goes to the background with the analyzer stopped.
        appScope.launch {
            appStateRepository.loggingEnabled.stateFlow.collect {
                if (it) LogcatLogger.start(this@RFAnalyzerApplication) else LogcatLogger.stop()
            }
        }
        // before anything is shown: whether the digital features are shown (DigitalFeatures)
        DigitalFeatures.update(DigitalExtensionConnection.isDigitalExtensionPackageInstalled(this))
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        val serviceChannel = NotificationChannel(
            "SERVICE_CHANNEL",
            "Foreground Service Channel",
            NotificationManager.IMPORTANCE_LOW
        )
        // Heads-up: the app was swiped away while a recording runs (see AnalyzerService.onTaskRemoved)
        val recordingChannel = NotificationChannel(
            "RECORDING_CHANNEL",
            "Recording in the background",
            NotificationManager.IMPORTANCE_HIGH
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(serviceChannel)
        manager.createNotificationChannel(recordingChannel)
    }
}
