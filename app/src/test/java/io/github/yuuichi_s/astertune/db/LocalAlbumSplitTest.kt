/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import android.app.Application
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import io.github.yuuichi_s.astertune.constants.ScanPathsKey
import io.github.yuuichi_s.astertune.constants.ScannerMatchCriteria
import io.github.yuuichi_s.astertune.db.entities.AlbumEntity
import io.github.yuuichi_s.astertune.db.entities.ArtistEntity
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import io.github.yuuichi_s.astertune.models.SongTempData
import io.github.yuuichi_s.astertune.utils.dataStore
import io.github.yuuichi_s.astertune.utils.scanners.LocalMediaScanner
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDateTime

private const val OWNER = 1

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class LocalAlbumSplitTest {
    private lateinit var database: MusicDatabase
    private lateinit var scanner: LocalMediaScanner

    private val firstScan = LocalDateTime.of(2025, 1, 1, 0, 0)
    private val likedAt = LocalDateTime.of(2025, 2, 1, 0, 0)
    private val laterScan = LocalDateTime.of(2025, 3, 1, 0, 0)

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        runBlocking { LocalMediaScanner.destroyScanner(OWNER) }
        scanner = LocalMediaScanner.getScanner(RuntimeEnvironment.getApplication(), OWNER)
    }

    @After
    fun tearDown() {
        runBlocking { LocalMediaScanner.destroyScanner(OWNER) }
        database.close()
    }

    private fun albumSong(path: String, track: Int?, vararg artists: String, disc: Int? = null) = LocalAlbumSong(
        songId = path, albumId = "album", localPath = "/music/$path", discNumber = disc, trackNumber = track,
        inLibrary = null, artistIds = artists.joinToString(",").ifEmpty { null },
    )

    /** Checks the result for several song orders. */
    private fun assertSplit(expected: Set<Set<String>>, vararg songs: LocalAlbumSong) {
        listOf(songs.toList(), songs.reversed(), songs.sortedBy { it.trackNumber }).forEach { order ->
            assertEquals(expected, splitLocalAlbum(order).map { album -> album.map { it.songId }.toSet() }.toSet())
        }
    }

    private fun assertOneAlbum(vararg songs: LocalAlbumSong) =
        assertSplit(setOf(songs.map { it.songId }.toSet()), *songs)

    @Test
    fun artistsWithSameTrackNumbersAreSeparate() {
        for (folder in listOf("same", "abba")) {
            assertSplit(
                setOf(setOf("same/q1", "same/q2"), setOf("$folder/a1", "$folder/a2")),
                albumSong("same/q1", 1, "queen"), albumSong("same/q2", 2, "queen"),
                albumSong("$folder/a1", 1, "abba"), albumSong("$folder/a2", 2, "abba"),
            )
        }
    }

    @Test
    fun differentSingersAreSeparatedOnlyByFolder() {
        assertSplit(
            setOf(setOf("x/1", "x/2"), setOf("y/1", "y/2")),
            albumSong("x/1", 1, "a"), albumSong("x/2", 2, "b"), albumSong("y/1", 1, "c"), albumSong("y/2", 2, "d"),
        )
        assertOneAlbum(
            albumSong("x/1", 1, "a"), albumSong("x/2", 2, "b"), albumSong("x/3", 1, "c"), albumSong("x/4", 2, "d"),
        )
        assertOneAlbum(
            albumSong("x/1", 1, "a"), albumSong("x/2", 2, "b"), albumSong("y/1", 1, "a"), albumSong("y/2", 2, "d"),
        )
    }

    @Test
    fun discsAreOneAlbumIfNumberedOrSharingAnArtist() {
        assertOneAlbum(
            albumSong("1/1", 1, "a", disc = 1), albumSong("1/2", 2, "b", disc = 1),
            albumSong("2/1", 1, "c", disc = 2), albumSong("2/2", 2, "d", disc = 2),
        )
        assertOneAlbum(
            albumSong("1/1", 1, "a"), albumSong("1/2", 2, "b"), albumSong("2/1", 1, "c"), albumSong("2/2", 2, "a"),
        )
    }

    @Test
    fun compilationAndGuestArtistsAreOneAlbum() {
        assertOneAlbum(albumSong("x/1", 1, "a"), albumSong("x/2", 2, "b"), albumSong("x/3", 3, "c"))
        assertOneAlbum(albumSong("a/1", 1, "a"), albumSong("b/2", 2, "b"), albumSong("c/3", 3, "c"))
        assertOneAlbum(albumSong("x/1", 1, "a"), albumSong("x/2", 2, "a", "b"), albumSong("x/3", 1, "b"), albumSong("x/4", 2, "b"))
    }

    @Test
    fun songsStayTogetherWhenNumbersDoNotTellThemApart() {
        assertOneAlbum(albumSong("x/1", null, "a"), albumSong("x/2", null, "a"), albumSong("y/1", null, "b"), albumSong("y/2", null, "b"))
        assertOneAlbum(albumSong("x/1", 1, "a"), albumSong("x/2", 2, "a"), albumSong("y/1", 1, "b"), albumSong("y/3", 3, "b"))
        assertOneAlbum(
            albumSong("x/1", 1, "a"), albumSong("x/2", 2, "a"), albumSong("x/3", 1, "b"), albumSong("x/4", 2, "b"),
            albumSong("x/5", 5, "c"),
        )
    }

    private fun scanned(path: String, artist: String, track: Int, at: LocalDateTime, album: String = "Hits") = SongTempData(
        Song(
            song = SongEntity(
                id = SongEntity.generateSongId(), title = path.substringAfterLast('/'), trackNumber = track,
                isLocal = true, localPath = "/music/$path", inLibrary = at,
            ),
            artists = listOf(ArtistEntity(id = ArtistEntity.generateArtistId(), name = artist, isLocal = true)),
            album = AlbumEntity(id = AlbumEntity.generateAlbumId(), title = album, songCount = 1, duration = 0, isLocal = true),
        ),
        null,
    )

    private fun queen(at: LocalDateTime = firstScan, album: String = "Hits") =
        listOf(scanned("q/q1", "Queen", 1, at, album), scanned("q/q2", "Queen", 2, at, album))

    private fun abba(at: LocalDateTime = firstScan) =
        listOf(scanned("a/a1", "ABBA", 1, at), scanned("a/a2", "ABBA", 2, at))

    private fun sync(
        songs: List<SongTempData>,
        refresh: Boolean = false,
        found: Set<String> = songs.map { it.song.song.localPath!! }.toSet(),
    ) = runBlocking {
        scanner.syncDB(
            database, ArrayList(songs), found, ScannerMatchCriteria.LEVEL_2,
            strictFileNames = false, strictFilePaths = false, refreshExisting = refresh,
        )
    }

    private fun songs() = database.allLocalDbSongs().associateBy { it.song.localPath!!.substringAfterLast('/') }

    /** Album IDs and likes by song title. */
    private fun albums() = songs().mapValues { (_, song) ->
        assertEquals(song.song.albumId, song.album?.id)
        song.album!!.id to song.album!!.bookmarkedAt
    }

    private fun setInLibrary(at: LocalDateTime, vararg titles: String) = titles.forEach { title ->
        database.update(songs().getValue(title).song.copy(inLibrary = at))
    }

    /** Puts the songs of both artists in one liked album. */
    private fun addOneLikedAlbum() {
        sync(queen() + abba())
        val albums = database.allLocalAlbums()
        database.mergeLocalAlbums(albums.first().copy(bookmarkedAt = likedAt), albums.drop(1))
        setInLibrary(firstScan, "q1", "q2", "a1", "a2")
    }

    @Test
    fun splitAlbumsAreAllLikedAndStaySeparateAfterScans() {
        addOneLikedAlbum()
        sync(queen() + abba())
        val split = albums()
        assertEquals(split["q1"], split["q2"])
        assertEquals(split["a1"], split["a2"])
        assertNotEquals(split["q1"]?.first, split["a1"]?.first)
        assertEquals(setOf(likedAt), split.values.map { it.second }.toSet())
        assertEquals(2, database.allLocalAlbums().size)

        sync(abba() + queen(), refresh = true)
        assertEquals(split, albums())
        sync(queen() + abba())
        assertEquals(split, albums())
    }

    @Test
    fun albumAddedAfterLikeIsNotLiked() {
        sync(abba())
        val id = database.allLocalAlbums().single().id
        setInLibrary(firstScan, "a1", "a2")
        database.update(database.albumById(id)!!.copy(bookmarkedAt = likedAt))

        sync(abba() + queen(laterScan) + scanned("q/q3", "Queen", 3, laterScan))
        val albums = albums()
        assertEquals(id to likedAt, albums["a1"])
        assertEquals(null, albums["q1"]?.second)
        assertNotEquals(id, albums["q1"]?.first)
    }

    /** Scans with missing songs removed, after liking only the ABBA album. */
    private fun withLikedAbba(songs: List<SongTempData>, block: (abbaId: String) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        runBlocking { context.dataStore.edit { it[ScanPathsKey] = "" } }
        try {
            sync(songs)
            setInLibrary(firstScan, *songs().keys.toTypedArray())
            val id = albums().getValue("a1").first
            database.update(database.albumById(id)!!.copy(bookmarkedAt = likedAt))
            block(id)
        } finally {
            runBlocking { context.dataStore.edit { it.remove(ScanPathsKey) } }
        }
    }

    private fun likedTitles() = albums().filterValues { it.second != null }.keys

    @Test
    fun likeReturnsToItsAlbumWithTheSongs() {
        for (refresh in listOf(false, true)) {
            for (remaining in listOf(queen(), listOf(scanned("o/o1", "Other", 1, firstScan, "Other")))) {
                withLikedAbba(queen() + abba() + remaining.filter { it.song.song.title == "o1" }) {
                    sync(remaining, refresh)
                    assertEquals(listOf(null), database.allLocalAlbums().map { it.bookmarkedAt })

                    val returned = (remaining + queen(laterScan) + abba(laterScan)).distinctBy { it.song.song.localPath }
                    repeat(2) {
                        sync(returned, refresh)
                        assertEquals(setOf("a1", "a2"), likedTitles())
                        assertEquals(2, database.allLocalAlbums().count { it.title == "Hits" })
                    }
                    sync(returned + scanned("x/x1", "New", 1, LocalDateTime.now()) + scanned("x/x2", "New", 2, LocalDateTime.now()), refresh)
                    assertEquals(setOf("a1", "a2"), likedTitles())
                }
                database.close()
                database = createEmptyTestDatabase()
            }
        }
    }

    @Test
    fun onlyAlbumWithItsNameKeepsLikeWithoutSongs() {
        withLikedAbba(abba() + queen(album = "Other")) { id ->
            sync(queen(album = "Other"))
            assertEquals(likedAt, database.albumById(id)?.bookmarkedAt)
            sync(abba(laterScan) + queen(album = "Other"))
            assertEquals(id to likedAt, albums()["a1"])
        }
    }

    @Test
    fun movedFilesKeepLike() {
        for (refresh in listOf(false, true)) {
            withLikedAbba(queen() + abba()) {
                val before = albums()
                val moved = listOf(scanned("moved/a1", "ABBA", 1, laterScan), scanned("moved/a2", "ABBA", 2, laterScan))
                sync(queen() + moved, refresh)
                assertEquals(before, albums())
                sync(queen() + abba(), refresh)
                assertEquals(before, albums())
            }
        }
    }

    private fun edit(song: SongTempData, keepAlbumId: String? = null) = runBlocking {
        val id = songs().getValue(song.song.song.title).id
        database.awaitTransaction { relinkEditedLocalSong(id, song, keepAlbumId) }
        id
    }

    @Test
    fun editedSongStaysInItsAlbum() {
        addOneLikedAlbum()
        sync(queen() + abba())
        val split = albums()
        val before = database.localAlbumBySong()
        (queen() + abba()).forEach { edit(it) }
        database.regroupLocalAlbums(listOf("Hits"), before)
        assertEquals(split, albums())
    }

    @Test
    fun albumRenamedToNameOfAnotherKeepsItsIdPositionAndLike() {
        sync(queen(album = "Old") + abba())
        setInLibrary(firstScan, "q1", "q2", "a1", "a2")
        val (queenId, abbaId) = albums().let { it.getValue("q1").first to it.getValue("a1").first }
        database.update(database.albumById(queenId)!!.copy(bookmarkedAt = likedAt))

        val before = database.localAlbumBySong()
        val ids = queen().map { edit(it, queenId) }.toSet()
        database.finishLocalAlbumRename(queenId, "Hits", abbaId)
        val renamed = ids.associateWith { before.getValue(it).copy(title = "Hits") }
        database.regroupLocalAlbums(listOf("Hits"), before + renamed)

        val albums = albums()
        assertEquals(queenId to likedAt, albums["q1"])
        assertEquals(queenId to likedAt, albums["q2"])
        assertEquals(abbaId to null, albums["a1"])
        assertEquals("Hits", database.albumById(queenId)?.title)
        assertEquals(listOf(queenId, abbaId), database.allLocalAlbums().map { it.id })
    }

    @Test
    fun copiesInSameFolderAreOneSongWithStablePath() {
        fun file(extension: String) = scanned("x/s", "Queen", 1, firstScan).let {
            it.copy(song = it.song.copy(song = it.song.song.copy(localPath = "/music/x/s.$extension")))
        }
        fun paths() = database.allLocalDbSongs().map { it.song.localPath }

        sync(listOf(file("flac"), file("mp3")))
        assertEquals(listOf("/music/x/s.flac"), paths())
        for (refresh in listOf(false, true)) {
            sync(listOf(file("mp3"), file("flac")), refresh)
            assertEquals(listOf("/music/x/s.flac"), paths())
        }
        sync(listOf(file("mp3")), found = setOf("/music/x/s.flac", "/music/x/s.mp3"))
        assertEquals(listOf("/music/x/s.flac"), paths())
        sync(listOf(file("mp3")))
        assertEquals(listOf("/music/x/s.mp3"), paths())
    }

    @Test
    fun failureLeavesOnlyAlbumsWithThatNameTogether() {
        database.close()
        val room = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), InternalDatabase::class.java)
            .allowMainThreadQueries().build()
        database = MusicDatabase(room)
        val best = listOf(
            scanned("b/b1", "Blur", 1, firstScan, "Best"), scanned("b/b2", "Blur", 2, firstScan, "Best"),
            scanned("c/c1", "Cher", 1, firstScan, "Best"), scanned("c/c2", "Cher", 2, firstScan, "Best"),
        )
        sync(queen() + abba() + best)
        database.allLocalAlbums().groupBy { it.title }.values.forEach { database.mergeLocalAlbums(it.first(), it.drop(1)) }
        room.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_hits BEFORE UPDATE OF albumId ON song WHEN OLD.albumName = 'Hits' " +
                    "BEGIN SELECT RAISE(ABORT, 'test'); END"
        )

        sync(queen() + abba() + best)
        assertEquals(mapOf("Hits" to 1, "Best" to 2), database.allLocalAlbums().groupingBy { it.title }.eachCount())
    }

    @Test
    fun copiesAreBothRegisteredAndMovedFileKeepsItsSong() {
        fun copy(folder: String) = scanned("$folder/s", "Queen", 1, firstScan)
        fun idsByPath() = database.allLocalDbSongs().associate { it.song.localPath to it.id }

        sync(listOf(copy("x")))
        val id = idsByPath().getValue("/music/x/s")
        sync(listOf(copy("y"), copy("x")))
        val both = idsByPath()
        assertEquals(setOf("/music/x/s", "/music/y/s"), both.keys)
        assertEquals(id, both["/music/x/s"])
        sync(listOf(copy("y"), copy("x")))
        assertEquals(both, idsByPath())

        database.delete(database.allLocalDbSongs().single { it.song.localPath == "/music/y/s" }.song)
        sync(listOf(copy("z"), copy("w")))
        assertEquals(id, idsByPath()["/music/z/s"])
        assertEquals(setOf("/music/z/s", "/music/w/s"), idsByPath().keys)
    }

    @Test
    fun songMovedNextToItsCopyKeepsItsData() {
        fun file(path: String) = scanned("x/s", "Queen", 1, firstScan).let {
            it.copy(song = it.song.copy(song = it.song.song.copy(localPath = "/music/$path")))
        }
        fun songsByPath() = database.allLocalDbSongs().filter { it.song.title == "s" }
            .associate { it.song.localPath to (it.id to it.song.likedDate) }

        withLikedAbba(abba() + file("x/s.flac") + file("y/s.mp3")) {
            database.setLike(songsByPath().getValue("/music/y/s.mp3").first, true, likedAt)
            val before = songsByPath()
            val expected = mapOf(
                "/music/x/s.flac" to before["/music/x/s.flac"],
                "/music/x/s.mp3" to before["/music/y/s.mp3"],
            )
            for (refresh in listOf(false, false, true)) {
                sync(abba() + file("x/s.ogg") + file("x/s.mp3") + file("x/s.flac"), refresh)
                assertEquals(expected, songsByPath())
            }
        }
    }

    @Test
    fun copiesInDifferentFoldersKeepTheirOwnData() {
        fun copies(parent: String = "") =
            listOf("x", "y").map { scanned("$parent$it/s", "Queen", 1, firstScan, album = it) }
        fun copiesByFolder() = database.allLocalDbSongs().filter { it.song.title == "s" }
            .associateBy { it.song.localPath!!.removeSuffix("/s").substringAfterLast('/') }
        fun likes() = copiesByFolder().mapValues { it.value.song.likedDate }

        for (likes in listOf(mapOf("x" to null, "y" to likedAt), mapOf("x" to firstScan, "y" to likedAt))) {
            withLikedAbba(abba() + copies()) {
                copiesByFolder().forEach { (folder, song) -> likes[folder]?.let { database.setLike(song.id, true, it) } }

                val ids = copiesByFolder().mapValues { it.value.id }
                sync(abba() + copies("moved/").reversed())
                assertEquals(ids, copiesByFolder().mapValues { it.value.id })

                sync(abba())
                assertEquals(emptyMap<String, Song>(), copiesByFolder())
                sync(abba() + copies("moved/"))
                assertEquals(likes, likes())
            }
        }
    }
}
