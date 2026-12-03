package com.mantz_it.rfanalyzer.database

import android.util.Log
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * <h1>RF Analyzer - Storable Limits</h1>
 *
 * Module:      StorableLimits.kt
 * Description: The size a bookmark, band or list may have when it is stored - whether typed in,
 *              imported from a file or downloaded. Android reads a row through a 2 MB cursor
 *              window: a larger row is written without complaint, but every read of its table
 *              fails, and the start screen reads the bookmark lists and favorites at once.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
internal object StorableLimits {
    const val NAME = 256
    const val NOTES = 10_000
    const val SHORT = 64
    const val ADDRESS = 1_000
    const val SUB_BANDS = 1_000
}

/** The first [n] characters, one fewer if the cut would split a surrogate pair. */
private fun String.capped(n: Int): String =
    if (length <= n) this else take(if (this[n - 1].isHighSurrogate()) n - 1 else n)

private fun String?.cappedOrNull(n: Int): String? = this?.capped(n)

internal fun Station.storable(): Station = copy(
    remoteHash = remoteHash.cappedOrNull(StorableLimits.NAME),
    name = name.capped(StorableLimits.NAME),
    notes = notes.cappedOrNull(StorableLimits.NOTES),
    language = language.cappedOrNull(StorableLimits.SHORT),
    callsign = callsign.cappedOrNull(StorableLimits.SHORT),
    countryCode = countryCode.cappedOrNull(StorableLimits.SHORT),
    address = address.cappedOrNull(StorableLimits.ADDRESS),
    schedule = schedule?.let {
        it.copy(
            startTimeUtc = it.startTimeUtc.capped(StorableLimits.SHORT),
            endTimeUtc = it.endTimeUtc.capped(StorableLimits.SHORT),
            remarks = it.remarks.cappedOrNull(StorableLimits.NOTES),
        )
    },
)

internal fun Band.storable(): Band = copy(
    name = name.capped(StorableLimits.NAME),
    notes = notes.cappedOrNull(StorableLimits.NOTES),
    subBands = subBands.take(StorableLimits.SUB_BANDS).map { sub ->
        sub.copy(name = sub.name.capped(StorableLimits.NAME), notes = sub.notes.cappedOrNull(StorableLimits.ADDRESS))
    },
)

internal fun BookmarkList.storable(): BookmarkList = copy(
    name = name.capped(StorableLimits.NAME),
    notes = notes.cappedOrNull(StorableLimits.NOTES),
)

/**
 * SQL that cuts rows written before [StorableLimits] existed down to them - run whenever the
 * database opens, inside SQLite, so no oversized row has to be read first. JSON columns are reset
 * rather than cut (a cut would not parse). Each statement touches nothing while every row fits.
 */
internal val REPAIR_OVERSIZED_ROWS_SQL: List<String> = buildList {
    val n = StorableLimits.NAME
    val notes = StorableLimits.NOTES
    for (table in listOf("stations", "bands", "bookmarkLists")) {
        add("UPDATE $table SET name = substr(name, 1, $n) WHERE length(name) > $n")
        add("UPDATE $table SET notes = substr(notes, 1, $notes) WHERE length(notes) > $notes")
    }
    add("UPDATE stations SET address = substr(address, 1, ${StorableLimits.ADDRESS}) WHERE length(address) > ${StorableLimits.ADDRESS}")
    for (column in listOf("language", "callsign", "countryCode", "remoteHash"))
        add("UPDATE stations SET $column = substr($column, 1, ${StorableLimits.SHORT}) WHERE length($column) > ${StorableLimits.SHORT}")
    for (column in listOf("schedule", "coordinates", "demodulationParameters"))
        add("UPDATE stations SET $column = NULL WHERE length($column) > $MAX_JSON_COLUMN")
    add("UPDATE bands SET subBands = '[]' WHERE length(subBands) > $MAX_JSON_COLUMN")
}

/** A JSON column this long holds no valid value of its type within the limits above. */
private const val MAX_JSON_COLUMN = 200_000

/** Runs [REPAIR_OVERSIZED_ROWS_SQL] whenever the database opens. */
internal object RepairOversizedRows : RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) {
        try {
            REPAIR_OVERSIZED_ROWS_SQL.forEach(db::execSQL)
        } catch (e: Exception) {
            Log.e("RepairOversizedRows", "Repairing oversized rows failed", e)
        }
    }
}
