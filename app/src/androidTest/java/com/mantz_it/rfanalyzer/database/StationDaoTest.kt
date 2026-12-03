package com.mantz_it.rfanalyzer.database

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * <h1>RF Analyzer - Station DAO Tests</h1>
 *
 * Module:      StationDaoTest.kt
 * Description: Instrumented tests for [StationDao] on the device's SQLite.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
@RunWith(AndroidJUnit4::class)
class StationDaoTest {
    private lateinit var db: AppDatabase
    private lateinit var dao: StationDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
        dao = db.stationDao()
    }

    @After
    fun tearDown() = db.close()

    private fun station(n: Int, source: SourceProvider = SourceProvider.EIBI, favorite: Boolean = false) =
        Station(remoteHash = "hash$n", name = "Station $n", frequency = 1_000_000L + n, source = source, favorite = favorite)

    /** More stations than SQLite's former variable limit (999), ids kept by remote hash, the missing
     *  ones removed - and nothing of another source touched. */
    @Test
    fun replaceAllBySourceKeepsIdsAndRemovesWhatIsGone() = runBlocking {
        dao.replaceAllBySource((0 until 3_000).map { station(it) }, SourceProvider.EIBI)
        dao.insert(station(1, SourceProvider.POTA))
        val before = dao.getAllBySource(SourceProvider.EIBI).associate { it.remoteHash to it.id }
        assertEquals(3_000, before.size)

        dao.replaceAllBySource((1_000 until 4_000).map { station(it) }, SourceProvider.EIBI)
        val after = dao.getAllBySource(SourceProvider.EIBI).associate { it.remoteHash to it.id }
        assertEquals((1_000 until 4_000).map { "hash$it" }.toSet(), after.keys)
        for (n in 1_000 until 3_000) assertEquals(before["hash$n"], after["hash$n"])
        assertEquals(1, dao.getAllBySource(SourceProvider.POTA).size)
    }

    /**
     * A favorite with 3 MB of notes - an import before the limits - cannot be read back through
     * Android's 2 MB cursor window (the start screen read it at every launch). The repair run on
     * opening cuts it; the repository cuts what it writes.
     */
    @Test
    fun anOversizedRowIsRepairedWhenTheDatabaseOpens() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "station_repair_test_db"
        context.deleteDatabase(name)
        try {
            val first = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
            first.stationDao().insert(Station(name = "Huge", notes = "x".repeat(3_000_000), favorite = true))
            val failure = runCatching { first.stationDao().getFavoriteStations().first() }.exceptionOrNull()
            android.util.Log.i("StationDaoTest", "Reading the 3 MB row without the repair: ${failure ?: "no error"}")
            first.close()

            val repaired = Room.databaseBuilder(context, AppDatabase::class.java, name).addCallback(RepairOversizedRows).build()
            val favorites = repaired.stationDao().getFavoriteStations().first()
            assertEquals(StorableLimits.NOTES, favorites.single().notes!!.length)
            repaired.close()
        } finally {
            context.deleteDatabase(name)
        }
        assertEquals(StorableLimits.NOTES, Station(notes = "y".repeat(3_000_000)).storable().notes!!.length)
    }

    /** A full backup restores within its one transaction: the lists and stations come back with
     *  their names, notes and favorites (the deletion before it is rolled back on a failure). */
    @Test
    fun aFullBackupRestoresInOneTransaction() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob())
        val prefs = java.io.File(context.cacheDir, "restore_test.preferences_pb").also { it.delete() }
        val appState = AppStateRepository(androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = scope) { prefs })
        val repository = StationRepository(context, dao, db.bandDao(), db.bookmarkListDao(), db.onlineStationProviderSettingsDao(),
            appState, com.mantz_it.rfanalyzer.location.LocationRepository(context, appState))
        val importer = StationImporterExporter(context, repository, db)
        val listId = repository.insertBookmarkList(BookmarkList(name = "Mine", type = BookmarkListType.STATION, notes = "my notes"))
        repository.insertStation(Station(name = "DWD", frequency = 10_100_800, bookmarkListId = listId, favorite = true))
        val backup = java.io.File(context.cacheDir, "restore_test.json")
        try {
            org.junit.Assert.assertTrue(importer.exportAll(android.net.Uri.fromFile(backup)))
            repository.insertStation(Station(name = "Added after the backup", frequency = 1, bookmarkListId = listId))
            val (ok, message) = importer.importAndRestore(android.net.Uri.fromFile(backup))
            org.junit.Assert.assertTrue(message, ok)
            val stations = dao.getAllBySource(SourceProvider.BOOKMARK)
            assertEquals(listOf("DWD"), stations.map { it.name })
            assertEquals(true, stations.single().favorite)
            assertEquals("my notes", db.bookmarkListDao().findByNameAndTypeNow("Mine", BookmarkListType.STATION)!!.notes)
        } finally {
            backup.delete(); prefs.delete()
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }
}
