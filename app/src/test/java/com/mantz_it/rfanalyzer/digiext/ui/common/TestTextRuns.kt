package com.mantz_it.rfanalyzer.digiext.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * <h1>RF Analyzer - Text Runs Tests</h1>
 *
 * Module:      TestTextRuns.kt
 * Description: The one-pass line-break rewrites give what the regexes they replace gave, in time
 *              linear in the text.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestTextRuns {
    private val oldLineBreaks = Regex("\\s*(\r\n|\r|\n)+\\s*")
    private val oldBlankLines = Regex("(\\s*(\r\n|\r|\n)){2,}")

    private val samples = listOf(
        "", "CQ CQ DE DF4IAE", "a\nb", "a \n b", "a \r\n\r\n b", "a\n\n\nb", "a \n \n  b", "a\r\rb", "a\t\n\tb",
        "  \n  \n  ", "line1\n   indented\n\n\n   more", "x \u000B\n\u000C y", "end\n\n", "\n\nstart",
    )

    @Test
    fun sameResultsAsTheRegexes() {
        for (s in samples) {
            assertEquals(s, s.replace(oldLineBreaks, " ⏎ "), s.lineBreaksAs(" ⏎ "))
            assertEquals(s, s.replace(oldBlankLines, "\n"), s.withoutBlankLines())
        }
    }

    @Test
    fun aLongRunOfBlanksIsCheap() {
        val text = "CQ" + " ".repeat(200_000) + "DE"
        val started = System.nanoTime()
        repeat(10) { text.lineBreaksAs(" ⏎ "); text.withoutBlankLines() }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_000)
    }
}
