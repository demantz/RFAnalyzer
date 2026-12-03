package com.mantz_it.rfanalyzer.database

import com.mantz_it.rfanalyzer_ipc.DigitalDemodParams

/**
 * <h1>RF Analyzer - Demodulation Steps</h1>
 *
 * Module:      DemodulationSteps.kt
 * Description: The values the digital modes' parameters can take - the steps of the Demodulation
 *              tab's sliders, and what reaches the decoders. A bookmark, an imported file, the
 *              station list or a restored setting may hold anything; the demodulator gets one of
 *              these (an RTTY baud rate of -1 would hang the extension's decoder thread for good).
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
object DemodulationSteps {
    val RTTY_BAUD_RATES = listOf(DigitalDemodParams.Rtty.AUTO, 45.45f, 50f, 75f, 100f)
    val RTTY_FREQUENCY_SHIFTS = listOf(DigitalDemodParams.Rtty.AUTO, 85f, 170f, 450f, 850f)
    val PSK31_BAUD_RATES = listOf(DigitalDemodParams.Psk31.AUTO, 31.25f, 62.5f, 125f)
    val R09_BAUD_RATES = listOf(DigitalDemodParams.R09.AUTO, 2400, 1200)
    /** 0 is "Auto" (AnalyzerService sends null). */
    val POCSAG_BAUD_RATES = listOf(0, 512, 1200, 2400)
    /** Spreading factors 5 to 12 as bits of a LoraSpreadingFactors set. */
    const val LORA_SPREADING_FACTOR_BITS = 0x1FE0

    /** [value] if it is one of [steps], else the first step ("Auto"). */
    fun <T> stepOf(value: T, steps: List<T>): T = if (value in steps) value else steps.first()
}
