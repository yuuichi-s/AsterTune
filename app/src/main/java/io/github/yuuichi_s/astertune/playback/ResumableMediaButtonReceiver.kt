/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.github.yuuichi_s.astertune.db.MusicDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Media button receiver that starts [MusicService] only when there is something to play.
 *
 * Android sends media buttons here while no media session of the app receives them. A service
 * started from here must post a notification within the time Android allows, or Android reports
 * an ANR, and media3 posts none for an empty player.
 */
@OptIn(UnstableApi::class)
class ResumableMediaButtonReceiver : MediaButtonReceiver() {

    private var startService = false

    override fun onReceive(context: Context, intent: Intent?) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                startService = try {
                    val database = EntryPointAccessors
                        .fromApplication(context.applicationContext, DatabaseEntryPoint::class.java)
                        .database()
                    MusicService.hasPlaybackToResume(context, database)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not check for playback to resume", e)
                    false
                }
                handleIntentAndMaybeStartTheService(context, intent)
            } finally {
                pending.finish()
            }
        }
    }

    override fun shouldStartForegroundService(context: Context, intent: Intent) = startService

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DatabaseEntryPoint {
        fun database(): MusicDatabase
    }

    private companion object {
        const val TAG = "ResumableMediaButton"
    }
}
