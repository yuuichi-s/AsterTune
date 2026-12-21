/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.app.Application
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.ListenableFuture
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.createEmptyTestDatabase
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import io.github.yuuichi_s.astertune.models.QueueState
import io.github.yuuichi_s.astertune.utils.PlaylistSongCounts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class AndroidAutoRequestTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var database: MusicDatabase
    private lateinit var callback: MediaLibrarySessionCallback
    private lateinit var session: MediaLibrarySession
    private val controller = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
        "com.google.android.projection.gearhead",
        0,
        0,
        MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION,
        MediaSession.ControllerInfo.LEGACY_CONTROLLER_INTERFACE_VERSION,
        false,
        Bundle.EMPTY,
        false,
    )

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        callback = MediaLibrarySessionCallback(
            context,
            database,
            MutableStateFlow(emptyMap()),
            PlaylistSongCounts({ error("No network in tests") }, CoroutineScope(Dispatchers.Unconfined)),
        )
        callback.queues = NoQueues()
        session = MediaLibrarySession.Builder(context, EmptyPlayer(), callback).build()
    }

    @After
    fun tearDown() {
        session.release()
        database.close()
    }

    @Test
    fun listsOpenAfterAVoiceRequestWithoutSongName() {
        val rejected = playVoice("")

        val tabs = callback.onGetChildren(session, controller, MusicService.ROOT, 0, Int.MAX_VALUE, null).await()

        assertTrue(rejected.isFailure)
        assertEquals(4, tabs.getOrThrow().value?.size)
    }

    private fun playVoice(query: String) = callback.onSetMediaItems(
        session,
        controller,
        mutableListOf(
            MediaItem.Builder()
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(query).build())
                .build()
        ),
        0,
        0,
    ).await()

    private fun <T> ListenableFuture<T>.await(): Result<T> {
        val deadline = System.currentTimeMillis() + 5_000
        while (!isDone) {
            check(System.currentTimeMillis() < deadline) { "The request did not finish" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return try {
            Result.success(get())
        } catch (e: ExecutionException) {
            Result.failure(e.cause ?: e)
        } catch (e: CancellationException) {
            Result.failure(e)
        }
    }

    private class NoQueues : SessionQueues {
        override suspend fun loadedQueueState() = QueueState()
        override suspend fun loadOpenQueue(queueId: Long): MediaSession.MediaItemsWithStartPosition? = null
        override suspend fun loadCurrentQueue(): MediaSession.MediaItemsWithStartPosition? = null
        override suspend fun addControllerQueue(title: String, songs: List<MediaMetadata?>, startIndex: Int): QueueSnapshot? = null
        override suspend fun queueToResume(forPlayback: Boolean): MusicService.QueueToResume? = null
    }

    private class EmptyPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        override fun getState() = State.Builder().build()
    }
}
