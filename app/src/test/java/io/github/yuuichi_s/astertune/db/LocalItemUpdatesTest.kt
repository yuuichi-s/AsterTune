package io.github.yuuichi_s.astertune.db

import android.app.Application
import androidx.room.Room
import io.github.yuuichi_s.astertune.db.entities.Album
import io.github.yuuichi_s.astertune.db.entities.AlbumEntity
import io.github.yuuichi_s.astertune.db.entities.LocalItem
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Tests [withLocalItemUpdates]. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class LocalItemUpdatesTest {
    private lateinit var database: MusicDatabase

    @Before
    fun setUp() {
        database = MusicDatabase(
            Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), InternalDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun song(id: String, isLocal: Boolean) =
        Song(SongEntity(id = id, title = id, isLocal = isLocal, localPath = if (isLocal) "/$id" else null), artists = emptyList())

    private fun album(id: String, isLocal: Boolean) =
        Album(AlbumEntity(id = id, title = id, songCount = 1, duration = 0, isLocal = isLocal), 0, emptyList())

    @Test
    fun deletedLocalItemsAreDroppedAndTheRestKeepTheirOrder() = runBlocking {
        val items: List<LocalItem> = listOf(
            album("renamed", true), song("deletedSong", true), song("youtubeSong", false),
            album("deletedAlbum", true), song("kept", true), album("youtubeAlbum", false),
        )
        database.insert(AlbumEntity(id = "renamed", title = "New name", songCount = 1, duration = 0, isLocal = true))
        database.insert(SongEntity(id = "kept", title = "kept", isLocal = true, localPath = "/kept"))

        val updated = database.withLocalItemUpdates(items).first()

        assertEquals(
            listOf("renamed" to "New name", "youtubeSong" to "youtubeSong", "kept" to "kept", "youtubeAlbum" to "youtubeAlbum"),
            updated.map { it.id to it.title },
        )
    }
}
