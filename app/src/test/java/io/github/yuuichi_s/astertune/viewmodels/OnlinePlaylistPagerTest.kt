package io.github.yuuichi_s.astertune.viewmodels

import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.pages.PlaylistContinuationPage
import com.zionhuang.innertube.pages.PlaylistPage
import io.github.yuuichi_s.astertune.utils.testSongItem
import io.github.yuuichi_s.astertune.utils.visibleRows
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

/**
 * Loading the pages of an online playlist: overlapping loads, failures, retries and repeated pages.
 */
class OnlinePlaylistPagerTest {

    private fun song(id: String) = SongItem(id = id, title = id, artists = emptyList(), thumbnail = "")

    private val playlistItem = PlaylistItem(
        id = "PL",
        title = "Playlist",
        author = null,
        songCountText = null,
        thumbnail = null,
        playEndpoint = null,
        shuffleEndpoint = null,
        radioEndpoint = null,
    )

    private fun firstPage(songs: List<String>, continuation: String?) =
        Result.success(PlaylistPage(playlistItem, songs.map(::song), continuation, null))

    private fun page(songs: List<String>, continuation: String?) =
        Result.success(PlaylistContinuationPage(songs.map(::song), continuation))

    private class Fetcher(
        private val pages: Map<String, suspend () -> Result<PlaylistContinuationPage>>,
    ) {
        val requested = mutableListOf<String>()
        suspend fun fetch(continuation: String): Result<PlaylistContinuationPage> {
            requested += continuation
            return pages.getValue(continuation)()
        }
    }

    private fun pager(
        fetcher: Fetcher,
        first: Result<PlaylistPage> = firstPage(listOf("a"), "c1"),
        errors: MutableList<Throwable> = mutableListOf(),
        completed: MutableList<List<String>> = mutableListOf(),
    ) = OnlinePlaylistPager(
        fetchFirstPage = { first },
        fetchContinuation = fetcher::fetch,
        onError = { errors += it },
        onComplete = { songs -> completed += songs.map { it.id } },
    )

    private fun OnlinePlaylistPager.songIds() = songs.value.map { it.id }

    private val video = testSongItem("video", "MUSIC_VIDEO_TYPE_OMV")

    @Test
    fun loadingNextPageSkipsPagesWithOnlyHiddenRows() = runBlocking {
        val fetcher = Fetcher(
            mapOf(
                "c1" to { Result.success(PlaylistContinuationPage(listOf(video), "c2")) },
                "c2" to { Result.success(PlaylistContinuationPage(listOf(video, song("track")), "c3")) },
                "c3" to { page(listOf("later"), null) },
            )
        )
        val pager = pager(fetcher, Result.success(PlaylistPage(playlistItem, listOf(video), "c1", null)))
        pager.loadFirstPage()

        pager.loadNextPage(hideVideos = true)

        assertEquals(listOf("c1", "c2"), fetcher.requested)
        assertEquals(listOf("video", "video", "video", "track"), pager.songIds())
        assertEquals(3, pager.songs.value.visibleRows(hideVideos = true).single().index)
        assertEquals("c3", pager.continuation.value)
    }

    @Test
    fun afterAFailedPageOnlyRetryLoadsItAgain() = runBlocking {
        var online = false
        val fetcher = Fetcher(
            mapOf(
                "c1" to { Result.success(PlaylistContinuationPage(listOf(video), "c2")) },
                "c2" to {
                    if (online) Result.success(PlaylistContinuationPage(listOf(video, song("track")), "c3"))
                    else Result.failure(IOException("offline"))
                },
                "c3" to { page(listOf("later"), null) },
            )
        )
        val pager = pager(fetcher, Result.success(PlaylistPage(playlistItem, listOf(video), "c1", null)))
        pager.loadFirstPage()
        pager.loadNextPage(hideVideos = true)
        assertTrue(pager.loadError.value is IOException)

        online = true
        pager.loadNextPage(hideVideos = true)
        assertEquals(listOf("c1", "c2"), fetcher.requested)

        pager.retry()
        assertEquals(listOf("c1", "c2", "c2"), fetcher.requested)
        assertEquals(listOf("video", "video", "video", "track"), pager.songIds())
        assertEquals("c3", pager.continuation.value)
    }

