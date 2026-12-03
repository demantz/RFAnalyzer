package com.mantz_it.rfanalyzer.network

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * <h1>RF Analyzer - KiwiSDR Public List Tests</h1>
 *
 * Module:      TestKiwiSdrPublicList.kt
 * Description: The kiwisdr.com receiver list comes over plain http: entries the app could not
 *              use are dropped while the page is parsed.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
class TestKiwiSdrPublicList {

    private fun entry(href: String, id: String) =
        "<div class='cl-entry'><a href='$href'>x</a><!--\nid=$id\nname=Receiver $id\ngps=(49.4, 8.7)\n--></div>\n"

    @Test
    fun entriesWithAnAddressTheAppCannotUseAreDropped() {
        val html = "<html>" +
            entry("http://good.example.org:8073", "a") +
            entry("http://port-zero.example.org:0", "b") +
            entry("http://port-high.example.org:70000", "c") +
            entry("http://port-huge.example.org:99999999999", "d") +
            entry("http://proxied.example.org", "e") +
            entry("http://192.168.1.20:8073", "f")
        val entries = KiwiSdrPublicListFetcher.parseEntries(html)
        assertEquals(listOf("a", "e", "f"), entries.map { it.id })
        assertEquals(listOf(8073, 80, 8073), entries.map { it.port })
    }

    /** Two entries with one id once made the picker throw (its list is keyed by id). */
    @Test
    fun eachIdIsListedOnce() {
        val html = entry("http://one.example.org:8073", "same") + entry("http://two.example.org:8073", "same") + entry("http://three.example.org:8073", "other")
        val entries = KiwiSdrPublicListFetcher.parseEntries(html)
        assertEquals(listOf("same", "other"), entries.map { it.id })
        assertEquals("one.example.org", entries.first().host)
        assertEquals("Receiver same", entries.first().name)
        assertEquals(49.4, entries.first().lat!!, 1e-9)
    }

    /** Unterminated comments and long runs of blanks once made the lazy regexes quadratic. */
    @Test
    fun aHostilePageIsParsedInLinearTime() {
        val html = "<div class='cl-entry'><a href='http://x.example.org:8073'>x</a>" + "<!--".repeat(200_000) +
            "<!--\nname=" + " ".repeat(200_000) + "x\n-->"
        val started = System.nanoTime()
        val entries = KiwiSdrPublicListFetcher.parseEntries(html)
        assertEquals(1, entries.size)
        org.junit.Assert.assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
    }
}
