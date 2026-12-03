package com.mantz_it.rfanalyzer.digiext.db

/**
 * <h1>RF Analyzer - Stored Text</h1>
 *
 * Module:      StoredText.kt
 * Description: Keeps radio-borne text storable: no unpaired UTF-16 surrogates in what is written
 *              to the database, no surrogate pair cut in half when text is shortened, and no row
 *              too large to be read back.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */

/**
 * [this] with every unpaired UTF-16 surrogate replaced by U+FFFD.
 *
 * Text decoded from the radio can hold one: a 4-byte UTF-8 character cut after its first half, a
 * Char taken out of a surrogate pair. SQLite converts the UTF-16 it is given to UTF-8 without
 * checking surrogates, so an unpaired one swallows the character after it - in stored JSON the
 * closing quote - and the row can no longer be decoded.
 */
internal fun String.withoutLoneSurrogates(): String {
    var out: StringBuilder? = null
    var i = 0
    while (i < length) {
        val c = this[i]
        if (c.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) {
            out?.append(c)?.append(this[i + 1])
            i += 2
            continue
        }
        if (c.isSurrogate()) {
            if (out == null) out = StringBuilder(length).append(this, 0, i)
            out.append('�')
        } else {
            out?.append(c)
        }
        i++
    }
    return out?.toString() ?: this
}

/** The first [n] characters of [this], one fewer if the cut would split a surrogate pair. */
internal fun String.takeWhole(n: Int): String =
    if (length > n && n > 0 && this[n - 1].isHighSurrogate()) take(n - 1) else take(n)

/**
 * The largest JSON (phy, payload or state) a row stores, in characters. Android reads a row through
 * a 2 MB cursor window: a larger row is written without complaint but cannot be read again, and the
 * list it belongs to fails with it. With the search text capped as well ([forSearch]) a row stays
 * well below the window even at three UTF-8 bytes per character.
 */
internal const val MAX_STORED_JSON_CHARS = 256 * 1024

/** The search text a row keeps: what lies beyond is not searchable. */
internal const val MAX_SEARCH_TEXT_CHARS = 64 * 1024

/** The display name a tracked object's row keeps. */
internal const val MAX_DISPLAY_NAME_CHARS = 256

/** Refuses [json] beyond [MAX_STORED_JSON_CHARS] - the caller drops what it belongs to. */
internal fun checkStorableSize(json: String, what: String) {
    require(json.length <= MAX_STORED_JSON_CHARS) { "$what: ${json.length} characters of JSON, more than a row can hold" }
}

/** [this] as a row's search text: storable ([withoutLoneSurrogates]) and capped at [MAX_SEARCH_TEXT_CHARS]. */
internal fun String.forSearch(): String = withoutLoneSurrogates().takeWhole(MAX_SEARCH_TEXT_CHARS)
