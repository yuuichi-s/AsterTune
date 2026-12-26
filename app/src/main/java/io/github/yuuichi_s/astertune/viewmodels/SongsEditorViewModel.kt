/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.viewmodels

import android.content.Context
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.tagedit.SongTagEditor
import kotlinx.coroutines.flow.first
import javax.inject.Inject

@HiltViewModel
class SongsEditorViewModel @Inject constructor(
    @ApplicationContext context: Context,
    database: MusicDatabase,
) : MultiSongEditorViewModel(context, database) {
    /** False if the process was restarted after the songs were selected. */
    val hasSelection = selectedSongIds.isNotEmpty()

    init {
        val ids = selectedSongIds
        if (ids.isNotEmpty()) {
            load {
                database.localSongsInOrder(ids).first()
                    .takeIf { songs -> songs.isNotEmpty() && songs.all { SongTagEditor.isEditable(it.song) } }
            }
        }
    }

    companion object {
        /** Kept in memory because large selections may exceed the size limit for navigation arguments. */
        var selectedSongIds: List<String> = emptyList()
    }
}
