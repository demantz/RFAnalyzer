package com.mantz_it.nativedsp

/**
 * <h1>RF Analyzer - Native stderr</h1>
 *
 * Module:      NativeStderr.kt
 * Description: Sends what native code prints to stdout/stderr (the vendored SDR drivers'
 *              messages) into logcat, see native_stderr.cpp. Once per process, before a driver
 *              opens a device.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
object NativeStderr {
    @JvmStatic
    private external fun nativeRedirectToLogcat(): Boolean

    /** False if the pipe or its thread couldn't be created (or the library didn't load). */
    fun redirectToLogcat(): Boolean = try {
        System.loadLibrary("nativedsp")
        nativeRedirectToLogcat()
    } catch (e: UnsatisfiedLinkError) {
        false
    }
}
