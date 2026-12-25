/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.viewmodels

import android.content.Context
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.playback.MusicService
import io.github.yuuichi_s.astertune.tagedit.LocalTagFile
import io.github.yuuichi_s.astertune.tagedit.LocalTagSaver
import io.github.yuuichi_s.astertune.utils.dataStore
import io.github.yuuichi_s.astertune.utils.scanners.LocalAlbumArtworkStatus

internal fun createLocalTagSaver(context: Context, database: MusicDatabase, service: MusicService) = LocalTagSaver(
    database = database,
    artworkStatus = LocalAlbumArtworkStatus(context.dataStore),
    openForWrite = { LocalTagFile.openForWrite(context, it) },
    replaceInQueues = { service.replaceEditedSong(it) },
    onFileWritten = service::reloadEditedSongFile,
)
