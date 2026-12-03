package com.mantz_it.rfanalyzer.digiext.rds

import com.mantz_it.rfanalyzer.digiext.db.MAX_STORED_JSON_CHARS
import com.mantz_it.rfanalyzer.digiext.db.memoryObjectStore
import com.mantz_it.rfanalyzer.digiext.db.toTrackedObject
import com.mantz_it.rfanalyzer_ipc.digiext.RdsEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * <h1>RF Analyzer - RDS Bounds Tests</h1>
 *
 * Module:      TestRdsBounds.kt
 * Description: What one station keeps from its EON and TMC announcements is bounded: every PI they
 *              name was once kept for good, until the station's row could no longer be read.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestRdsBounds {

    @Test
    fun announcedNetworksAndFrequencyListsAreBounded() = runBlocking {
        val stations = memoryObjectStore(RdsStationFamily)
        val tmc = memoryObjectStore(TmcMessageFamily)
        val afs = List(200) { 87.6 + it * 0.1 }
        for (i in 0 until 2_000) {
            val events = listOf(
                RdsEvent.Eon(pi = 0x1000 + i, ps = "STATION ", alternativeFrequencies = afs),
                RdsEvent.TmcTuningInfo(variant = 9, data2 = 0x0012, data3 = 0x2000 + i),
                RdsEvent.AlternativeFrequencies(afs, true),
            )
            applyRdsGroup(stations, tmc, rdsGroup(0xD3A1, ts = 1_000L + i, events = events))
        }
        val row = stations.dirtyEntities().single { it.objectKey == "D3A1" }
        val station = row.toTrackedObject(RdsStationFamily).state
        assertEquals(MAX_RDS_OTHER_NETWORKS, station.otherNetworks.size)
        assertEquals(0x1000 + 1_999, station.otherNetworks.last().pi)
        assertTrue(station.otherNetworks.all { it.alternativeFrequencies.size <= MAX_RDS_AF_LIST })
        assertEquals(MAX_RDS_AF_LIST, station.alternativeFrequencies.size)
        assertEquals(MAX_RDS_OTHER_NETWORKS, station.tmcService!!.otherNetworks.size)
        assertTrue("%04X".format(0x2000 + 1_999) in station.tmcService!!.otherNetworks)
        assertTrue(row.stateJson.length < MAX_STORED_JSON_CHARS)
    }
}
