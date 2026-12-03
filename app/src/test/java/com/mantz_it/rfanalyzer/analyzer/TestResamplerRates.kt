package com.mantz_it.rfanalyzer.analyzer

import com.mantz_it.rfanalyzer_ipc.SamplePacket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * <h1>RF Analyzer - Resampler Rate Tests</h1>
 *
 * Module:      TestResamplerRates.kt
 * Description: A packet whose sample rate no resampler can serve - negative, or so large that the
 *              ratio rounds to 0 - is skipped; it once ended the Resampler thread and the app.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestResamplerRates {
    @Test
    fun packetsWithAnUnusableRateAreSkipped() {
        val input = ArrayBlockingQueue<SamplePacket>(4)
        val returned = ArrayBlockingQueue<SamplePacket>(4)
        val resampler = Resampler(outputSampleRate = 96_000, packetSize = 1024, inputQueue = input, inputReturnQueue = returned)
        resampler.isDaemon = true
        resampler.start()
        try {
            for (rate in listOf(-12_000, Int.MAX_VALUE)) {
                val packet = SamplePacket(1024).apply { setSize(1024); sampleRate = rate }
                input.put(packet)
                assertSame("rate $rate", packet, returned.poll(5, TimeUnit.SECONDS))
            }
            assertTrue(resampler.isAlive)
            input.put(SamplePacket(1024).apply { setSize(1024); sampleRate = 48_000 })
            assertNotNull(resampler.getResampledPacket(5_000))
        } finally {
            resampler.stopResampler()
        }
    }
}
