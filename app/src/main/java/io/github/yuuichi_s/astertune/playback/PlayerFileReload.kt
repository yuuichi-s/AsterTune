/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import androidx.media3.common.Player

/**
 * Makes [player] read a song's file again after a tag edit.
 *
 * Tag edits can invalidate the file offsets cached by ExoPlayer. Main thread only.
 */
class EditedFileReloader(private val player: Player) : Player.Listener {
    private var endedSongId: String? = null

    /**
     * Discards everything the player has read from the file of [songId].
     *
     * Reloading the current song preserves the playback position and [Player.playWhenReady].
     * A song that has ended is reloaded when it is played again.
     */
    fun onFileWritten(songId: String) {
        if (player.playbackState == Player.STATE_IDLE) return
        replaceOtherItems(songId)
        if (player.currentMediaItem?.mediaId != songId) return
        if (player.playbackState == Player.STATE_ENDED) endedSongId = songId else reload()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) return
        val songId = endedSongId ?: return
        endedSongId = null
        if (playbackState != Player.STATE_IDLE && player.currentMediaItem?.mediaId == songId) reload()
    }

    private fun reload() {
        player.stop()
        player.prepare()
    }

    /** ExoPlayer drops the data loaded ahead for an item only when the item is removed. */
    private fun replaceOtherItems(songId: String) {
        for (index in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(index)
            if (item.mediaId != songId || index == player.currentMediaItemIndex) continue
            player.addMediaItem(index + 1, item)
            player.removeMediaItem(index)
        }
    }
}
