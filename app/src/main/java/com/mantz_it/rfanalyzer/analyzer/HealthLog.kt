package com.mantz_it.rfanalyzer.analyzer

import java.util.Locale

/**
 * <h1>RF Analyzer - Health Log</h1>
 *
 * Module:      HealthLog.kt
 * Description: One line per minute while the analyzer runs: the stages' load, the seconds in
 *              overload or high load, the drop counters that moved (GlobalPerformanceData) and the
 *              environment (heap, thermal status). For reports like "it stops after 20 minutes":
 *              what changed before it did. Fed once per second by AnalyzerService.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class HealthLog(private val intervalSeconds: Int = 60) {
    private var seconds = 0
    private var minutes = 0
    private var overloadSeconds = 0
    private var highLoadSeconds = 0
    private var lastCounters: Map<String, Long> = emptyMap()

    fun reset() {
        seconds = 0
        minutes = 0
        overloadSeconds = 0
        highLoadSeconds = 0
        lastCounters = emptyMap()
    }

    /**
     * One second. [loads] and [counters] as GlobalPerformanceData has them (the FFT's frame rate
     * is the load "FftProcessorFPS", in hundreds); [environment] is asked only for a line.
     * Returns the line to log once a minute, else null.
     */
    fun onTick(level: OverloadMonitor.Level, loads: Map<String, Float>, counters: Map<String, Long>, environment: () -> String): String? {
        when (level) {
            OverloadMonitor.Level.OVERLOAD -> overloadSeconds++
            OverloadMonitor.Level.HIGH_LOAD -> highLoadSeconds++
            OverloadMonitor.Level.NORMAL -> {}
        }
        if (++seconds < intervalSeconds) return null
        minutes++
        val sb = StringBuilder("Health after ").append(minutes).append(" min: load ")
        val stages = STAGES.mapNotNull { (id, name) -> loads[id]?.let { "$name ${percent(it)}" } }
        sb.append(if (stages.isEmpty()) "unknown" else stages.joinToString(", "))
        loads["FftProcessorFPS"]?.let { sb.append(String.format(Locale.ROOT, " at %.0f fps", it * 100)) }
        sb.append("; last ").append(seconds).append(" s: ")
        if (overloadSeconds > 0 || highLoadSeconds > 0) sb.append("overload ").append(overloadSeconds).append(" s, high load ").append(highLoadSeconds).append(" s, ")
        val moved = counters.entries.filter { (k, v) -> v != (lastCounters[k] ?: 0L) }.sortedBy { it.key }
            .map { (k, v) -> "$k +${v - (lastCounters[k] ?: 0L)}" }
        sb.append(if (moved.isEmpty()) "no drops" else moved.joinToString(", "))
        sb.append("; ").append(environment())
        seconds = 0
        overloadSeconds = 0
        highLoadSeconds = 0
        lastCounters = counters
        return sb.toString()
    }

    private fun percent(load: Float) = String.format(Locale.ROOT, "%.0f %%", load * 100)

    private companion object {
        val STAGES = listOf("Scheduler" to "Scheduler", "Resampler" to "Resampler", "Demodulator" to "Demodulator", "FftProcessor" to "FFT")
    }
}
