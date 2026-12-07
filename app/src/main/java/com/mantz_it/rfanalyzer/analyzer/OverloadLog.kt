package com.mantz_it.rfanalyzer.analyzer

import java.util.Locale

/**
 * <h1>RF Analyzer - Overload Log</h1>
 *
 * Module:      OverloadLog.kt
 * Description: Turns OverloadMonitor's state, once per second, into a few log lines: one when the
 *              overload warning appears (its cause), one when it goes away (how long, the worst
 *              second), a high load at most once a minute - and the session's totals for the
 *              analyzer's stop line. "Decoding stops after a while" reports need to know whether
 *              the phone kept up, and when it didn't.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class OverloadLog(private val highLoadIntervalMs: Long = 60_000L) {
    private var episodeStartMs = 0L
    private var episodeOverloadSeconds = 0
    private var episodeWorstLost = 0f
    private var episodeWorstLostStage: String? = null
    private var episodeMaxLoad = 0f
    private var episodeMaxLoadStage: String? = null
    private var episodeMissedDeadlines = 0
    private var chipVisible = false
    private var lastHighLoadLogMs: Long? = null

    /** Totals since [reset], for the stop line. */
    var overloadSeconds = 0
        private set
    var highLoadSeconds = 0
        private set
    var episodes = 0
        private set

    fun reset() {
        chipVisible = false
        lastHighLoadLogMs = null
        overloadSeconds = 0
        highLoadSeconds = 0
        episodes = 0
    }

    /** One second's state; returns the lines to log (usually none). */
    fun onTick(state: OverloadMonitor.OverloadState, nowMs: Long): List<String> {
        val lines = ArrayList<String>(1)
        when (state.level) {
            OverloadMonitor.Level.OVERLOAD -> overloadSeconds++
            OverloadMonitor.Level.HIGH_LOAD -> highLoadSeconds++
            OverloadMonitor.Level.NORMAL -> {}
        }
        if (state.chipVisible && !chipVisible) {
            chipVisible = true
            episodes++
            episodeStartMs = nowMs
            episodeOverloadSeconds = 0
            episodeWorstLost = 0f
            episodeWorstLostStage = null
            episodeMaxLoad = 0f
            episodeMaxLoadStage = null
            episodeMissedDeadlines = 0
            lines += "Overload: ${cause(state)}${highestLoad(state.maxLoad, state.maxLoadStage)}"
        }
        if (chipVisible) {
            if (state.level == OverloadMonitor.Level.OVERLOAD) episodeOverloadSeconds++
            if (state.lostFraction > episodeWorstLost) {
                episodeWorstLost = state.lostFraction
                episodeWorstLostStage = state.lossStage
            }
            if (state.maxLoad > episodeMaxLoad) {
                episodeMaxLoad = state.maxLoad
                episodeMaxLoadStage = state.maxLoadStage
            }
            episodeMissedDeadlines += state.missedDeadlines
            if (!state.chipVisible) {
                chipVisible = false
                val sb = StringBuilder("Overload over after ").append((nowMs - episodeStartMs + 500) / 1000)
                    .append(" s (").append(episodeOverloadSeconds).append(" s overloaded")
                if (episodeWorstLost > 0) sb.append(", worst second lost ").append(percent(episodeWorstLost)).append(" in ").append(episodeWorstLostStage)
                if (episodeMissedDeadlines > 0) sb.append(", ").append(episodeMissedDeadlines).append(" missed deadlines")
                sb.append(highestLoad(episodeMaxLoad, episodeMaxLoadStage)).append(')')
                lines += sb.toString()
            }
        } else if (state.level == OverloadMonitor.Level.HIGH_LOAD) {
            val last = lastHighLoadLogMs
            if (last == null || nowMs - last >= highLoadIntervalMs) {
                lastHighLoadLogMs = nowMs
                lines += "High load: ${state.maxLoadStage} at ${percent(state.maxLoad)} of real time" +
                    if (last != null) " ($highLoadSeconds s of high load so far)" else ""
            }
        }
        return lines
    }

    /** For the stop line: "no overload", or "overload 12 s in 2 episodes, high load 40 s". */
    fun summary(): String {
        val sb = StringBuilder()
        if (overloadSeconds == 0 && episodes == 0) sb.append("no overload")
        else sb.append("overload ").append(overloadSeconds).append(" s in ").append(episodes).append(if (episodes == 1) " episode" else " episodes")
        if (highLoadSeconds > 0) sb.append(", high load ").append(highLoadSeconds).append(" s")
        return sb.toString()
    }

    private fun cause(state: OverloadMonitor.OverloadState): String = when {
        state.lostFraction > 0 -> "${percent(state.lostFraction)} of the signal lost in ${state.lossStage}"
        state.missedDeadlines > 0 -> "${state.missedDeadlines} missed deadline(s) in ${state.missedDeadlineSource}"
        else -> "${state.maxLoadStage} needs ${percent(state.maxLoad)} of real time"
    }

    private fun highestLoad(load: Float, stage: String?) =
        if (stage == null) "" else ", highest load $stage ${percent(load)}"

    private fun percent(fraction: Float) = String.format(Locale.ROOT, "%.0f %%", fraction * 100)
}
