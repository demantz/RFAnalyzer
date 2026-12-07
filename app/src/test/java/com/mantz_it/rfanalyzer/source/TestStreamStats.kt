package com.mantz_it.rfanalyzer.source

import org.junit.Assert.assertEquals
import org.junit.Test

class TestStreamStats {
    private var nowNs = 5_000_000_000L
    private fun ms(ms: Long) { nowNs += ms * 1_000_000 }
    private val stats = StreamStats { nowNs }

    @Test
    fun aStreamWithoutPacketsSaysSo() {
        stats.start()
        ms(1000)
        assertEquals(1000, stats.msWithoutPacket())
        assertEquals("1.0 s, NO samples", stats.summary(4_000_000, 2))
    }

    @Test
    fun theFirstPacketReportsItsDelayOnce() {
        stats.start()
        ms(37)
        assertEquals(37, stats.onPacket(262144))
        ms(10)
        assertEquals(-1, stats.onPacket(262144))
        ms(10)
        assertEquals(10, stats.msWithoutPacket()) // since the last packet
    }

    @Test
    fun theRateIsMeasuredBetweenTheFirstAndTheLastPacket() {
        stats.start()
        ms(40)
        // 4 MSps of 2-byte samples: a 262144-byte packet every 32.768 ms
        repeat(101) {
            stats.onPacket(262144)
            nowNs += 32_768_000
        }
        nowNs -= 32_768_000 // the clock at the last packet
        ms(100)
        assertEquals("3.4 s, 101 packets, 26.5 MB = 4.00 MSps (100 % of 4.00 MSps), first samples after 40 ms", stats.summary(4_000_000, 2))
    }

    @Test
    fun aSlowStreamIsMeasuredInKsps() {
        stats.start()
        // a KiwiSDR: 512 samples of 4 bytes, 12 kSps - a frame every 42.667 ms
        repeat(11) { stats.onPacket(2048); nowNs += 42_666_667 }
        nowNs -= 42_666_667
        assertEquals("0.4 s, 11 packets, 0.0 MB = 12.00 kSps (100 % of 12.00 kSps), first samples after 0 ms", stats.summary(12_000, 4))
    }

    @Test
    fun aStreamThatStoppedDeliveringSaysWhen() {
        stats.start()
        repeat(10) { stats.onPacket(1000); ms(10) }
        ms(1990)
        assertEquals(2000, stats.msWithoutPacket())
        assert(stats.summary(0, 2).endsWith("last ones 2000 ms before the stop"))
    }

    @Test
    fun startResetsEverything() {
        stats.start()
        stats.onPacket(100)
        stats.start()
        assertEquals(0, stats.packets)
        ms(5)
        assertEquals(5, stats.onPacket(100))
    }
}
