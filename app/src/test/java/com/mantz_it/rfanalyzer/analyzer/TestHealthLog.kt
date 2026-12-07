package com.mantz_it.rfanalyzer.analyzer

import com.mantz_it.rfanalyzer.analyzer.OverloadMonitor.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TestHealthLog {
    private val log = HealthLog(intervalSeconds = 3)
    private val loads = mapOf("Scheduler" to 0.12f, "Demodulator" to 0.081f, "FftProcessor" to 0.2f, "FftProcessorFPS" to 0.3f)

    @Test
    fun aLinePerIntervalWithTheLoadsAndTheCountersThatMoved() {
        assertNull(log.onTick(Level.NORMAL, loads, mapOf("fft.ringOverflows" to 2L)) { "env" })
        assertNull(log.onTick(Level.NORMAL, loads, mapOf("fft.ringOverflows" to 2L)) { "env" })
        assertEquals("Health after 1 min: load Scheduler 12 %, Demodulator 8 %, FFT 20 % at 30 fps; last 3 s: fft.ringOverflows +2; heap 1/2 MB",
            log.onTick(Level.NORMAL, loads, mapOf("fft.ringOverflows" to 2L)) { "heap 1/2 MB" })
        // the next interval counts from there: an unchanged counter isn't listed
        log.onTick(Level.OVERLOAD, loads, mapOf("fft.ringOverflows" to 2L)) { "env" }
        log.onTick(Level.HIGH_LOAD, loads, mapOf("fft.ringOverflows" to 2L, "scheduler.demodQueueDrops" to 5L)) { "env" }
        assertEquals("Health after 2 min: load Scheduler 12 %, Demodulator 8 %, FFT 20 % at 30 fps; last 3 s: overload 1 s, high load 1 s, scheduler.demodQueueDrops +5; env",
            log.onTick(Level.NORMAL, loads, mapOf("fft.ringOverflows" to 2L, "scheduler.demodQueueDrops" to 5L)) { "env" })
    }

    @Test
    fun aQuietMinuteSaysNoDrops() {
        repeat(2) { log.onTick(Level.NORMAL, emptyMap(), emptyMap()) { "" } }
        assertEquals("Health after 1 min: load unknown; last 3 s: no drops; env", log.onTick(Level.NORMAL, emptyMap(), emptyMap()) { "env" })
    }
}
