package io.github.yuuichi_s.astertune.db

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class GeneratedAlbumIdMigrationTest {
    private val context = RuntimeEnvironment.getApplication()
    private val file = context.getDatabasePath(DB_NAME)

    @Before
    fun setUp() {
        file.parentFile!!.mkdirs()
        val schema = JSONObject(File(SCHEMA_PATH).readText()).getJSONObject("database")
        edit {
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val statements = listOf(entity.getString("createSql")) +
                        entity.optJSONArray("indices").let { indices ->
                            (0 until (indices?.length() ?: 0)).map { indices!!.getJSONObject(it).getString("createSql") }
                        }
                statements.forEach { execSQL(it.replace("\${TABLE_NAME}", entity.getString("tableName"))) }
            }
            val views = schema.getJSONArray("views")
            for (i in 0 until views.length()) {
                val view = views.getJSONObject(i)
                execSQL(view.getString("createSql").replace("\${VIEW_NAME}", view.getString("viewName")))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) execSQL(setup.getString(i))
            version = 23
        }
    }

    @After
    fun tearDown() {
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun songsMoveToTheirYouTubeAlbums() {
        edit {
            // Saved by name, so it has the songs of two albums. One of them was opened later.
            album(1, "LGmixed", "Unplugged")
            album(2, "LGsecond", "Solo")
            album(3, "MPREb_first", "Unplugged", playlistId = "playlist", songCount = 2)
            song("a1", "MPREb_first", "LGmixed" to 0, "MPREb_first" to 1)
            song("a2", "MPREb_first", "MPREb_first" to 0)
            song("b1", "MPREb_second", "LGmixed" to 1)
            song("b2", "MPREb_second", "LGmixed" to 2)
            song("c1", "MPREb_solo", "LGsecond" to 0)
            execSQL("INSERT INTO album_artist_map VALUES ('MPREb_first', 'artist', 0)")
        }

        assertUserDataKept {
            assertEquals(listOf("a2", "a1"), songIds("MPREb_first"))
            assertEquals(listOf("b1", "b2"), songIds("MPREb_second"))
            assertEquals(listOf("c1"), songIds("MPREb_solo"))
            assertEquals("playlist", albumById("MPREb_first")!!.playlistId)
            assertEquals(2, albumById("MPREb_first")!!.songCount)
        }
        // The order by date added is the row order.
        assertEquals(
            listOf("MPREb_second", "MPREb_solo", "MPREb_first"),
            read("SELECT id FROM album ORDER BY rowid").map { it.single() },
        )
    }

    @Test
    fun albumSavedTwiceBecomesOneAndKeepsTheEarliestBookmark() {
        edit {
            album(1, "LGone", "Solo", bookmarkedAt = 200)
            album(2, "LGtwo", "Solo (EN)", bookmarkedAt = 100)
            album(3, "LGother", "Opened", bookmarkedAt = 50)
            album(4, "MPREb_opened", "Opened", playlistId = "playlist", bookmarkedAt = 300)
            album(5, "MPREb_untouched", "Untouched", playlistId = "playlist2", bookmarkedAt = 400)
            song("c1", "MPREb_solo", "LGone" to 0)
            song("c2", "MPREb_solo", "LGtwo" to 1)
            song("d1", "MPREb_opened", "LGother" to 0, "MPREb_opened" to 0)
        }

        assertUserDataKept { assertEquals(listOf("c1", "c2"), songIds("MPREb_solo")) }
        assertEquals(
            listOf(listOf("MPREb_opened", "50"), listOf("MPREb_solo", "100"), listOf("MPREb_untouched", "400")),
            read("SELECT id, bookmarkedAt FROM album ORDER BY id"),
        )
    }

    @Test
    fun localAlbumsAndAlbumsWithoutYouTubeIdStay() {
        edit {
            album(1, "LGlocal", "Unplugged", isLocal = 1, bookmarkedAt = 100)
            album(2, "LGunknown", "Unplugged", bookmarkedAt = 200)
            song("local", "LGlocal", "LGlocal" to 0, isLocal = 1)
            song("unknown", null, "LGunknown" to 0)
            execSQL("INSERT INTO album_artist_map VALUES ('LGlocal', 'artist', 0)")
        }
        val before = dump("album", "song_album_map")

        assertUserDataKept {}

        assertEquals(before, dump("album", "song_album_map"))
    }

    @Test
    fun failedMigrationChangesNothing() {
        edit {
            album(1, "LGone", "Solo", bookmarkedAt = 100)
            song("c1", "MPREb_solo", "LGone" to 0)
            execSQL(
                "CREATE TRIGGER fail BEFORE INSERT ON song_album_map BEGIN SELECT RAISE(ABORT, 'test failure'); END"
            )
        }
        val before = dump("album", "song_album_map", *KEPT_TABLES)

        assertThrows(Exception::class.java) { migrate {} }

        assertEquals(before, dump("album", "song_album_map", *KEPT_TABLES))
        assertEquals(listOf(listOf<String?>("23")), read("PRAGMA user_version"))
    }

    private fun assertUserDataKept(check: MusicDatabase.() -> Unit) {
        val before = dump(*KEPT_TABLES)
        migrate(check)
        assertEquals(before, dump(*KEPT_TABLES))
        assertEquals(emptyList<List<String?>>(), read("PRAGMA foreign_key_check"))
    }

    private fun migrate(check: MusicDatabase.() -> Unit) {
        val database = MusicDatabase(
            Room.databaseBuilder(context, InternalDatabase::class.java, DB_NAME).allowMainThreadQueries().build()
        )
        try {
            database.openHelper.writableDatabase
            database.check()
        } finally {
            database.close()
        }
    }

    private fun MusicDatabase.songIds(albumId: String) =
        runBlocking { albumSongs(albumId).first().map { it.id } }

    private fun SQLiteDatabase.album(
        rowId: Int,
        id: String,
        title: String,
        playlistId: String? = null,
        songCount: Int = 1,
        isLocal: Int = 0,
        bookmarkedAt: Long? = null,
    ) = execSQL(
        "INSERT INTO album (rowid, id, title, playlistId, songCount, duration, lastUpdateTime, isLocal, bookmarkedAt) " +
                "VALUES (?, ?, ?, ?, ?, 60, 1, ?, ?)",
        arrayOf<Any?>(rowId, id, title, playlistId, songCount, isLocal, bookmarkedAt),
    )

    /** Adds a liked, downloaded library song with an artist, a play count, and a playlist entry. */
    private fun SQLiteDatabase.song(
        id: String,
        albumId: String?,
        vararg albums: Pair<String, Int>,
        isLocal: Int = 0,
    ) {
        execSQL(
            "INSERT INTO song (id, title, duration, inLibrary, isLocal, dateDownload, liked, likedDate, albumId, albumName) " +
                    "VALUES (?, ?, 60, 1, ?, 2, 1, 3, ?, 'Album')",
            arrayOf<Any?>(id, id, isLocal, albumId),
        )
        execSQL("INSERT OR IGNORE INTO artist (id, name, lastUpdateTime, isLocal) VALUES ('artist', 'Artist', 1, 0)")
        execSQL("INSERT INTO song_artist_map (songId, artistId, position) VALUES (?, 'artist', 0)", arrayOf(id))
        execSQL("INSERT INTO playCount (song, year, month, count) VALUES (?, 2026, 1, 5)", arrayOf(id))
        execSQL(
            "INSERT OR IGNORE INTO playlist (id, name, isEditable, isLocal) VALUES ('playlist', 'Playlist', 1, 0)"
        )
        execSQL(
            "INSERT INTO playlist_song_map (playlistId, songId, position) VALUES ('playlist', ?, 0)", arrayOf(id)
        )
        albums.forEach { (album, index) ->
            execSQL("INSERT INTO song_album_map VALUES (?, ?, ?)", arrayOf<Any?>(id, album, index))
        }
    }

    private fun <T> edit(block: SQLiteDatabase.() -> T): T =
        SQLiteDatabase.openOrCreateDatabase(file, null).use(block)

    private fun read(sql: String): List<List<String?>> = edit {
        rawQuery(sql, null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(List(cursor.columnCount, cursor::getString)) }
        }
    }

    private fun dump(vararg tables: String) = tables.associateWith { read("SELECT * FROM $it ORDER BY 1, 2") }

    private companion object {
        const val DB_NAME = "migration-test.db"
        const val SCHEMA_PATH = "schemas/io.github.yuuichi_s.astertune.db.InternalDatabase/23.json"
        val KEPT_TABLES = arrayOf(
            "song", "artist", "song_artist_map", "album_artist_map", "playCount", "playlist", "playlist_song_map",
        )
    }
}
