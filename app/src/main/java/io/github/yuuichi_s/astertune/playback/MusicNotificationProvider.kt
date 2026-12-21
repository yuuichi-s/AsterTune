/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList

/**
 * Includes the button after play/pause in the compact view when Next is unavailable.
 *
 * This affects Android 12 and earlier. Android 13 and later build media controls
 * from the session.
 */
@OptIn(UnstableApi::class)
class MusicNotificationProvider(
    context: Context,
    notificationIdProvider: NotificationIdProvider,
    channelId: String,
    channelNameResourceId: Int,
) : DefaultMediaNotificationProvider(context, notificationIdProvider, channelId, channelNameResourceId) {

    override fun addNotificationActions(
        mediaSession: MediaSession,
        mediaButtons: ImmutableList<CommandButton>,
        builder: NotificationCompat.Builder,
        actionFactory: MediaNotification.ActionFactory,
    ): IntArray {
        val compactViewIndices = super.addNotificationActions(mediaSession, mediaButtons, builder, actionFactory)
        if (compactViewIndices.size >= 3 || mediaButtons.any { it.slots[0] == CommandButton.SLOT_FORWARD }) {
            return compactViewIndices
        }
        val afterPlayPause = mediaButtons.indexOfFirst { it.slots[0] == CommandButton.SLOT_CENTRAL } + 1
        if (afterPlayPause == 0 || afterPlayPause >= mediaButtons.size || afterPlayPause in compactViewIndices) {
            return compactViewIndices
        }
        return compactViewIndices + afterPlayPause
    }
}
