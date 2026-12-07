package com.mantz_it.rfanalyzer.database

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.io.ByteArrayOutputStream

/**
 * A provider whose openOutputStream() gives null (allowed by its contract): the export must report
 * the failure, not "saved" with nothing written.
 */
class TestExportNullStream {
    private fun exporter(stream: ByteArrayOutputStream?): Pair<StationImporterExporter, Uri> {
        val uri = mock(Uri::class.java)
        val resolver = mock(ContentResolver::class.java)
        `when`(resolver.openOutputStream(uri)).thenReturn(stream)
        val context = mock(Context::class.java)
        `when`(context.contentResolver).thenReturn(resolver)
        return StationImporterExporter(context, mock(StationRepository::class.java), mock(AppDatabase::class.java)) to uri
    }

    @Test
    fun anExportToAProviderWithoutAStreamFails() = runBlocking {
        val (exporter, uri) = exporter(null)
        assertFalse(exporter.export(uri, emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun anExportWithAStreamWritesTheFile() = runBlocking {
        val out = ByteArrayOutputStream()
        val (exporter, uri) = exporter(out)
        assertTrue(exporter.export(uri, emptyList(), emptyList(), emptyList()))
        assertTrue("nothing written", out.size() > 0)
    }
}
