package io.github.yuuichi_s.astertune.ui.screens.playlist

import androidx.media3.exoplayer.offline.Download
import io.github.yuuichi_s.astertune.db.entities.PlaylistSong
import io.github.yuuichi_s.astertune.db.entities.PlaylistSongMap
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class PlaylistDownloadStateTest {

    private fun song(id: String, isLocal: Boolean = false) = PlaylistSong(
        map = PlaylistSongMap(playlistId = "playlist", songId = id),
        song = Song(
            song = SongEntity(id = id, title = id, isLocal = isLocal, localPath = null),
            artists = emptyList(),
        ),
    )

    @Test
    fun localSongsAreIgnored() {
        val songs = listOf(song("a"), song("local", isLocal = true))
        val downloads = mapOf("a" to LocalDateTime.of(2026, 1, 1, 0, 0))

        assertEquals(Download.STATE_COMPLETED, playlistDownloadState(songs, downloads))
    }
}
