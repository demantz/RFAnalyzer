package com.mantz_it.rfanalyzer.source

import com.mantz_it.libusb.SampleBufferPool
import com.mantz_it.libusb.SampleStreamDevice
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * <h1>RF Analyzer - Converter Offset Source Tests</h1>
 *
 * Module:      TestConverterOffsetSource.kt
 * Description: The Frequency Offset of a USB SDR (UsbSdrSource): set before the frequency, it
 *              tunes the device to the frequency minus the offset; a change only relabels. The
 *              rtl_tcp source: TestRtltcpSource.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestConverterOffsetSource {

    private class NoDevice : SampleStreamDevice {
        override val sampleBuffers: SampleBufferPool get() = throw UnsupportedOperationException()
        override fun startRX() = false
        override fun stopRX() = false
        override fun isStreaming() = false
        override fun close() = true
    }

    /** Never opened: [deviceFrequency] is what startSampling tunes the device to. */
    private class Probe : UsbSdrSource<NoDevice>(UsbSdrType.RTLSDR, "Probe", Unsigned8BitIQConverter(forceKotlinFallback = true)) {
        val deviceFrequency: Long get() = tunedFrequency
        /** What the samples are labelled with (the demodulator mixes relative to it). */
        val samplesFrequency: Long get() = converter.frequency
        override val name = "Probe"
        override val supportedSampleRates = intArrayOf(2_000_000)
        override val packetSize = 16384
        override val bytesPerSample = 2
        override val deviceMinFrequency = DEVICE_MIN
        override val deviceMaxFrequency = DEVICE_MAX
        override fun openDevice(fd: Int): Pair<NoDevice?, Any?> = null to "no device"
        override fun applySampleRate(device: NoDevice, sampleRate: Int) = true
        override fun applyFrequency(device: NoDevice, frequency: Long) {}
        override fun applySettings(device: NoDevice) {}
    }

    companion object {
        const val DEVICE_MIN = 24_000_000L
        const val DEVICE_MAX = 1_766_000_000L
    }

    @Test
    fun anLnbOffsetTunesTheDeviceToTheIntermediateFrequency() {
        val source = Probe()
        source.frequencyOffset = 9_750_000_000 // more than an Int holds
        source.frequency = 10_489_500_000
        assertEquals(739_500_000L, source.deviceFrequency)
        assertEquals(10_489_500_000L, source.frequency)
        assertEquals(10_489_500_000L, source.samplesFrequency)
        assertEquals(DEVICE_MIN + 9_750_000_000, source.minFrequency)
        assertEquals(DEVICE_MAX + 9_750_000_000, source.maxFrequency)
    }

    @Test
    fun anOffsetChangeOnlyRelabels() {
        val source = Probe()
        source.frequencyOffset = -125_000_000 // a Ham It Up
        source.frequency = 14_200_000
        assertEquals(139_200_000L, source.deviceFrequency)

        source.frequencyOffset = -124_999_000
        assertEquals(139_200_000L, source.deviceFrequency)
        assertEquals(14_201_000L, source.frequency)
        assertEquals(14_201_000L, source.samplesFrequency)
        assertEquals(DEVICE_MAX - 124_999_000, source.maxFrequency)
    }
}
