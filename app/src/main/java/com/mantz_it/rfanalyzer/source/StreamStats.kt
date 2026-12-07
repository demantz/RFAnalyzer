package com.mantz_it.rfanalyzer.source

import java.util.Locale

/**
 * <h1>RF Analyzer - Stream Statistics</h1>
 *
 * Module:      StreamStats.kt
 * Description: Counts what a source's sample stream delivered between its start and its stop,
 *              for the log: when the first samples came, how many packets and bytes, the rate
 *              they arrived at against the one asked for, and how long the stream has been
 *              without a packet. The first thing to read in a log of "it doesn't work".
 *              Not thread-safe: the stream's consumer (Scheduler thread) updates it.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class StreamStats(private val clockNs: () -> Long = System::nanoTime) {
    private var startNs = 0L
    private var firstPacketNs = 0L
    private var firstPacketBytes = 0L
    private var lastPacketNs = 0L

    var packets = 0L
        private set
    var bytes = 0L
        private set

    fun start() {
        startNs = clockNs()
        firstPacketNs = 0L
        firstPacketBytes = 0L
        lastPacketNs = 0L
        packets = 0L
        bytes = 0L
    }

    /** Counts a packet of [byteCount] bytes; returns the ms since the start if it was the first one, else -1. */
    fun onPacket(byteCount: Int): Long {
        val now = clockNs()
        packets++
        bytes += byteCount
        lastPacketNs = now
        if (packets == 1L) {
            firstPacketNs = now
            firstPacketBytes = byteCount.toLong()
            return (now - startNs) / 1_000_000
        }
        return -1
    }

    /** How long the stream has been without a packet: since the last one, or since the start. */
    fun msWithoutPacket(): Long = (clockNs() - (if (packets > 0) lastPacketNs else startNs)) / 1_000_000

    /** E.g. "12.3 s, 470 packets, 123.2 MB = 4.00 MSps (100 % of 4.00 MSps), first samples after 37 ms". */
    fun summary(sampleRate: Int, bytesPerSample: Int): String {
        val seconds = (clockNs() - startNs) / 1e9
        if (packets == 0L) return String.format(Locale.ROOT, "%.1f s, NO samples", seconds)
        val sb = StringBuilder(String.format(Locale.ROOT, "%.1f s, %d packets, %.1f MB", seconds, packets, bytes / 1e6))
        // The rate between the first and the last packet - the first one's bytes arrived before that span.
        val spanS = (lastPacketNs - firstPacketNs) / 1e9
        if (packets >= 10 && spanS > 0 && bytesPerSample > 0) {
            val rate = (bytes - firstPacketBytes) / bytesPerSample / spanS
            sb.append(" = ").append(rate(rate, sampleRate))
            if (sampleRate > 0) sb.append(String.format(Locale.ROOT, " (%.0f %% of ", 100 * rate / sampleRate)).append(rate(sampleRate.toDouble(), sampleRate)).append(')')
        }
        sb.append(", first samples after ").append((firstPacketNs - startNs) / 1_000_000).append(" ms")
        val sinceLast = (clockNs() - lastPacketNs) / 1_000_000
        if (sinceLast >= 1000) sb.append(", last ones ").append(sinceLast).append(" ms before the stop")
        return sb.toString()
    }

    // MSps for the SDRs, kSps for the network receivers (a KiwiSDR streams 12 kSps)
    private fun rate(sps: Double, nominal: Int) =
        if (nominal in 1 until 1_000_000) String.format(Locale.ROOT, "%.2f kSps", sps / 1e3)
        else String.format(Locale.ROOT, "%.2f MSps", sps / 1e6)
}