    @Test
    fun loadNextPage_whileLoading_doesNotAddTheSamePageTwice() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val fetcher = Fetcher(mapOf("c1" to { gate.await(); page(listOf("b"), "c2") }))
        val pager = pager(fetcher)
        pager.loadFirstPage()

        val first = launch(start = CoroutineStart.UNDISPATCHED) { pager.loadNextPage() }
        pager.loadNextPage()
        pager.loadRemainingPages()
        gate.complete(Unit)
        first.join()

        assertEquals(listOf("c1"), fetcher.requested)
        assertEquals(listOf("a", "b"), pager.songIds())
        assertEquals("c2", pager.continuation.value)
        assertFalse(pager.isLoading.value)
    }

    @Test
    fun loadRemainingPages_loadsEveryPageInOrder() = runBlocking {
        val fetcher = Fetcher(
            mapOf(
                "c1" to { page(listOf("b"), "c2") },
                "c2" to { page(listOf("c"), null) },
            )
        )
        val pager = pager(fetcher)
        pager.loadFirstPage()

        pager.loadRemainingPages()

        assertEquals(listOf("a", "b", "c"), pager.songIds())
        assertNull(pager.continuation.value)
        assertFalse(pager.isLoading.value)
    }

    @Test
    fun loadRemainingPages_stopsAtFailureAndKeepsLoadedSongsForRetry() = runBlocking {
        var online = false
        val errors = mutableListOf<Throwable>()
        val fetcher = Fetcher(
            mapOf(
                "c1" to { page(listOf("b"), "c2") },
                "c2" to { if (online) page(listOf("c"), null) else Result.failure(IOException("offline")) },
            )
        )
        val pager = pager(fetcher, errors = errors)
        pager.loadFirstPage()

        pager.loadRemainingPages()

        assertEquals(listOf("c1", "c2"), fetcher.requested)
        assertEquals(listOf("a", "b"), pager.songIds())
        assertEquals("c2", pager.continuation.value)
        assertFalse(pager.isLoading.value)
        assertEquals(1, errors.size)

        online = true
        pager.loadRemainingPages()

        assertEquals(listOf("a", "b", "c"), pager.songIds())
        assertNull(pager.continuation.value)
    }

    @Test
    fun loadNextPage_failureKeepsSongsAndContinuation() = runBlocking {
        val fetcher = Fetcher(mapOf("c1" to { Result.failure(IOException("offline")) }))
        val pager = pager(fetcher)
        pager.loadFirstPage()

        pager.loadNextPage()

        assertEquals(listOf("a"), pager.songIds())
        assertEquals("c1", pager.continuation.value)
        assertFalse(pager.isLoading.value)
    }

    @Test
    fun loadRemainingPages_stopsWhenAContinuationRepeats() = runBlocking {
        val errors = mutableListOf<Throwable>()
        val fetcher = Fetcher(
            mapOf(
                "c1" to { page(listOf("b"), "c2") },
                "c2" to { page(listOf("c"), "c1") },
            )
        )
        val pager = pager(fetcher, errors = errors)
        pager.loadFirstPage()

        pager.loadRemainingPages()
        pager.loadNextPage()

        assertEquals(listOf("c1", "c2"), fetcher.requested)
        assertEquals(listOf("a", "b", "c"), pager.songIds())
        assertNull(pager.continuation.value)
        assertEquals(1, errors.size)
    }

    @Test
    fun songsThatAppearOnSeveralRowsAreKept() = runBlocking {
        val fetcher = Fetcher(mapOf("c1" to { page(listOf("a", "b"), null) }))
        val pager = pager(fetcher, first = firstPage(listOf("a", "a"), "c1"))
        pager.loadFirstPage()

        pager.loadNextPage()

        assertEquals(listOf("a", "a", "a", "b"), pager.songIds())
    }

    @Test
    fun loadFirstPage_failureLeavesNothingLoaded() = runBlocking {
        val errors = mutableListOf<Throwable>()
        val pager = pager(Fetcher(emptyMap()), first = Result.failure(IOException("offline")), errors = errors)

        pager.loadFirstPage()

        assertNull(pager.playlist.value)
        assertTrue(pager.songIds().isEmpty())
        assertFalse(pager.isLoading.value)
        assertEquals(1, errors.size)
    }

    @Test
    fun cancellationIsNotReportedAsFailureAndEndsLoading() = runBlocking {
        val errors = mutableListOf<Throwable>()
        val fetcher = Fetcher(
            mapOf("c1" to { runCatching<PlaylistContinuationPage> { awaitCancellation() } })
        )
        val pager = pager(fetcher, errors = errors)
        pager.loadFirstPage()

        val job = launch(start = CoroutineStart.UNDISPATCHED) { pager.loadRemainingPages() }
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
        assertTrue(errors.isEmpty())
        assertEquals(listOf("a"), pager.songIds())
        assertEquals("c1", pager.continuation.value)
        assertFalse(pager.isLoading.value)
    }

    @Test
    fun retry_afterFirstPageFailure_loadsThePlaylist() = runBlocking {
        var online = false
        val pager = OnlinePlaylistPager(
            fetchFirstPage = {
                if (online) firstPage(listOf("a"), "c1") else Result.failure(UnknownHostException("offline"))
            },
            fetchContinuation = { error("not requested") },
            onError = {},
        )

        pager.loadFirstPage()

        assertTrue(pager.loadError.value is UnknownHostException)
        assertNull(pager.playlist.value)

        pager.loadNextPage()
        pager.loadRemainingPages()

        assertTrue(pager.loadError.value is UnknownHostException)

        online = true
        pager.retry()

        assertNull(pager.loadError.value)
        assertEquals("Playlist", pager.playlist.value?.title)
        assertEquals(listOf("a"), pager.songIds())
    }

    @Test
    fun retry_afterNextPageFailure_loadsThatPage() = runBlocking {
        var online = false
        val fetcher = Fetcher(
            mapOf("c1" to { if (online) page(listOf("b"), null) else Result.failure(IOException("offline")) })
        )
        val pager = pager(fetcher)
        pager.loadFirstPage()

        pager.loadNextPage()

        assertTrue(pager.loadError.value is IOException)

        online = true
        pager.retry()

        assertNull(pager.loadError.value)
        assertEquals(listOf("a", "b"), pager.songIds())
        assertNull(pager.continuation.value)
    }

    @Test
    fun cancellationIsNotShownAsFailure() = runBlocking {
        val fetcher = Fetcher(
            mapOf("c1" to { runCatching<PlaylistContinuationPage> { awaitCancellation() } })
        )
        val pager = pager(fetcher)
        pager.loadFirstPage()

        val job = launch(start = CoroutineStart.UNDISPATCHED) { pager.loadNextPage() }
        job.cancel()
        job.join()

        assertNull(pager.loadError.value)
    }

    @Test
    fun everySongIsReportedOnceTheLastPageIsLoaded() = runBlocking {
        var online = false
        val fetcher = Fetcher(
            mapOf(
                "c1" to { page(listOf("b"), "c2") },
                "c2" to { if (online) page(listOf("c"), null) else Result.failure(IOException("offline")) },
            )
        )
        val completed = mutableListOf<List<String>>()
        val pager = pager(fetcher, completed = completed)
        pager.loadFirstPage()
        pager.loadRemainingPages()
        assertEquals(emptyList<List<String>>(), completed)

        online = true
        pager.loadRemainingPages()
        assertEquals(listOf(listOf("a", "b", "c")), completed)

        val single = mutableListOf<List<String>>()
        pager(Fetcher(emptyMap()), firstPage(listOf("x", "y"), null), completed = single).loadFirstPage()
        assertEquals(listOf(listOf("x", "y")), single)
    }
}
