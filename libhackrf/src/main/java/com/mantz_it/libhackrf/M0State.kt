package com.mantz_it.libhackrf

/**
 * <h1>RF Analyzer - HackRF M0 State</h1>
 *
 * Module:      M0State.kt
 * Description: The state of the HackRF firmware's sample loop (hackrf_get_m0_state): in RX the
 *              M0 core moves the samples from the radio into a buffer (m0Count bytes) and the M4
 *              core sends them over USB (m4Count bytes). A count that doesn't grow tells where a
 *              stream without samples stops: at the radio (M0) or at USB (M4, shortfalls).
 *              [unavailable] holds the hackrf_error if the firmware can't tell (USB API < 1.06).
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
data class M0State(
    val requestedMode: Int,
    val requestPending: Boolean,
    val activeMode: Int,
    val m0Count: Long,
    val m4Count: Long,
    val shortfalls: Long,
    val longestShortfall: Long,
    val error: Int,
    val unavailable: Int? = null,
) {
    companion object {
        private val MODES = listOf("IDLE", "WAIT", "RX", "TX_START", "TX_RUN")
        private val ERRORS = listOf("none", "RX timeout", "TX timeout", "missed deadline")

        fun modeName(mode: Int) = MODES.getOrElse(mode) { "mode $it" }

        internal fun of(values: LongArray): M0State? = when {
            values.size >= 11 -> M0State(
                requestedMode = values[0].toInt(), requestPending = values[1] != 0L, activeMode = values[2].toInt(),
                m0Count = values[3], m4Count = values[4], shortfalls = values[5], longestShortfall = values[6],
                error = values[10].toInt(),
            )
            values.size == 2 && values[0] == -1L -> M0State(0, false, 0, 0, 0, 0, 0, 0, unavailable = values[1].toInt())
            else -> null
        }

        // The counters are 32 bit and wrap (every ~107 s at 20 MSps)
        private fun delta(from: Long, to: Long) = (to - from) and 0xFFFFFFFFL
    }

    /** E.g. "M0: RX, M0 +400 kB and M4 +400 kB in 50 ms, 0 shortfalls"; with [earlier], the
     *  counts' growth since then, else their totals. */
    fun describe(earlier: M0State? = null, intervalMs: Long = 0): String {
        if (unavailable != null) return "M0 state unavailable (${HackrfDevice.errorName(unavailable)})"
        val sb = StringBuilder("M0: ").append(modeName(activeMode))
        if (requestPending || requestedMode != activeMode) sb.append(" (requested ").append(modeName(requestedMode)).append(')')
        if (earlier != null && earlier.unavailable == null)
            sb.append(", M0 +").append(delta(earlier.m0Count, m0Count) / 1000).append(" kB and M4 +")
                .append(delta(earlier.m4Count, m4Count) / 1000).append(" kB in ").append(intervalMs).append(" ms")
        else
            sb.append(", M0 ").append(m0Count / 1000).append(" kB, M4 ").append(m4Count / 1000).append(" kB")
        sb.append(", ").append(shortfalls).append(" shortfalls")
        if (shortfalls > 0) sb.append(" (longest ").append(longestShortfall).append(" B)")
        if (error != 0) sb.append(", error: ").append(ERRORS.getOrElse(error) { "$it" })
        return sb.toString()
    }
}
