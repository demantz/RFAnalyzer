package com.mantz_it.rfanalyzer.source

import android.content.Context
import android.util.Log
import com.mantz_it.libusb.SampleBufferPool
import com.mantz_it.libusb.SampleStreamDevice
import com.mantz_it.rfanalyzer.analyzer.OverloadMonitor
import com.mantz_it.rfanalyzer.database.GlobalPerformanceData
import com.mantz_it.rfanalyzer_ipc.SamplePacket

/**
 * <h1>RF Analyzer - USB SDR Source</h1>
 *
 * Module:      UsbSdrSource.kt
 * Description: What the USB SDR sources (RTL-SDR, HackRF, Airspy, Airspy HF+, HydraSDR) have in
 *              common: opening the device (UsbSdrOpener), tuning, the packet stream from the
 *              driver's SampleBufferPool with its loss reporting, start/stop and the sample
 *              conversion. Subclasses add their device settings.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
abstract class UsbSdrSource<D : SampleStreamDevice>(
    usbType: UsbSdrType,
    protected val tag: String,
    protected val converter: IQConverter,
) : ConverterOffsetSource {

    companion object {
        // getPacket() checks this often whether a stream without packets has stopped
        private const val PACKET_POLL_MS = 100L
    }

    private val opener = UsbSdrOpener(usbType, tag)
    private val stallTracker = SourceStallTracker()
    private var lastDroppedSamples = 0L

    // For the log: what the current stream delivered, and the pool's counters at its start
    private val streamStats = StreamStats()
    private var poolAtStart = LongArray(4)
    private var noSamplesLogged = false

    protected var device: D? = null
        private set
    protected var callback: IQSourceInterface.Callback? = null
        private set

    private var deviceSampleRate = 0
    // frequency the device is tuned to (without frequencyOffset)
    protected var tunedFrequency = 0L
        private set

    override var frequencyOffset: Long = 0L
        set(value) {
            field = value
            converter.frequency = tunedFrequency + value
        }

    /** The device's own tuning range, without [frequencyOffset]. */
    protected abstract val deviceMinFrequency: Long
    protected abstract val deviceMaxFrequency: Long

    final override val minFrequency: Long get() = deviceMinFrequency + frequencyOffset
    final override val maxFrequency: Long get() = deviceMaxFrequency + frequencyOffset

    // Serializes stream state changes (start/stop, a subclass' restart for a sample rate change)
    // with getPacket()'s check whether the stream stopped by itself.
    protected val streamLock = Any()

    // Between startSampling() and stopSampling(): a stream that isn't running then has failed.
    @Volatile
    protected var samplingActive = false
        private set

    /** Opens the driver on the USB file descriptor: (device, error). */
    protected abstract fun openDevice(fd: Int): Pair<D?, Any?>

    /** On the open thread, after the device opened and before onIQSourceReady(). */
    protected open fun onDeviceOpened(device: D) {}

    /** After close() released the device. */
    protected open fun onDeviceClosed() {}

    /** Sets the rate on the device; false when the driver rejects it (the device keeps its rate). */
    protected abstract fun applySampleRate(device: D, sampleRate: Int): Boolean

    protected abstract fun applyFrequency(device: D, frequency: Long)

    /** Writes the settings that aren't sample rate or frequency (gains, bias, ports, ...) before streaming starts. */
    protected abstract fun applySettings(device: D)

    /** After the stream started, outside [streamLock]. */
    protected open fun onStreamStarted(device: D) {}

    /** The device settings for the log line at the stream's start, e.g. "LNA 24 dB, VGA 34 dB". */
    protected open fun settingsDescription(): String = ""

    /** What the driver knows about the stream's state beyond the sample count (e.g. the HackRF's
     *  transfer counters), for the log when samples are missing and at the stop; null if nothing. */
    protected open fun streamDiagnostics(device: D): String? = null

    override fun open(context: Context, callback: IQSourceInterface.Callback): Boolean {
        if (device != null) {
            Log.w(tag, "open: device is already open.")
            return false
        }
        this.callback = callback
        return opener.open(
            context,
            openNative = { openDevice(it) },
            closeNative = { it.close() },
            onOpened = { handle ->
                device = handle
                onDeviceOpened(handle)
                callback.onIQSourceReady(this)
            },
            onError = { callback.onIQSourceError(this, it) },
        )
    }

    override fun isOpen(): Boolean = device != null

    override fun close(): Boolean {
        converter.close()
        opener.cancel() // invalidate and wait for any open still in flight (see UsbSdrOpener)
        val d = device ?: return true
        device = null
        onDeviceClosed()
        val closed = d.close()
        opener.closeConnection()
        return closed
    }

    override var sampleRate: Int
        get() = deviceSampleRate
        set(newSampleRate) {
            val d = device
            if (d != null && !applySampleRate(d, newSampleRate)) {
                // The device goes on at the old rate: keep reporting that one, so the app (which writes
                // the sample rate back, AnalyzerService) doesn't show and process a rate it isn't getting.
                Log.w(tag, "setSampleRate: the device rejected $newSampleRate Sps - staying at $deviceSampleRate Sps")
                callback?.onIQSourceInformation(this, "$name doesn't support $newSampleRate Sps - staying at $deviceSampleRate Sps")
                return
            }
            deviceSampleRate = newSampleRate
            converter.sampleRate = newSampleRate
            d?.sampleBuffers?.flush()
        }

    override var frequency: Long
        get() = tunedFrequency + frequencyOffset
        set(newFrequency) {
            tunedFrequency = newFrequency - frequencyOffset
            device?.let { applyFrequency(it, tunedFrequency) }
            converter.frequency = newFrequency
            device?.sampleBuffers?.flush()
        }

    override fun startSampling() {
        val d = device
        if (d == null) {
            Log.w(tag, "startSampling: device is not open.")
            return
        }
        synchronized(streamLock) {
            if (!applySampleRate(d, deviceSampleRate)) {
                Log.e(tag, "startSampling: the device rejected $deviceSampleRate Sps")
                callback?.onIQSourceInformation(this, "$name doesn't support $deviceSampleRate Sps - pick another sample rate")
            }
            converter.sampleRate = deviceSampleRate
            applyFrequency(d, tunedFrequency)
            applySettings(d)
            d.sampleBuffers.flush()
            lastDroppedSamples = 0
            val pool = d.sampleBuffers
            poolAtStart = longArrayOf(pool.deliveredBuffers.get(), pool.exhaustedDrops.get(), pool.emptyBufferStalls.get(), pool.emptyBufferStallNs.get())
            noSamplesLogged = false
            Log.i(tag, "startSampling: $name at $deviceSampleRate Sps, $tunedFrequency Hz" +
                settingsDescription().let { if (it.isEmpty()) "" else ", $it" } +
                if (frequencyOffset != 0L) " (frequency offset $frequencyOffset Hz)" else "")
            streamStats.start()
            samplingActive = true
            if (!d.startRX()) Log.e(tag, "startSampling: starting the stream failed.")
        }
        onStreamStarted(d)
    }

    override fun stopSampling() {
        val wasActive: Boolean
        synchronized(streamLock) {
            wasActive = samplingActive
            samplingActive = false
            // Stopped already (the scheduler and the service both stop the source): nothing to do.
            if (wasActive) device?.stopRX()
        }
        if (wasActive) device?.let { Log.i(tag, "stopSampling: stream stopped: ${streamSummary(it)}") }
    }

    // The stream from its start until now, in one line: samples, rate, driver and pool losses.
    private fun streamSummary(d: D): String {
        val pool = d.sampleBuffers
        val delivered = pool.deliveredBuffers.get() - poolAtStart[0]
        val exhausted = pool.exhaustedDrops.get() - poolAtStart[1]
        val stalls = pool.emptyBufferStalls.get() - poolAtStart[2]
        val stallMs = (pool.emptyBufferStallNs.get() - poolAtStart[3]) / 1_000_000
        return buildString {
            append(streamStats.summary(deviceSampleRate, bytesPerSample))
            if (delivered != streamStats.packets) append("; the driver delivered $delivered")
            if (stalls > 0) append("; waited $stalls times ($stallMs ms) for a free buffer")
            if (exhausted > 0) append(", dropped $exhausted transfers for want of one")
            if (pool.droppedSamples > 0) append("; the driver dropped ${pool.droppedSamples} samples")
            streamDiagnostics(d)?.let { append("; ").append(it) }
        }
    }

    /**
     * Waits up to [timeout] ms for a packet. Null after a stop, when no packet came in time, or
     * when the stream stopped by itself (reported as a source error); a sample-rate change in
     * between is waited out.
     */
    override fun getPacket(timeout: Int): ByteArray? {
        val d = device ?: return null
        val buffers = d.sampleBuffers
        val deadlineNs = System.nanoTime() + timeout * 1_000_000L
        while (true) {
            val packet = buffers.takeFilled(PACKET_POLL_MS)
            if (packet != null) {
                reportLosses(buffers)
                countPacket(packet)
                return packet
            }
            if (synchronized(streamLock) { samplingActive && !d.isStreaming() }) {
                Log.w(tag, "getPacket: no packet and the device is not streaming anymore: ${streamSummary(d)}")
                callback?.onIQSourceError(this, "$name stopped streaming unexpectedly (USB connection lost?). Reconnect it to restart the analyzer.")
                return null
            }
            if (!samplingActive) return null
            if (System.nanoTime() > deadlineNs) {
                logMissingSamples(d)
                return null
            }
        }
    }

    private fun countPacket(packet: ByteArray) {
        val firstAfterMs = streamStats.onPacket(getValidByteCount(packet))
        if (firstAfterMs >= 0) Log.i(tag, "getPacket: first samples $firstAfterMs ms after the start")
        if (noSamplesLogged) {
            noSamplesLogged = false
            Log.i(tag, "getPacket: samples again (${streamStats.packets} packets so far)")
        }
    }

    // Once per gap: a stream that runs but delivers nothing (the HackRF Pro report: zero
    // transfers and no error) - with what the driver can tell about it.
    private fun logMissingSamples(d: D) {
        if (noSamplesLogged) return
        noSamplesLogged = true
        val gapMs = streamStats.msWithoutPacket()
        Log.w(tag, "getPacket: no samples for $gapMs ms " +
            (if (streamStats.packets == 0L) "since the start" else "after ${streamStats.packets} packets") +
            ", the device reports streaming=${d.isStreaming()}" + (streamDiagnostics(d)?.let { "; $it" } ?: ""))
    }

    // Samples the device delivered but nobody received: driver drops and waits for a free buffer.
    private fun reportLosses(buffers: SampleBufferPool) {
        stallTracker.update(buffers.emptyBufferStalls.get(), buffers.emptyBufferStallNs.get())
        val dropped = buffers.droppedSamples
        if (dropped < lastDroppedSamples) lastDroppedSamples = 0 // a new stream started counting
        if (dropped > lastDroppedSamples && deviceSampleRate > 0) {
            GlobalPerformanceData.incrementCounter("source.droppedSamples", dropped - lastDroppedSamples)
            OverloadMonitor.reportLoss("Source", (dropped - lastDroppedSamples) * 1_000_000_000L / deviceSampleRate)
        }
        lastDroppedSamples = dropped
    }

    override fun returnPacket(buffer: ByteArray) {
        device?.sampleBuffers?.returnBuffer(buffer)
    }

    override fun getValidByteCount(packet: ByteArray): Int = device?.sampleBuffers?.validByteCount(packet) ?: packet.size

    /** Buffers idle in the driver's pool (diagnostics for instrumented tests), -1 if not open. */
    fun availableBufferCount(): Int = device?.sampleBuffers?.availableCount() ?: -1

    override fun fillPacketIntoInterleavedBuffer(packet: ByteArray, interleavedBuffer: FloatArray): Boolean {
        return converter.fillPacketIntoInterleavedBuffer(packet, interleavedBuffer, getValidByteCount(packet))
    }

    override fun mixPacketIntoSamplePacket(packet: ByteArray, samplePacket: SamplePacket, channelFrequency: Long): Int {
        return converter.mixPacketIntoSamplePacket(packet, samplePacket, channelFrequency, getValidByteCount(packet))
    }
}
