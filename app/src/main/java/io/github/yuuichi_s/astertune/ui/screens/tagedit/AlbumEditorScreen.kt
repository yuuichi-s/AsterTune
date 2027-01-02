/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.screens.tagedit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.viewmodels.AlbumEditorViewModel
import io.github.yuuichi_s.astertune.viewmodels.MultiSongEditorViewModel.Status

@Composable
fun AlbumEditorScreen(
    navController: NavController,
    viewModel: AlbumEditorViewModel = hiltViewModel(),
) {
    val initial = viewModel.initial
    val edited = viewModel.edited
    val trackChanges = viewModel.trackChanges

    MultiSongEditor(
        viewModel = viewModel,
        title = R.string.edit_album,
        onCancel = { navController.popBackStack() },
        onClose = { navController.closeAlbumEditor(viewModel.albumId, viewModel.savedAlbumId) },
        fields = { AlbumFields(viewModel) },
        changes = {
            ValueChange(R.string.tag_album_name, initial.album, edited.album)
            ValueChange(R.string.sort_by_artist, initial.artist, edited.artist)
            ValueChange(R.string.tag_album_artist, initial.albumArtist, edited.albumArtist)
            ValueChange(R.string.tag_date, initial.date, edited.date)
            ValueChange(R.string.tag_genre, initial.genres?.joinToString("; "), edited.genres?.joinToString("; "))
        },
        failureNote = stringResource(R.string.tag_edit_album_split_description).takeIf { viewModel.isSplit }
    ) { changes ->
        if (viewModel.renameFailed) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.tag_edit_album_change_failed),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(stringResource(R.string.tag_edit_album_change_failed_description))
                }
            }
        } else {
            changes()
        }
        if (trackChanges.isNotEmpty()) {
            item {
                HorizontalDivider(Modifier.padding(bottom = 12.dp))
                Text(stringResource(R.string.tag_edit_track_numbers), style = MaterialTheme.typography.titleMedium)
            }
            items(trackChanges, key = { it.songId }) { change ->
                val disc = change.position.disc
                val oldTotal = change.replacedTotal?.let { "/$it" }.orEmpty()
                val newTotal = if (change.replacedTotal != null) "/${change.position.total}" else ""
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(change.title, Modifier.weight(1f))
                    Text(
                        text = "$disc-${change.oldNumber ?: "—"}$oldTotal → $disc-${change.position.track}$newTotal",
                        color = if (change.isChanged) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (change.isChanged) FontWeight.Bold else null
                    )
                }
            }
        }
    }
}

/**
 * Closes the editor and returns to the saved album when possible.
 *
 * If [savedAlbumId] differs from [albumId] or is null, also closes the original album
 * screen if it is directly below the editor. Opens the new album only if its ID is known.
 */
private fun NavController.closeAlbumEditor(albumId: String, savedAlbumId: String?) {
    popBackStack()
    if (savedAlbumId == albumId) return
    val current = currentBackStackEntry
    if (current?.destination?.route == "album/{albumId}" && current.arguments?.getString("albumId") == albumId) {
        popBackStack()
    }
    if (savedAlbumId != null) navigate("album/$savedAlbumId")
}

@Composable
private fun AlbumFields(viewModel: AlbumEditorViewModel) {
    val initial = viewModel.initial
    val fields = viewModel.fields
    val errors = viewModel.errors
    val enabled = viewModel.status == Status.EDITING

    MultiSongTagField(R.string.tag_album_name, fields.album, initial.album, enabled, errors.album) {
        viewModel.fields = fields.copy(album = it)
    }
    MultiSongTagField(
        R.string.sort_by_artist, fields.artist, initial.artist, enabled && initial.artist != null, errors.artist,
        note = stringResource(R.string.tag_edit_artist_differs_note).takeIf { initial.artist == null }
    ) { viewModel.fields = fields.copy(artist = it) }
    MultiSongTagField(
        R.string.tag_album_artist, fields.albumArtist, initial.albumArtist, enabled,
        note = stringResource(R.string.tag_album_artist_note)
    ) { viewModel.fields = fields.copy(albumArtist = it) }
    MultiSongTagField(
        R.string.tag_date, fields.date, initial.date, enabled, errors.date,
        note = stringResource(R.string.tag_date_note)
    ) { viewModel.fields = fields.copy(date = it) }
    MultiSongGenreField(viewModel, enabled)
    CheckboxRow(
        title = R.string.tag_edit_renumber,
        description = R.string.tag_edit_renumber_description,
        checked = viewModel.renumber,
        enabled = enabled
    ) { viewModel.renumber = it }
    CheckboxRow(
        title = R.string.tag_edit_renumber_per_disc,
        description = R.string.tag_edit_renumber_per_disc_description,
        checked = viewModel.renumberPerDisc,
        enabled = enabled && viewModel.renumber
    ) { viewModel.renumberPerDisc = it }
}

@Composable
private fun CheckboxRow(
    title: Int,
    description: Int,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val alpha = if (enabled) 1f else 0.38f
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled, Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Column {
            Text(
                text = stringResource(title),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
            )
            Text(
                text = stringResource(description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
            )
        }
    }
}
