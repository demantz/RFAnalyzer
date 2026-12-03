package com.mantz_it.rfanalyzer.database

/**
 * <h1>RF Analyzer - SDR# XML</h1>
 *
 * Module:      SdrSharpXml.kt
 * Description: The few pieces of SDR#'s bookmark XML (frequencies.xml) the import reads, found by
 *              scanning: flat entries, their child elements and attributes. Each scan moves only
 *              forward, so a file costs time in proportion to its length, also one full of
 *              unclosed elements (on which lazy regexes are quadratic).
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
internal object SdrSharpXml {

    /** The text between each [open] and the next [close] after it; an unclosed one ends the scan. */
    fun entries(content: String, open: String, close: String): List<String> {
        val result = ArrayList<String>()
        var from = 0
        while (true) {
            val start = content.indexOf(open, from)
            if (start < 0) break
            val end = content.indexOf(close, start + open.length)
            if (end < 0) break
            result += content.substring(start + open.length, end)
            from = end + close.length
        }
        return result
    }

    /** `<Name>value</Name>` children of a flat entry by name, values trimmed. An element counts when
     *  its closing tag follows before the next opening one. */
    fun fields(entry: String): Map<String, String> {
        val result = HashMap<String, String>()
        var pendingName: String? = null
        var pendingValueStart = 0
        var i = entry.indexOf('<')
        while (i >= 0) {
            val closing = i + 1 < entry.length && entry[i + 1] == '/'
            var j = if (closing) i + 2 else i + 1
            val nameStart = j
            while (j < entry.length && entry[j].isLetterOrDigit()) j++
            val name = entry.substring(nameStart, j)
            if (name.isNotEmpty() && j < entry.length && entry[j] == '>') {
                if (closing) {
                    if (name == pendingName) result[name] = entry.substring(pendingValueStart, i).trim()
                    pendingName = null
                } else {
                    pendingName = name
                    pendingValueStart = j + 1
                }
            }
            i = entry.indexOf('<', i + 1)
        }
        return result
    }

    /** `name="value"` attributes, up to the end of the opening tag's text. */
    fun attributes(text: String): Map<String, String> {
        val result = HashMap<String, String>()
        var from = 0
        while (true) {
            val eq = text.indexOf("=\"", from)
            if (eq < 0) break
            var k = eq
            while (k > 0 && text[k - 1].isLetter()) k--
            val valueEnd = text.indexOf('"', eq + 2)
            if (valueEnd < 0) break
            if (k < eq) result[text.substring(k, eq)] = text.substring(eq + 2, valueEnd).trim()
            from = valueEnd + 1
        }
        return result
    }
}
