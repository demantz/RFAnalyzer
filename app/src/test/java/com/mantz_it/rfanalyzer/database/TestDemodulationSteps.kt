package com.mantz_it.rfanalyzer.database

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.mantz_it.rfanalyzer.ui.tabs.DemodulationMode
import com.mantz_it.rfanalyzer_ipc.DigitalDemodParams
import com.mantz_it.rfanalyzer_ipc.LoraSpreadingFactors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * <h1>RF Analyzer - Demodulation Steps Tests</h1>
 *
 * Module:      TestDemodulationSteps.kt
 * Description: A station's parameters reach the decoders only as one of the steps the
 *              Demodulation tab offers: an imported bookmark's RTTY baud rate of -1 once hung the
 *              extension's decoder thread.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestDemodulationSteps {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun unsupportedValuesBecomeAuto() {
        val repository = AppStateRepository(PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("settings.preferences_pb").also { it.delete() } })
        // A Setting that finishes loading calls its listeners, and those of these three end the station
        // overlay: an overlay set before they have loaded can be gone again (seen under load).
        runBlocking {
            repository.sourceType.awaitInitialized()
            repository.channelFrequency.awaitInitialized()
            repository.demodulationMode.awaitInitialized()
        }
        repository.demodulationMode.set(DemodulationMode.RTTY)
        repository.stationOverlay.set(StationOverlay(
            stationName = "Imported", frequencyHz = 10_100_800, toleranceHz = 500, mode = DemodulationMode.RTTY,
            params = TemporaryParameters(rttyBaudRate = -1f, rttyFrequencyShift = 1e30f),
        ))
        assertEquals(DigitalDemodParams.Rtty.AUTO, repository.effectiveRttyBaudRate.value)
        assertEquals(DigitalDemodParams.Rtty.AUTO, repository.effectiveRttyFrequencyShift.value)

        repository.stationOverlay.set(StationOverlay("Ok", 10_100_800, 500, DemodulationMode.RTTY, TemporaryParameters(rttyBaudRate = 50f, rttyFrequencyShift = 450f)))
        assertEquals(50f, repository.effectiveRttyBaudRate.value)
        assertEquals(450f, repository.effectiveRttyFrequencyShift.value)

        repository.demodulationMode.set(DemodulationMode.LORA)
        repository.stationOverlay.set(StationOverlay("LoRa", 869_525_000, 500, DemodulationMode.LORA, TemporaryParameters(loraSpreadingFactors = -1)))
        assertEquals(LoraSpreadingFactors.of(5, 6, 7, 8, 9, 10, 11, 12), repository.effectiveLoraSpreadingFactors.value)

        assertEquals(0, DemodulationSteps.stepOf(9600, DemodulationSteps.POCSAG_BAUD_RATES))
        assertEquals(1200, DemodulationSteps.stepOf(1200, DemodulationSteps.R09_BAUD_RATES))
        assertEquals(DigitalDemodParams.Psk31.AUTO, DemodulationSteps.stepOf(Float.NaN, DemodulationSteps.PSK31_BAUD_RATES))
    }
}
