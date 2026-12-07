package com.mantz_it.rfanalyzer.database

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.mantz_it.rfanalyzer.ui.tabs.SourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * <h1>RF Analyzer - Non-Default Settings Tests</h1>
 *
 * Module:      TestNonDefaultSettings.kt
 * Description: The settings appended to a shared log: what differs from its default - numbers,
 *              switches and choices - and never a private setting, free text or a map position.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestNonDefaultSettings {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("$name.preferences_pb").also { it.delete() } }

    private fun changeEverything(repository: AppStateRepository) {
        runBlocking {
            listOf(repository.fftSize, repository.sourceType, repository.rtlsdrGainSteps, repository.kiwiSdrPassword,
                repository.recordingName, repository.locationLocator, repository.meshCoreCustomChannels, repository.kiwiSdrHost)
                .forEach { it.awaitInitialized() }
        }
        repository.fftSize.set(32768)
        repository.sourceType.set(SourceType.RTLSDR)
        repository.rtlsdrGainSteps.set(listOf(0, 9, 14))
        repository.kiwiSdrPassword.set("secret")
        repository.kiwiSdrHost.set("kiwi.example.org")
        repository.recordingName.set("my name")
        repository.locationLocator.set("JN49")
        repository.meshCoreCustomChannels.set(listOf("channel:00112233"))
        repository.mapCameraPositionForKiwiSdrDialog.set(MapCameraPosition(49.4, 8.7, 6.0))
    }

    private fun assertOnlyTheHarmlessOnes(settings: List<String>) {
        assertTrue(settings.toString(), "fftSize=32768" in settings)
        assertTrue(settings.toString(), "sourceType=RTLSDR" in settings)
        assertTrue(settings.toString(), "rtlsdrGainSteps=[0,9,14]" in settings)
        val text = settings.joinToString("\n")
        for (secret in listOf("secret", "kiwi.example.org", "my name", "JN49", "00112233", "49.4", "mapCamera", "kiwiSdrPassword", "location"))
            assertFalse("$secret in $text", secret in text)
        assertFalse("a default value is listed: $text", settings.any { it.startsWith("manualFftSizeEnabled=") })
    }

    @Test
    fun onlyChangedNumbersSwitchesAndChoicesAreListed() {
        val repository = AppStateRepository(store("settings"), store("private"))
        changeEverything(repository)
        assertOnlyTheHarmlessOnes(repository.nonDefaultSettings())
    }

    /** Tests (and nothing else) may pass one store for both: the private keys stay out by name. */
    @Test
    fun privateSettingsStayOutAlsoInOneStore() {
        val repository = AppStateRepository(store("settings"))
        changeEverything(repository)
        assertOnlyTheHarmlessOnes(repository.nonDefaultSettings())
    }
}
