package com.mantz_it.rfanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

class TestLogcatLogger {
    @get:Rule
    val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Europe/Berlin")
    private val now = LocalDateTime.of(2026, 12, 7, 1, 30, 0)

    private fun logFile(vararg lines: String): File =
        File(tmp.root, LogcatLogger.logfileName).apply { writeText(lines.joinToString("\n", postfix = "\n")) }

    @Test
    fun resumesAfterTheLastTimestampWithItsLines() {
        val file = logFile(
            "2026-12-07 01:20:00.000 ===== logging started: ... =====",
            "2026-12-07 01:21:05.120  1234  1250 I Scheduler: Scheduler started.",
            "2026-12-07 01:21:05.123  1234  1250 I Scheduler: one",
            "2026-12-07 01:21:05.123  1234  1251 I Resampler: two",
            "java.lang.IllegalStateException: a crash trace line without a timestamp",
        )
        val resume = LogcatLogger.resumePoint(file, zone, now)!!
        assertEquals("2026-12-07 01:21:05.123", resume.timestamp)
        assertEquals(2, resume.lines.size)
        // 01:21:05.123 CET = 00:21:05.123 UTC
        assertEquals(LocalDateTime.of(2026, 12, 7, 0, 21, 5).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli() + 123, resume.epochMillis)
        assertTrue(resume.sinceArgument.endsWith(".123"))
    }

    @Test
    fun aFileOfVersion23WithoutYearResumesInThisYear() {
        val file = logFile("12-06 14:38:39.139 I/LogcatLogger(24918): Start Logging")
        val resume = LogcatLogger.resumePoint(file, zone, now)!!
        assertEquals("12-06 14:38:39.139", resume.timestamp)
        assertEquals(LocalDateTime.of(2026, 12, 6, 14, 38, 39, 139_000_000).atZone(zone).toInstant().toEpochMilli(), resume.epochMillis)
    }

    @Test
    fun aDateWithoutYearAfterTodayIsLastYear() {
        val file = logFile("12-31 23:59:59.000 I/X( 1): last line of last year")
        val resume = LogcatLogger.resumePoint(file, zone, LocalDateTime.of(2027, 1, 1, 0, 5))!!
        assertEquals(LocalDateTime.of(2026, 12, 31, 23, 59, 59).atZone(zone).toInstant().toEpochMilli(), resume.epochMillis)
    }

    @Test
    fun aClockSetBackResumesNowNotInTheFuture() {
        val file = logFile("2026-12-08 10:00:00.000  1  1 I X: written before the clock went back a day")
        val resume = LogcatLogger.resumePoint(file, zone, now)!!
        assertEquals(now.atZone(zone).toInstant().toEpochMilli(), resume.epochMillis)
    }

    @Test
    fun noResumePointWithoutATimestamp() {
        assertNull(LogcatLogger.resumePoint(File(tmp.root, "missing.log"), zone, now))
        assertNull(LogcatLogger.resumePoint(logFile("--------- beginning of main", "no timestamp"), zone, now))
    }

    @Test
    fun rotationMovesTheFileAsideAndBothAreExportedOldestFirst() {
        val log = LogFile(tmp.root, rotateAtBytes = 200)
        log.open()
        repeat(10) { log.write("line $it ...............") } // 25 bytes each: rotates once, after 8
        log.close()
        assertTrue(log.previous.exists())
        val out = ByteArrayOutputStream()
        LogcatLogger.exportTo(tmp.root, out)
        val lines = out.toString().trim().lines().filterNot { it.contains("continued from") }
        assertEquals((0 until 10).map { "line $it ..............." }, lines)
    }

    @Test
    fun anOversizedFileOfVersion23KeepsOnlyItsTailWhenRotated() {
        val big = File(tmp.root, LogcatLogger.logfileName)
        big.writeText((0 until 1000).joinToString("\n", postfix = "\n") { "old line $it" })
        val log = LogFile(tmp.root, rotateAtBytes = 1000)
        log.open()
        log.write("new line")
        log.close()
        assertTrue(log.previous.length() <= 1000)
        assertTrue(log.previous.readText().trim().endsWith("old line 999"))
        assertFalse(log.previous.readText().contains("old line 1\n"))
    }

    @Test
    fun readTailReturnsTheLastLinesOfBothFiles() {
        File(tmp.root, LogcatLogger.previousLogfileName).writeText("a\nb\nc\n")
        logFile("d", "e")
        assertEquals(listOf("c", "d", "e"), LogcatLogger.readTail(tmp.root, maxLines = 3))
        assertEquals(listOf("a", "b", "c", "d", "e"), LogcatLogger.readTail(tmp.root))
    }

    @Test
    fun clearWhileNotLoggingDeletesBothFiles() {
        File(tmp.root, LogcatLogger.previousLogfileName).writeText("a\n")
        logFile("b")
        assertTrue(LogcatLogger.hasLog(tmp.root))
        LogcatLogger.clear(tmp.root)
        assertFalse(LogcatLogger.hasLog(tmp.root))
    }
}
