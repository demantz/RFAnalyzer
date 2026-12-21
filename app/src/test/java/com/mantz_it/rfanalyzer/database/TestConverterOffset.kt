package com.mantz_it.rfanalyzer.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mantz_it.rfanalyzer.source.HackrfSource
import com.mantz_it.rfanalyzer.source.RtlsdrSource
import com.mantz_it.rfanalyzer.ui.tabs.SourceType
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
 * <h1>RF Analyzer - Converter Offset Tests</h1>
 *
 * Module:      TestConverterOffset.kt
 * Description: The Source tab's Frequency Offset (an upconverter, an LNB): a change relabels the
 *              received band - the stored frequency, the range, the viewport and the channel move
 *              by it, the device stays tuned. Offsets beyond 32 bits (an LNB's 9.75 GHz) included.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestConverterOffset {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    private fun newDataStore(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("settings.preferences_pb").also { it.delete() } }

    /** The offset listeners are attached with the per-source ones, once every setting has loaded. */
    private fun awaitListeners(repository: AppStateRepository) {
        runBlocking {
            repository.sourceType.awaitInitialized()
            repository.viewportSampleRate.awaitInitialized()
        }
        val deadline = System.currentTimeMillis() + 10_000
        var probe = 123L
        while (System.currentTimeMillis() < deadline) {
            repository.sourceType.set(SourceType.HACKRF)
            repository.viewportSampleRate.set(++probe)
            repository.sourceType.set(SourceType.RTLSDR)
            if (repository.viewportSampleRate.value != probe) return
            Thread.sleep(50)
        }
        throw AssertionError("per-source listeners not attached")
    }

    /** The static range of a source type (collected in a coroutine after each change of the type). */
    private fun awaitRange(repository: AppStateRepository, min: Long, max: Long) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (repository.sourceMinimumFrequency.value == min && repository.sourceMaximumFrequency.value == max) return
            Thread.sleep(20)
        }
        throw AssertionError("range ${repository.sourceMinimumFrequency.value}..${repository.sourceMaximumFrequency.value}, expected $min..$max")
    }

    private fun AppStateRepository.band() = listOf(sourceFrequency.value, viewportFrequency.value, channelFrequency.value,
        sourceMinimumFrequency.value, sourceMaximumFrequency.value)

    @Test
    fun anLnbOffsetRelabelsTheReceivedBand() {
        val repository = AppStateRepository(newDataStore())
        awaitListeners(repository)
        awaitRange(repository, RtlsdrSource.MIN_FREQUENCY, RtlsdrSource.MAX_FREQUENCY)
        repository.sourceFrequency.set(739_500_000)
        repository.viewportFrequency.set(739_600_000)
        repository.channelFrequency.set(739_550_000)
        val before = repository.band()

        // a QO-100 LNB: more than an Int holds
        repository.rtlsdrConverterOffset.set(9_750_000_000)
        assertEquals(9_750_000_000L, repository.sourceConverterOffset.value)
        assertEquals(before.map { it + 9_750_000_000 }, repository.band())
        assertEquals(10_489_500_000L, repository.sourceFrequency.value)

        // trimmed against the beacon, then removed again
        repository.rtlsdrConverterOffset.set(9_749_990_000)
        assertEquals(before.map { it + 9_749_990_000 }, repository.band())
        repository.rtlsdrConverterOffset.set(0)
        assertEquals(before, repository.band())
    }

    /** The offset is stored before the repository loads: the range collector reads it when it gets
     *  to a type, so an offset set right after awaitListeners' type changes could meet a stale one. */
    @Test
    fun theRangeOfASourceTypeIncludesItsOffset() {
        val dataStore = newDataStore()
        runBlocking { dataStore.edit { it[longPreferencesKey("hackrfConverterOffset")] = -125_000_000 } }
        val repository = AppStateRepository(dataStore)
        awaitListeners(repository)
        repository.sourceType.set(SourceType.HACKRF)
        awaitRange(repository, HackrfSource.MIN_FREQUENCY - 125_000_000, HackrfSource.MAX_FREQUENCY - 125_000_000)
        assertEquals(-125_000_000L, repository.sourceConverterOffset.value)
        repository.sourceType.set(SourceType.KIWISDR)
        assertEquals("a KiwiSDR has no offset", 0L, repository.sourceConverterOffset.value)
    }

    @Test
    fun anotherSourceTypesOffsetMovesOnlyThatTypesBand() {
        val repository = AppStateRepository(newDataStore())
        awaitListeners(repository)
        repository.sourceType.set(SourceType.HACKRF)
        repository.sourceFrequency.set(14_200_000)
        repository.viewportFrequency.set(14_100_000)
        repository.viewportSampleRate.set(2_000_000)
        repository.sourceType.set(SourceType.RTLSDR)
        awaitRange(repository, RtlsdrSource.MIN_FREQUENCY, RtlsdrSource.MAX_FREQUENCY)
        val rtlsdrBand = repository.band()

        repository.hackrfConverterOffset.set(125_000_000)
        assertEquals(rtlsdrBand, repository.band())
        assertEquals(139_200_000L, repository.sourceFrequencies.getValue(SourceType.HACKRF).value)
        repository.sourceType.set(SourceType.HACKRF)
        assertEquals(139_200_000L, repository.sourceFrequency.value)
        assertEquals(139_100_000L, repository.viewportFrequency.value)
    }

    /** An offset loaded with the settings is no change: the stored frequency already includes it. */
    @Test
    fun aStoredOffsetMovesNothingWhenItLoads() {
        val dataStore = newDataStore()
        runBlocking {
            dataStore.edit {
                it[stringPreferencesKey("sourceTypeEnum")] = SourceType.RTLSDR.name
                it[longPreferencesKey("rtlsdrConvertOffset")] = 9_750_000_000
                it[longPreferencesKey("sourceFrequency_RTLSDR")] = 10_489_500_000
            }
        }
        val repository = AppStateRepository(dataStore)
        awaitListeners(repository)
        assertEquals(10_489_500_000L, repository.sourceFrequency.value)
        awaitRange(repository, RtlsdrSource.MIN_FREQUENCY + 9_750_000_000, RtlsdrSource.MAX_FREQUENCY + 9_750_000_000)
    }
}
