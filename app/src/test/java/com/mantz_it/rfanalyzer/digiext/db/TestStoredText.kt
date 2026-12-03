package com.mantz_it.rfanalyzer.digiext.db

import com.mantz_it.rfanalyzer.digiext.interpret
import com.mantz_it.rfanalyzer.digiext.k2k.K2kPhy
import com.mantz_it.rfanalyzer.digiext.k2k.K2kText
import com.mantz_it.rfanalyzer.digiext.k2k.RttySpec
import com.mantz_it.rfanalyzer.digiext.lora.MeshComFrame
import com.mantz_it.rfanalyzer.digiext.lora.MeshComPosition
import com.mantz_it.rfanalyzer_ipc.digiext.Bytes
import com.mantz_it.rfanalyzer_ipc.digiext.LoraPacket
import com.mantz_it.rfanalyzer_ipc.digiext.LoraPhy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * <h1>RF Analyzer - Stored Text Tests</h1>
 *
 * Module:      TestStoredText.kt
 * Description: No unpaired surrogate reaches a stored row: SQLite would merge it with the next
 *              character and leave JSON that cannot be read back.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestStoredText {

    private fun String.hasLoneSurrogate(): Boolean = withoutLoneSurrogates() != this

    @Test
    fun loneSurrogatesAreReplacedAndPairsKept() {
        val clean = "plain text, äöü, 🐢"
        assertSame(clean, clean.withoutLoneSurrogates())
        assertEquals("a�\"", "a\uD83D\"".withoutLoneSurrogates())
        assertEquals("�b", "\uDC22b".withoutLoneSurrogates())
        assertEquals("x�", "x\uD83D".withoutLoneSurrogates())
        assertEquals("🐢�", "🐢\uDC22".withoutLoneSurrogates())
    }

    @Test
    fun takeWholeNeverSplitsAPair() {
        assertEquals("ab", "ab🐢".takeWhole(3))
        assertEquals("ab🐢", "ab🐢".takeWhole(4))
        assertEquals("abc", "abc".takeWhole(10))
    }

    /** A MeshCom position whose symbol is a 4-byte UTF-8 character once stored half of it. */
    @Test
    fun meshComPositionWithAnEmojiSymbolStoresNoHalfCharacter() {
        val text = "!DL1ABC-1>*!4916.00N🐢00836.17E-".toByteArray()
        val head = byteArrayOf(text[0], 0x78, 0x56, 0x34, 0x12, 0x14) + text.copyOfRange(1, text.size) + byteArrayOf(0, 43, 0x88.toByte())
        val sum = head.sumOf { it.toInt() and 0xFF }
        val raw = head + byteArrayOf((sum shr 8).toByte(), sum.toByte(), 40, (0x80 or 43).toByte(), 'a'.code.toByte(), 0x7E)
        val packet = LoraPacket(timestampMs = 1, frequencyHz = 433_175_000, raw = Bytes(raw), phy = LoraPhy(11, 1, 250_000, hasCrc = true, crcValid = true, syncWord = 0x2B))
        val interpreted = interpret(packet, packet.frequencyHz)
        assertFalse((interpreted.packet.data as MeshComFrame).info is MeshComPosition)
        val row = interpreted.row()
        assertFalse(row.payloadJson.hasLoneSurrogate())
        assertFalse(row.searchText.hasLoneSurrogate())
    }

    /** Whatever text a packet or an object holds, its row holds none, and reads back. */
    @Test
    fun rowsHoldNoLoneSurrogate() {
        val transmission = RttySpec.packet(1_000, 14_080_000, null, K2kPhy(45.45f, 170f), K2kText("CQ \uD83D", fromCallsign = "DF4IAE\uDC22"))
        val row = RttySpec.toRow(transmission)
        assertFalse(row.payloadJson.hasLoneSurrogate())
        assertFalse(row.searchText.hasLoneSurrogate())
        assertTrue(RttySpec.fromRow(row).data.text.endsWith("�"))

        val store = memoryObjectStore(ObjectFamily(ObjectKind.POCSAG_PAGER, kotlinx.serialization.serializer<String>(), displayName = { _, s -> s }))
        kotlinx.coroutines.runBlocking { store.update("key\uD83D", 1_000, null, create = { "name \uDC22" }) { it } }
        val entity = store.dirtyEntities().single()
        assertEquals("key�", entity.objectKey)
        assertFalse(entity.displayName.hasLoneSurrogate() || entity.stateJson.hasLoneSurrogate() || entity.searchText.hasLoneSurrogate())
    }

    /** A row too large for Android's 2 MB cursor window is refused - written, it could not be read
     *  back, and its whole list would fail. The search text is cut instead. */
    @Test
    fun aRowTooLargeToReadBackIsRefused() {
        val huge = RttySpec.packet(1_000, 14_080_000, null, K2kPhy(45.45f, 170f), K2kText("x".repeat(MAX_STORED_JSON_CHARS)))
        assertTrue(runCatching { RttySpec.toRow(huge) }.exceptionOrNull() is IllegalArgumentException)
        val large = RttySpec.packet(1_000, 14_080_000, null, K2kPhy(45.45f, 170f), K2kText("word ".repeat(30_000)))
        assertEquals(MAX_SEARCH_TEXT_CHARS, RttySpec.toRow(large).searchText.length)
    }
}
