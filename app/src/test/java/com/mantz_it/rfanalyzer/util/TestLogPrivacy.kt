package com.mantz_it.rfanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Test

class TestLogPrivacy {
    @Test
    fun aDocumentUriKeepsOnlyItsProviderAndFileName() {
        assertEquals("content://com.android.externalstorage.documents/…/fm.iq",
            LogPrivacy.uri("content://com.android.externalstorage.documents/document/primary%3ARecordings%2FHolidays%20Berlin%2Ffm.iq"))
    }

    @Test
    fun theDisplayNameWinsOverAnOpaqueId() {
        assertEquals("content://com.android.providers.downloads.documents/…/x.iq",
            LogPrivacy.uri("content://com.android.providers.downloads.documents/document/msf%3A1000", "x.iq"))
    }

    @Test
    fun aPlainPathKeepsOnlyItsName() {
        assertEquals("y.wav", LogPrivacy.uri("/storage/emulated/0/Music/private/y.wav"))
        assertEquals("null", LogPrivacy.uri(null))
    }
}
