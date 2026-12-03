package com.mantz_it.rfanalyzer.network

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * <h1>RF Analyzer - Limited Read Tests</h1>
 *
 * Module:      TestLimitedRead.kt
 * Description: A download is read up to its limit and refused beyond it.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestLimitedRead {
    @Test
    fun readsUpToTheLimitAndRefusesMore() {
        val text = "äöü ".repeat(10_000)
        val bytes = text.toByteArray()
        assertEquals(text, ByteArrayInputStream(bytes).readTextLimited(bytes.size))
        assertThrows(IOException::class.java) { ByteArrayInputStream(bytes).readTextLimited(bytes.size - 1) }
        assertEquals(0, ByteArrayInputStream(ByteArray(0)).readBytesLimited(0).size)
    }
}
