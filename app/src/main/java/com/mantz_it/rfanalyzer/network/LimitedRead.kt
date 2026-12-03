package com.mantz_it.rfanalyzer.network

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * <h1>RF Analyzer - Limited Read</h1>
 *
 * Module:      LimitedRead.kt
 * Description: Reads a download up to a limit. The server decides how much it sends, and
 *              HttpURLConnection inflates gzip transparently, so a response of a few kilobytes
 *              can expand to gigabytes - read whole, an OutOfMemoryError that no catch(Exception)
 *              stops.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */

/** Everything [this] delivers, up to [maxBytes]; more throws an [IOException]. */
internal fun InputStream.readBytesLimited(maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        if (out.size().toLong() + n > maxBytes) throw IOException("Response larger than $maxBytes bytes")
        out.write(buffer, 0, n)
    }
}

/** [readBytesLimited] as UTF-8 text. */
internal fun InputStream.readTextLimited(maxBytes: Int): String = String(readBytesLimited(maxBytes), Charsets.UTF_8)
