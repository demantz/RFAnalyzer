package com.mantz_it.rfanalyzer.digiext.ui.common

/**
 * <h1>RF Analyzer - Text Runs</h1>
 *
 * Module:      TextRuns.kt
 * Description: Line-break handling for received text (RTTY, PSK31, POCSAG): runs of blanks and
 *              line breaks rewritten in one pass. A regex would backtrack over every long run of
 *              blanks - quadratic, on text the radio decides, and the open ticker rewrites its text
 *              for every character received.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */

/** What java.util.regex's \s matches. */
private fun Char.isRegexSpace() = this == ' ' || this == '\t' || this == '\n' || this == '\u000B' || this == '\u000C' || this == '\r'

/**
 * [this] with each maximal run of whitespace passed to [rewrite] - the run and how many line breaks
 * it holds (\r\n counts once) - and replaced by its result.
 */
private inline fun String.rewriteWhitespaceRuns(rewrite: (run: String, lineBreaks: Int) -> String): String {
    val out = StringBuilder(length)
    var i = 0
    while (i < length) {
        if (!this[i].isRegexSpace()) {
            out.append(this[i++])
            continue
        }
        val start = i
        var breaks = 0
        while (i < length && this[i].isRegexSpace()) {
            if (this[i] == '\n' || (this[i] == '\r' && (i + 1 >= length || this[i + 1] != '\n'))) breaks++
            i++
        }
        out.append(rewrite(substring(start, i), breaks))
    }
    return out.toString()
}

/** Every run of whitespace with a line break in it as [marker] - text on one line. */
internal fun String.lineBreaksAs(marker: String): String =
    rewriteWhitespaceRuns { run, breaks -> if (breaks > 0) marker else run }

/** Blank lines removed: whitespace with two or more line breaks up to its last one becomes one
 *  line break; what follows the last break (an indent) stays. */
internal fun String.withoutBlankLines(): String =
    rewriteWhitespaceRuns { run, breaks ->
        if (breaks < 2) run else "\n" + run.substring(run.lastIndexOfAny(charArrayOf('\n', '\r')) + 1)
    }
