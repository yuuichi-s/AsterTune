/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.app.Application
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.yuuichi_s.astertune.extensions.queueEntry
import io.github.yuuichi_s.astertune.extensions.toMediaItem
import io.github.yuuichi_s.astertune.models.QueueEntry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SessionPlayerTest {
    private val playing = songs("a", "b", "c").map { QueueEntry(it).toMediaItem() }
    private val player = PlaylistPlayer(playing, currentIndex = 1)
    private val queue = RecordingQueue()
    private val sessionPlayer = SessionPlayer(player, queue)

    @Test
    fun selectingThePlayingSongsAgainKeepsTheCurrentSongPlaying() {
        setOnSessionPlayer(playing, startIndex = 1)

        assertEquals(0, player.setCount)
        assertEquals(emptyList<List<Long>>(), queue.selected)
    }

    @Test
    fun selectingAnotherQueuePlaysItsSongs() {
        val other = songs("a", "b", "c").map { QueueEntry(it).toMediaItem() }

        setOnSessionPlayer(other, startIndex = 1)

        assertEquals(1, player.setCount)
        assertEquals(other.entryIds(), (0 until player.mediaItemCount).map { player.getMediaItemAt(it).queueEntry?.entryId })
        assertEquals(listOf(other.entryIds()), queue.selected)
    }

    private fun setOnSessionPlayer(mediaItems: List<MediaItem>, startIndex: Int) {
        sessionPlayer.setMediaItems(mediaItems, startIndex, C.TIME_UNSET)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun List<MediaItem>.entryIds() = map { it.queueEntry!!.entryId }

    private class PlaylistPlayer(
        private var mediaItems: List<MediaItem>,
        private var currentIndex: Int,
    ) : SimpleBasePlayer(Looper.getMainLooper()) {
        var setCount = 0
            private set

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(mediaItems.map { MediaItemData.Builder(it.queueEntry!!.entryId).setMediaItem(it).build() })
            .setCurrentMediaItemIndex(currentIndex)
            .build()

        override fun handleSetMediaItems(
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<*> {
            setCount++
            this.mediaItems = mediaItems.toList()
            currentIndex = startIndex
            return Futures.immediateVoidFuture()
        }
    }

    private class RecordingQueue : SessionPlayer.QueueRequests {
        val selected = mutableListOf<List<Long>>()

        override val shuffled = false
        override fun setShuffled(shuffled: Boolean) = throw UnsupportedOperationException()
        override fun selectQueueOfEntries(entryIds: List<Long>) {
            selected += entryIds
        }

        override fun moveSong(entryId: Long, toIndex: Int) = throw UnsupportedOperationException()
        override fun removeSong(entryId: Long) = throw UnsupportedOperationException()
        override fun close() = throw UnsupportedOperationException()
        override fun addSongs(index: Int, mediaItems: List<MediaItem>) = throw UnsupportedOperationException()
        override fun replaceSongs(entryIds: List<Long>, index: Int, mediaItems: List<MediaItem>) =
            throw UnsupportedOperationException()
    }
}
