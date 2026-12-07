package com.mantz_it.rfanalyzer.analyzer

import com.mantz_it.rfanalyzer.analyzer.OverloadMonitor.Level
import com.mantz_it.rfanalyzer.analyzer.OverloadMonitor.OverloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TestOverloadLog {
    private val log = OverloadLog(highLoadIntervalMs = 60_000)
    private var now = 1_000_000L
    private fun tick(state: OverloadState): List<String> { now += 1000; return log.onTick(state, now) }

    private val normal = OverloadState(level = Level.NORMAL, maxLoad = 0.3f, maxLoadStage = "Demodulator")
    private val lost = OverloadState(level = Level.OVERLOAD, maxLoad = 0.9f, maxLoadStage = "Demodulator",
        lostFraction = 0.25f, lossStage = "Scheduler", chipVisible = true)
    private val held = normal.copy(chipVisible = true)
    private val high = OverloadState(level = Level.HIGH_LOAD, maxLoad = 0.8f, maxLoadStage = "Resampler")

    @Test
    fun anEpisodeLogsItsStartAndItsEnd() {
        assertEquals(emptyList<String>(), tick(normal))
        assertEquals(listOf("Overload: 25 % of the signal lost in Scheduler, highest load Demodulator 90 %"), tick(lost))
        assertEquals(emptyList<String>(), tick(lost.copy(lostFraction = 0.5f)))
        assertEquals(emptyList<String>(), tick(held))
        assertEquals(listOf("Overload over after 3 s (2 s overloaded, worst second lost 50 % in Scheduler, highest load Demodulator 90 %)"), tick(normal))
        assertEquals("overload 2 s in 1 episode", log.summary())
    }

    @Test
    fun aMissedDeadlineIsItsCause() {
        val missed = OverloadState(level = Level.OVERLOAD, maxLoad = 0.5f, maxLoadStage = "Digital extension",
            missedDeadlines = 1, missedDeadlineSource = "FT8 decode", chipVisible = true)
        assertEquals(listOf("Overload: 1 missed deadline(s) in FT8 decode, highest load Digital extension 50 %"), tick(missed))
    }

    @Test
    fun highLoadAtMostOnceAMinute() {
        assertEquals(listOf("High load: Resampler at 80 % of real time"), tick(high))
        repeat(59) { assertEquals(emptyList<String>(), tick(high)) } // 1 s apart: the next one is a minute later
        assertEquals(listOf("High load: Resampler at 80 % of real time (61 s of high load so far)"), tick(high))
        assertEquals("no overload, high load 61 s", log.summary())
    }

    @Test
    fun resetForgetsTheSession() {
        tick(lost)
        log.reset()
        assertEquals("no overload", log.summary())
        assertTrue(tick(lost).single().startsWith("Overload:"))
    }
}
