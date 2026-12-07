package com.mantz_it.rfanalyzer.util

import java.net.URLDecoder

/**
 * <h1>RF Analyzer - Log Privacy</h1>
 *
 * Module:      LogPrivacy.kt
 * Description: What a support log may say about a file the user picked: the provider and the file
 *              name - not the folders on the phone that a document URI's path spells out
 *              ("primary:Documents/Trip to …/x.iq"). Users mail their logs; the rest stays on
 *              the phone.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
object LogPrivacy {
    /** "content://com.android.externalstorage.documents/…/x.iq" for any URI string; [displayName]
     *  replaces the name taken from the URI's last path segment. */
    fun uri(uri: Any?, displayName: String? = null): String {
        val s = uri?.toString() ?: return "null"
        if (s.isEmpty()) return "\"\""
        val scheme = s.substringBefore("://", "")
        if (scheme.isEmpty()) return displayName ?: name(s)
        val rest = s.substringAfter("://")
        val authority = rest.substringBefore('/')
        val path = rest.substringAfter('/', "")
        val name = displayName ?: name(path)
        return if (name.isEmpty()) "$scheme://$authority" else "$scheme://$authority/…/$name"
    }

    private fun name(path: String): String {
        val decoded = try { URLDecoder.decode(path.substringBefore('?'), "UTF-8") } catch (_: IllegalArgumentException) { path }
        return decoded.substringAfterLast('/').substringAfterLast(':')
    }
}
