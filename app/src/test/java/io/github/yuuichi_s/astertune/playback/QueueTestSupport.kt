/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import androidx.media3.common.Player
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueSnapshot

fun song(id: String) = MediaMetadata(
    id = id,
    title = id,
    artists = emptyList(),
    duration = 0,
    genre = null,
)

fun songs(vararg ids: String) = ids.map(::song)

/**
 * Plays [songs] as the queue named [title] from the song at [startIndex], as playing a list of
 * songs from a screen does.
 */
fun QueueController.play(
    title: String,
    songs: List<MediaMetadata>,
    startIndex: Int = 0,
    shuffled: Boolean = false,
    replace: Boolean = false,
): QueueSnapshot? {
    val loadId = execute(QueueCommand.StartLoad(null))
    return execute(
        QueueCommand.PlayQueue(
            loadId,
            title,
            songs,
            shuffled = shuffled,
            replace = replace,
            startIndex = startIndex,
            continuationEndpoint = null,
            start = QueueCommand.Start.BEGINNING,
        )
    ).queue
}

/** What the service passes to a command that may close the player. */
fun FakeQueueControllerHost.closing(positionMs: Long = 0) =
    QueueCommand.Closing(songId = currentSongId, positionMs = positionMs, saveQueues = true)

/** Reports that the player moved to its song at [playerIndex], as the service does. */
fun QueueController.transition(
    host: FakeQueueControllerHost,
    playerIndex: Int,
    closed: Boolean = false,
    reason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
): QueueCommand.SongTransitionResult = execute(
    QueueCommand.SongTransition(
        entryId = host.getQueueEntryAt(playerIndex).entryId,
        hasSong = true,
        playerIndex = playerIndex,
        playerSongCount = host.mediaItemCount,
        reason = reason,
        repeatMode = Player.REPEAT_MODE_OFF,
        closed = closed,
    )
)

fun QueueController.queueTitled(title: String) = queueState.queues.single { it.title == title }

fun QueueController.titles() = queueState.queues.map { it.title }
