package com.mantz_it.rfanalyzer.util

import android.os.SystemClock
import android.util.Log

/**
 * <h1>RF Analyzer - Rate-Limited Log</h1>
 *
 * Module:      RateLimitedLog.kt
 * Description: Logs a condition that can repeat many times per second (a write that fails for
 *              every audio chunk, a parse error for every packet) without flooding the log: the
 *              first occurrence at once, then at most one line per interval, each telling how
 *              many occurrences it stands for.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class RateLimitedLog(
    private val tag: String,
    private val intervalMs: Long = 10_000L,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val sink: (priority: Int, tag: String, message: String) -> Unit = { p, t, m -> Log.println(p, t, m) },
) {
    private var lastLogMs = 0L
    private var logged = false
    private var suppressed = 0

    /** Logs [message] (with [throwable]'s stack trace) unless a line went out less than the interval ago.
     *  Returns whether it was logged. */
    @Synchronized
    fun log(priority: Int, message: String, throwable: Throwable? = null): Boolean {
        val now = clock()
        if (logged && now - lastLogMs < intervalMs) {
            suppressed++
            return false
        }
        val text = buildString {
            append(message)
            if (suppressed > 0) append(" (").append(suppressed).append(" more like this in the last ")
                .append((now - lastLogMs + 500) / 1000).append(" s)")
            if (throwable != null) append('\n').append(throwable.stackTraceToString())
        }
        sink(priority, tag, text)
        logged = true
        lastLogMs = now
        suppressed = 0
        return true
    }

    fun e(message: String, throwable: Throwable? = null) = log(Log.ERROR, message, throwable)
    fun w(message: String, throwable: Throwable? = null) = log(Log.WARN, message, throwable)
    fun i(message: String, throwable: Throwable? = null) = log(Log.INFO, message, throwable)

    /** When the condition is over: logs how many occurrences went unlogged since the last line
     *  (if any) and starts over, so the next occurrence is logged at once. */
    @Synchronized
    fun reset(what: String = "occurrences") {
        if (suppressed > 0) sink(Log.INFO, tag, "$suppressed more $what not logged")
        logged = false
        suppressed = 0
    }
}

/** One [RateLimitedLog] per key (an exception class, a mode): different problems are not
 *  hidden behind each other. Holds at most [maxKeys] keys. */
class RateLimitedLogs(
    private val tag: String,
    private val intervalMs: Long = 10_000L,
    private val maxKeys: Int = 32,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val sink: (priority: Int, tag: String, message: String) -> Unit = { p, t, m -> Log.println(p, t, m) },
) {
    private val logs = LinkedHashMap<Any, RateLimitedLog>()

    @Synchronized
    fun of(key: Any): RateLimitedLog = logs.getOrPut(key) {
        if (logs.size >= maxKeys) logs.remove(logs.keys.first())
        RateLimitedLog(tag, intervalMs, clock, sink)
    }
}
