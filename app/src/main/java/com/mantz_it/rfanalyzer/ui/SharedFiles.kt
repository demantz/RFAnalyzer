package com.mantz_it.rfanalyzer.ui

import android.content.Context
import java.io.File

/**
 * <h1>RF Analyzer - Shared Files</h1>
 *
 * Module:      SharedFiles.kt
 * Description: Where files handed to other apps ("Share ...") are written: cache/shared/, one of
 *              the only two directories the FileProvider exposes (res/xml/fileproviderpaths.xml;
 *              the other is files/recordings/). Nothing else of the app's files - the DataStores,
 *              the databases - can be named by a provider URI. Shared files older than a day are
 *              deleted when the next one is written.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
object SharedFiles {
    private const val DIRECTORY = "shared"
    private const val KEEP_MS = 24 * 3600_000L

    /** A new file in cache/shared/ named [prefix]…[suffix]. */
    fun newFile(context: Context, prefix: String, suffix: String): File =
        File.createTempFile(prefix.padEnd(3, '_'), suffix, directory(context))

    /** A file named [name] in cache/shared/ (replaced if it exists), to be written and then shared. */
    fun named(context: Context, name: String): File = File(directory(context), name).apply { delete() }

    /** A copy of [source] in cache/shared/, under its own name - what is shared is the file as it is now. */
    fun copyOf(context: Context, source: File): File =
        source.copyTo(File(directory(context), source.name), overwrite = true)

    private fun directory(context: Context): File {
        val dir = File(context.cacheDir, DIRECTORY).apply { mkdirs() }
        val now = System.currentTimeMillis()
        dir.listFiles()?.filter { now - it.lastModified() > KEEP_MS }?.forEach { it.delete() }
        return dir
    }
}
