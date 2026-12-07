package com.mantz_it.rfanalyzer.util

import android.util.Log
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TestRateLimitedLog {
    private var now = 1_000L
    private val lines = mutableListOf<String>()
    private fun log(interval: Long = 10_000L) =
        RateLimitedLog("T", interval, clock = { now }, sink = { _, _, m -> lines += m })

    @Test
    fun firstOccurrenceIsLoggedAtOnceThenOnePerInterval() {
        val log = log()
        assertTrue(log.e("write failed"))
        now += 100
        assertFalse(log.e("write failed"))
        now += 100
        assertFalse(log.e("write failed"))
        now += 10_000
        assertTrue(log.e("write failed"))
        assertEquals(listOf("write failed", "write failed (2 more like this in the last 10 s)"), lines)
    }

    @Test
    fun aFirstOccurrenceAtClockZeroIsLogged() {
        now = 0L
        assertTrue(log().w("x"))
    }

    @Test
    fun resetReportsTheSuppressedCountAndLogsTheNextAtOnce() {
        val log = log()
        log.e("a")
        log.e("a")
        log.e("a")
        log.reset("write errors")
        assertTrue(log.e("a"))
        assertEquals(listOf("a", "2 more write errors not logged", "a"), lines)
    }

    @Test
    fun resetWithoutSuppressedOccurrencesLogsNothing() {
        val log = log()
        log.e("a")
        log.reset()
        assertEquals(listOf("a"), lines)
    }

    @Test
    fun throwableAddsItsStackTrace() {
        log().log(Log.ERROR, "failed", IllegalStateException("boom"))
        assertTrue(lines.single().startsWith("failed\njava.lang.IllegalStateException: boom"))
    }

    @Test
    fun keysAreLimitedIndependently() {
        val logs = RateLimitedLogs("T", clock = { now }, sink = { _, _, m -> lines += m })
        assertTrue(logs.of("A").e("a"))
        assertTrue(logs.of("B").e("b"))
        assertFalse(logs.of("A").e("a"))
    }

    @Test
    fun theOldestKeyIsDroppedBeyondTheLimit() {
        val logs = RateLimitedLogs("T", maxKeys = 2, clock = { now }, sink = { _, _, m -> lines += m })
        logs.of("A").e("a")
        logs.of("B").e("b")
        logs.of("C").e("c") // drops A
        assertTrue(logs.of("A").e("a")) // a new limiter: logged at once
    }
}
