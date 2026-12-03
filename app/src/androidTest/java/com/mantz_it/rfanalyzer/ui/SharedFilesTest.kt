package com.mantz_it.rfanalyzer.ui

import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * <h1>RF Analyzer - Shared Files Tests</h1>
 *
 * Module:      SharedFilesTest.kt
 * Description: The FileProvider names files in cache/shared/ and the recordings, and nothing else
 *              of the app's files.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
@RunWith(AndroidJUnit4::class)
class SharedFilesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val authority = "${context.packageName}.fileprovider"

    @Test
    fun onlySharedFilesAndRecordingsHaveAUri() {
        val shared = SharedFiles.newFile(context, "test_export", ".json").apply { writeText("{}") }
        try {
            assertTrue(FileProvider.getUriForFile(context, authority, shared).toString().contains("/shared/"))
            assertTrue(FileProvider.getUriForFile(context, authority, File(File(context.filesDir, "recordings"), "x.iq")).toString().contains("recording_files"))
            for (private in listOf(File(context.filesDir, "datastore/rf_analyzer_private.preferences_pb"), context.getDatabasePath("recordings_db"), File(context.cacheDir, "other.json"))) {
                assertTrue(private.path, runCatching { FileProvider.getUriForFile(context, authority, private) }.exceptionOrNull() is IllegalArgumentException)
            }
        } finally {
            shared.delete()
        }
    }
}
