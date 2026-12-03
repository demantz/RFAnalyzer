package com.mantz_it.rfanalyzer.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * <h1>RF Analyzer - SDR# XML Tests</h1>
 *
 * Module:      TestSdrSharpXml.kt
 * Description: What the SDR# bookmark import reads from frequencies.xml, and that a hostile file
 *              cannot freeze it.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestSdrSharpXml {
    private val xml = """
        <?xml version="1.0"?>
        <ArrayOfMemoryEntry>
          <MemoryEntry>
            <IsFavourite>true</IsFavourite>
            <Name>DWD Pinneberg</Name>
            <GroupName>Weather</GroupName>
            <Frequency>10100800</Frequency>
            <DetectorType>USB</DetectorType>
            <FilterBandwidth>2700</FilterBandwidth>
          </MemoryEntry>
          <MemoryEntry><Name>Second</Name><Frequency>7100000</Frequency></MemoryEntry>
          <RangeEntry minFrequency="7000000" maxFrequency="7200000" mode="LSB">40 m</RangeEntry>
        </ArrayOfMemoryEntry>
    """.trimIndent()

    @Test
    fun readsEntriesFieldsAndAttributes() {
        val stations = SdrSharpXml.entries(xml, "<MemoryEntry>", "</MemoryEntry>").map(SdrSharpXml::fields)
        assertEquals(2, stations.size)
        assertEquals("DWD Pinneberg", stations[0]["Name"])
        assertEquals("10100800", stations[0]["Frequency"])
        assertEquals("true", stations[0]["IsFavourite"])
        assertEquals("Second", stations[1]["Name"])
        val band = SdrSharpXml.entries(xml, "<RangeEntry ", "</RangeEntry>").single()
        assertEquals(mapOf("minFrequency" to "7000000", "maxFrequency" to "7200000", "mode" to "LSB"), SdrSharpXml.attributes(band.substringBefore('>')))
        assertEquals("40 m", band.substringAfter('>'))
    }

    /** Unclosed openers once made the lazy regexes scan to the end of the file for each one. */
    @Test
    fun aHostileFileIsReadInLinearTime() {
        val started = System.nanoTime()
        SdrSharpXml.entries("<MemoryEntry>".repeat(200_000), "<MemoryEntry>", "</MemoryEntry>")
        SdrSharpXml.fields("<a>".repeat(500_000) + "</b>")
        SdrSharpXml.attributes("x=\"".repeat(500_000))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
    }
}
