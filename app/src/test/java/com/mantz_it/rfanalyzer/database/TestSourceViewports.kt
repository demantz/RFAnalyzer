package com.mantz_it.rfanalyzer.database

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.mantz_it.rfanalyzer.ui.tabs.SourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * <h1>RF Analyzer - Source Viewport Tests</h1>
 *
 * Module:      TestSourceViewports.kt
 * Description: Every source type keeps its own viewport. A file source that never had a file
 *              has no band (viewport 0) until a file's rate is set - which must then give the
 *              viewport the file's band, also when the rate equals the previous source's.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestSourceViewports {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    /** The per-source listeners are attached once every setting has loaded (a coroutine). */
    private fun awaitPerSourceListeners(repository: AppStateRepository) {
        runBlocking {
            repository.sourceType.awaitInitialized()
            repository.viewportSampleRate.awaitInitialized()
        }
        val deadline = System.currentTimeMillis() + 10_000
        var probe = 123L
        while (System.currentTimeMillis() < deadline) {
            // a value never seen before: once attached, switching back to the RTL-SDR replaces it
            // with the RTL-SDR's own viewport
            repository.sourceType.set(SourceType.HACKRF)
            repository.viewportSampleRate.set(++probe)
            repository.sourceType.set(SourceType.RTLSDR)
            if (repository.viewportSampleRate.value != probe) return
            Thread.sleep(50)
        }
        throw AssertionError("per-source listeners not attached")
    }

    /** A recording played from the list right after the RTL-SDR that made it (MainViewModel.playRecording). */
    @Test
    fun aFileSourcesFirstRateGivesTheViewportItsBand() {
        val repository = AppStateRepository(PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("settings.preferences_pb").also { it.delete() } })
        awaitPerSourceListeners(repository)
        repository.sourceFrequency.set(97_000_000)
        repository.sourceSampleRate.set(1_000_000)
        repository.viewportFrequency.set(97_000_000)
        repository.viewportSampleRate.set(1_000_000)

        repository.sourceType.set(SourceType.FILESOURCE)
        assertTrue("no file yet: no band", repository.viewportSampleRate.value <= 0)
        repository.sourceFrequency.set(97_000_000)
        repository.sourceSampleRate.set(1_000_000)

        assertEquals(1_000_000L, repository.viewportSampleRate.value)
        assertEquals(97_000_000L, repository.viewportFrequency.value)
    }
}
