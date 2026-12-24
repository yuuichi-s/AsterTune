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
 * Reloads the current song's file after a tag edit.
 *
 * Tag edits can invalidate the file offsets cached by ExoPlayer.
 * Reloading preserves the playback position and [Player.playWhenReady].
 *
 * @return true if [songId] matches the current song and reloading started
 *     while the player was buffering or ready
 */
fun Player.reloadIfCurrentSong(songId: String): Boolean {
    if (currentMediaItem?.mediaId != songId) return false
    if (playbackState != Player.STATE_BUFFERING && playbackState != Player.STATE_READY) return false
    stop()
    prepare()
    return true
}
