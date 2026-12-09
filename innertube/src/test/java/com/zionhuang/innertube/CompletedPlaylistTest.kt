package com.zionhuang.innertube

import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.pages.PlaylistContinuationPage
import com.zionhuang.innertube.pages.PlaylistPage
import com.zionhuang.innertube.utils.completed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests that reading every page of a playlist either gets all songs or fails as a whole. */
class CompletedPlaylistTest {

    private fun song(id: String) = SongItem(id = id, title = id, artists = emptyList(), thumbnail = "")

    private val firstPage = PlaylistPage(
        playlist = PlaylistItem(
            id = "PL1",
            title = "Playlist",
            author = null,
            songCountText = null,
            thumbnail = null,
            playEndpoint = null,
            shuffleEndpoint = null,
            radioEndpoint = null,
        ),
        songs = listOf(song("v1")),
        songsContinuation = "page2",
        continuation = null,
    )

    @Test
    fun allPagesAreJoined() = runBlocking {
        val pages = mapOf(
            "page2" to PlaylistContinuationPage(listOf(song("v2")), "page3"),
            "page3" to PlaylistContinuationPage(listOf(song("v3")), null),
        )

        val result = Result.success(firstPage).completed { Result.success(pages.getValue(it)) }

        assertEquals(listOf("v1", "v2", "v3"), result.getOrThrow().songs.map { it.id })
    }

    @Test
    fun failedLaterPageFailsTheWholePlaylist() = runBlocking {
        val pages = mapOf(
            "page2" to Result.success(PlaylistContinuationPage(listOf(song("v2")), "page3")),
            "page3" to Result.failure(IllegalStateException("unreadable")),
        )

        val result = Result.success(firstPage).completed { pages.getValue(it) }

        assertTrue(result.isFailure)
    }
}
