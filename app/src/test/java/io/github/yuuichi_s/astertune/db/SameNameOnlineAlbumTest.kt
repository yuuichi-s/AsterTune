package io.github.yuuichi_s.astertune.db

import android.app.Application
import com.zionhuang.innertube.models.Album
import com.zionhuang.innertube.models.AlbumItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.pages.AlbumPage
import io.github.yuuichi_s.astertune.constants.AlbumFilter
import io.github.yuuichi_s.astertune.constants.AlbumSortType
import io.github.yuuichi_s.astertune.db.entities.AlbumEntity
import io.github.yuuichi_s.astertune.db.entities.Event
import io.github.yuuichi_s.astertune.db.entities.PlayCountEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSongMap
import io.github.yuuichi_s.astertune.db.entities.SongAlbumMap
import io.github.yuuichi_s.astertune.models.toMediaMetadata
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SameNameOnlineAlbumTest {
    private lateinit var database: MusicDatabase

    private val first = albumPage("MPREb_first", "a1", "a2")
    private val second = albumPage("MPREb_second", "b1", "b2")
    private val time = LocalDateTime.of(2026, 1, 1, 0, 0)

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun openedAlbumsKeepTheirOwnSongs() {
        database.insert(first)
        database.insert(second)

        assertEquals(listOf("a1", "a2"), songIds(first))
        assertEquals(listOf("b1", "b2"), songIds(second))
    }

    @Test
    fun songsRegisteredWithoutOpeningTheirAlbumAreGroupedByAlbum() {
        database.insert(first)
        second.songs.forEach { database.insert(it.toMediaMetadata()) { song -> song.copy(inLibrary = time) } }

        assertEquals(listOf("a1", "a2"), songIds(first))
        assertEquals(listOf(listOf("b1", "b2")), libraryAlbums().map { database.albumSongIds(it.id).sorted() })
    }

    @Test
    fun openingAlbumSavedFromOneSongAddsTheOtherSongs() {
        database.insert(second.songs.first().toMediaMetadata())
        database.insert(second)

        assertEquals(listOf("b1", "b2"), songIds(second))
        assertEquals(second.album.playlistId, database.albumById(second.album.browseId)!!.playlistId)
    }

    @Test
    fun updatingMixedAlbumMovesSongsToTheirOwnAlbumAndKeepsUserData() {
        mixSecondIntoFirst()
        database.insert(second.album)
        setBookmark(first, time)
        setBookmark(second, time.plusDays(1))
        addUserData("b1")
        val song = song("b1")

        update(first)

        assertEquals(listOf("a1", "a2"), songIds(first))
        assertEquals(listOf("b1", "b2"), songIds(second))
        assertEquals(time, database.albumById(first.album.browseId)!!.bookmarkedAt)
        assertEquals(time.plusDays(1), database.albumById(second.album.browseId)!!.bookmarkedAt)
        assertUserDataKept("b1", song)
    }

    @Test
    fun updatingMixedAlbumKeepsSongsOfUnregisteredAlbumTogether() {
        mixSecondIntoFirst()
        addUserData("b1")
        val song = song("b1")

        update(first)

        assertEquals(listOf("a1", "a2"), songIds(first))
        assertEquals(listOf(listOf("b1", "b2")), libraryAlbums().map { database.albumSongIds(it.id).sorted() })
        assertUserDataKept("b1", song)
    }

    @Test
    fun updatingKeepsSongsSharedWithAnotherAlbum() {
        val shared = albumPage("MPREb_shared", "a1", "c1")
        database.insert(first)
        database.insert(shared)

        update(shared)

        assertEquals(listOf("a1", "a2"), songIds(first))
        assertEquals(listOf("a1", "c1"), songIds(shared))
    }

    @Test
    fun syncingAlbumSavedFromOneSongLikesItAndMarksItToBeFetched() {
        database.insert(second.songs.first().toMediaMetadata())
        database.insert(first)

        listOf(first, second).forEach { database.saveLikedAlbum(it.album) }

        assertEquals(0, database.albumById(second.album.browseId)!!.songCount)
        assertEquals(2, database.albumById(first.album.browseId)!!.songCount)
        assertEquals(
            listOf("MPREb_first", "MPREb_second"),
            runBlocking { database.albumsLikedAsc().first().map { it.id }.sorted() },
        )
    }

    @Test
    fun albumAppearsInStatsAndSearchAfterItIsOpened() {
        database.insert(second.songs.first().toMediaMetadata()) { it.copy(inLibrary = time) }
        database.insert(Event(songId = "b1", timestamp = time, playTime = 10_000))
        assertEquals(emptyList<String>(), statsAndSearchAlbumIds())

        database.insert(second)

        assertEquals(listOf("MPREb_second", "MPREb_second"), statsAndSearchAlbumIds())
    }

    private fun statsAndSearchAlbumIds() = runBlocking {
        (database.mostPlayedAlbums(0).first() + database.searchAlbums("Unplugged").first()).map { it.id }
    }

    /** Reproduces an album saved with the songs of another album that has the same name. */
    private fun mixSecondIntoFirst() {
        database.insert(first)
        second.songs.forEachIndexed { index, item ->
            val song = item.toMediaMetadata().toSongEntity()
            database.insert(song)
            database.insert(SongAlbumMap(song.id, first.album.browseId, first.songs.size + index))
        }
    }

    private fun addUserData(songId: String) {
        database.update(
            song(songId).copy(liked = true, likedDate = time, inLibrary = time, dateDownload = time)
        )
        database.insert(PlayCountEntity(songId, 2026, 1, 5))
        database.insert(PlaylistEntity(id = "playlist", name = "Playlist"))
        database.insert(PlaylistSongMap(playlistId = "playlist", songId = songId))
    }

    private fun assertUserDataKept(songId: String, before: Any) = runBlocking {
        assertEquals(before, song(songId))
        assertEquals(listOf(5), database.song(songId).first()!!.playCount!!.map { it.count })
        assertEquals(listOf(songId), database.playlistSongs("playlist").first().map { it.song.id })
    }

    private fun setBookmark(page: AlbumPage, bookmarkedAt: LocalDateTime) =
        database.update(database.albumById(page.album.browseId)!!.copy(bookmarkedAt = bookmarkedAt))

    private fun update(page: AlbumPage) = database.update(database.albumById(page.album.browseId)!!, page)

    private fun song(id: String) = runBlocking { database.song(id).first()!!.song }

    private fun songIds(page: AlbumPage) =
        runBlocking { database.albumSongs(page.album.browseId).first().map { it.id } }

    private fun libraryAlbums(): List<AlbumEntity> = runBlocking {
        database.albums(AlbumFilter.LIBRARY, AlbumSortType.NAME, false).first().map { it.album }
    }

    private fun albumPage(albumId: String, vararg songIds: String) = AlbumPage(
        album = AlbumItem(
            browseId = albumId,
            playlistId = "playlist_$albumId",
            title = "Unplugged",
            artists = null,
            thumbnail = "https://example.com/$albumId",
        ),
        songs = songIds.map {
            SongItem(
                id = it,
                title = it,
                artists = emptyList(),
                album = Album("Unplugged", albumId),
                duration = 60,
                thumbnail = "https://example.com/$it",
            )
        },
        otherVersions = emptyList(),
    )
}
