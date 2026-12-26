/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.screens.tagedit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.viewmodels.MultiSongEditorViewModel.Status
import io.github.yuuichi_s.astertune.viewmodels.SongsEditorViewModel

@Composable
fun SongsEditorScreen(
    navController: NavController,
    viewModel: SongsEditorViewModel = hiltViewModel(),
) {
    val initial = viewModel.initial
    val edited = viewModel.edited
    val close: () -> Unit = { navController.popBackStack() }

    LaunchedEffect(Unit) {
        if (!viewModel.hasSelection) close()
    }

    MultiSongEditor(
        viewModel = viewModel,
        title = R.string.edit_songs,
        onCancel = close,
        onClose = close,
        fields = { SongsFields(viewModel) },
        changes = {
            ValueChange(R.string.sort_by_artist, initial.artist, edited.artist)
            ValueChange(R.string.tag_album, initial.album, edited.album)
            ValueChange(R.string.tag_album_artist, initial.albumArtist, edited.albumArtist)
            ValueChange(R.string.tag_composer, initial.composer, edited.composer)
            ValueChange(R.string.tag_genre, initial.genres?.joinToString("; "), edited.genres?.joinToString("; "))
            ValueChange(R.string.tag_date, initial.date, edited.date)
            ValueChange(R.string.disc_number, initial.discNumber, edited.discNumber)
        }
    )
}

@Composable
private fun SongsFields(viewModel: SongsEditorViewModel) {
    val initial = viewModel.initial
    val fields = viewModel.fields
    val errors = viewModel.errors
    val enabled = viewModel.status == Status.EDITING

    MultiSongTagField(R.string.sort_by_artist, fields.artist, initial.artist, enabled, errors.artist) {
        viewModel.fields = fields.copy(artist = it)
    }
    MultiSongTagField(R.string.tag_album, fields.album, initial.album, enabled) {
        viewModel.fields = fields.copy(album = it)
    }
    MultiSongTagField(R.string.tag_album_artist, fields.albumArtist, initial.albumArtist, enabled) {
        viewModel.fields = fields.copy(albumArtist = it)
    }
    MultiSongTagField(R.string.tag_composer, fields.composer, initial.composer, enabled) {
        viewModel.fields = fields.copy(composer = it)
    }
    MultiSongGenreField(viewModel, enabled)
    MultiSongTagField(R.string.tag_date, fields.date, initial.date, enabled, errors.date) {
        viewModel.fields = fields.copy(date = it)
    }
    MultiSongTagField(
        R.string.disc_number, fields.discNumber, initial.discNumber, enabled, errors.discNumber,
        keyboardType = KeyboardType.Number
    ) { viewModel.fields = fields.copy(discNumber = it) }
}
