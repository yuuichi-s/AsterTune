package io.github.yuuichi_s.astertune.ui.dialog

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.IndeterminateCheckBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import io.github.yuuichi_s.astertune.LocalDatabase
import io.github.yuuichi_s.astertune.LocalSyncUtils
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.constants.ListThumbnailSize
import io.github.yuuichi_s.astertune.constants.PlaylistFilter
import io.github.yuuichi_s.astertune.constants.PlaylistSortDescendingKey
import io.github.yuuichi_s.astertune.constants.PlaylistSortType
import io.github.yuuichi_s.astertune.constants.PlaylistSortTypeKey
import io.github.yuuichi_s.astertune.constants.SyncMode
import io.github.yuuichi_s.astertune.constants.YtmSyncModeKey
import io.github.yuuichi_s.astertune.db.entities.Playlist
import io.github.yuuichi_s.astertune.extensions.isInternetConnected
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.ui.component.SortHeader
import io.github.yuuichi_s.astertune.ui.component.items.ListItem
import io.github.yuuichi_s.astertune.ui.component.items.PlaylistListItem
import io.github.yuuichi_s.astertune.utils.rememberEnumPreference
import io.github.yuuichi_s.astertune.utils.rememberPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@Composable
fun AddToPlaylistDialog(
    navController: NavController,
    allowSyncing: Boolean = true,
    initialTextFieldValue: String? = null,
    loadSongs: suspend () -> Result<List<MediaMetadata>>,
    onDismiss: () -> Unit,
) {
    val database = LocalDatabase.current
    val syncUtils = LocalSyncUtils.current
    val context = LocalContext.current

    val (sortType, onSortTypeChange) = rememberEnumPreference(PlaylistSortTypeKey, PlaylistSortType.CREATE_DATE)
    val (sortDescending, onSortDescendingChange) = rememberPreference(PlaylistSortDescendingKey, true)
    val syncMode by rememberEnumPreference(key = YtmSyncModeKey, defaultValue = SyncMode.RW)

    var playlists by remember {
        mutableStateOf(emptyList<Playlist>())
    }
    var showCreatePlaylistDialog by rememberSaveable {
        mutableStateOf(false)
    }

    var selectedPlaylist by remember {
        mutableStateOf<Playlist?>(null)
    }
    var songs by remember {
        mutableStateOf<List<MediaMetadata>?>(null)
    }
    val songIds = remember(songs) { songs.orEmpty().map { it.id }.distinct() }
    var playlistIdsContainingSongs by remember {
        mutableStateOf(emptySet<String>())
    }
    var duplicateCount by remember { mutableStateOf(0) }
    var submitted by remember { mutableStateOf(false) }

    LaunchedEffect(sortType, sortDescending, syncMode) {
        if (syncMode == SyncMode.RO) {
            database.playlists(PlaylistFilter.LIBRARY, sortType, sortDescending, 1).collect {
                playlists = it
            }
        } else {
            database.playlists(PlaylistFilter.LIBRARY, sortType, sortDescending, 2).collect {
                playlists = it
            }
        }
    }

    fun confirm(playlist: Playlist, preparedSongs: List<MediaMetadata>, skipDuplicates: Boolean) {
        if (submitted) return

        submitted = true
        syncUtils.addPlaylistSongs(playlist.id, preparedSongs, skipDuplicates)
        onDismiss()
    }

    LaunchedEffect(Unit) {
        val preparedSongs = try {
            loadSongs().getOrThrow()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            val message = if (context.isInternetConnected()) R.string.error_unknown else R.string.error_no_internet
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            onDismiss()
            return@LaunchedEffect
        }
        if (preparedSongs.isEmpty()) {
            Toast.makeText(context, R.string.playlist_no_songs_to_add, Toast.LENGTH_SHORT).show()
            onDismiss()
        } else {
            songs = preparedSongs.toList()
        }
    }

    LaunchedEffect(playlists, songIds) {
        playlistIdsContainingSongs = withContext(Dispatchers.IO) {
            songIds.chunked(500).flatMapTo(HashSet()) {
                database.playlistIdBySongs(it).first()
            }
        }
    }

    LaunchedEffect(selectedPlaylist, songs) {
        val playlist = selectedPlaylist ?: return@LaunchedEffect
        val preparedSongs = songs ?: return@LaunchedEffect
        duplicateCount = withContext(Dispatchers.IO) {
            database.playlistDuplicates(playlist.id, songIds).size
        }
        if (duplicateCount == 0) {
            confirm(playlist, preparedSongs, skipDuplicates = false)
        }
    }

    fun dismissDuplicates() {
        duplicateCount = 0
        selectedPlaylist = null
    }

    ListDialog(
        onDismiss = onDismiss
    ) {
        if (songs == null || (selectedPlaylist != null && duplicateCount == 0)) {
            item {
                LinearProgressIndicator(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }
        }
        item {
            ListItem(
                title = stringResource(R.string.create_playlist),
                thumbnailContent = {
                    Image(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onBackground),
                        modifier = Modifier.size(ListThumbnailSize)
                    )
                },
                modifier = Modifier.clickable {
                    showCreatePlaylistDialog = true
                }
            )
        }

        item {
            InfoLabel(
                text = stringResource(R.string.playlist_add_local_to_synced_note),
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }

        item {
            SortHeader(
                sortType = sortType,
                sortDescending = sortDescending,
                onSortTypeChange = onSortTypeChange,
                onSortDescendingChange = onSortDescendingChange,
                sortTypeText = { sortType ->
                    when (sortType) {
                        PlaylistSortType.CREATE_DATE -> R.string.sort_by_create_date
                        PlaylistSortType.NAME -> R.string.sort_by_name
                        PlaylistSortType.SONG_COUNT -> R.string.sort_by_song_count
                    }
                },
                modifier = Modifier
                    .padding(horizontal = 16.dp)
            )
        }

        items(playlists) { playlist ->
            PlaylistListItem(
                playlist = playlist,
                trailingContent = {
                    val inPlaylist = playlist.id in playlistIdsContainingSongs
                    val icon =
                        if (inPlaylist && songIds.size == 1) {
                            Icons.Rounded.CheckBox
                        } else if (inPlaylist) {
                            Icons.Rounded.IndeterminateCheckBox
                        } else {
                            Icons.Rounded.CheckBoxOutlineBlank
                        }

                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(end = 8.dp)
                    )
                },
                modifier = Modifier.clickable(enabled = selectedPlaylist == null) {
                    if (selectedPlaylist == null) selectedPlaylist = playlist
                }
            )
        }

        if (syncMode == SyncMode.RO) {
            item {
                TextButton(
                    onClick = {
                        navController.navigate("settings/account_sync")
                        onDismiss()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.playlist_missing_note),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = TextUnit(12F, TextUnitType.Sp),
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                }
            }
        }
    }

    if (showCreatePlaylistDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreatePlaylistDialog = false },
            initialTextFieldValue = initialTextFieldValue,
            allowSyncing = allowSyncing
        )
    }

    val playlist = selectedPlaylist
    val preparedSongs = songs
    if (duplicateCount > 0 && playlist != null && preparedSongs != null) {
        DefaultDialog(
            title = { Text(stringResource(R.string.duplicates)) },
            buttons = {
                TextButton(
                    onClick = { confirm(playlist, preparedSongs, skipDuplicates = true) }
                ) {
                    Text(stringResource(R.string.skip_duplicates))
                }

                TextButton(
                    onClick = { confirm(playlist, preparedSongs, skipDuplicates = false) }
                ) {
                    Text(stringResource(R.string.add_anyway))
                }

                TextButton(
                    onClick = ::dismissDuplicates
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
            onDismiss = ::dismissDuplicates
        ) {
            Text(
                text = if (duplicateCount == 1) {
                    stringResource(R.string.duplicates_description_single)
                } else {
                    stringResource(R.string.duplicates_description_multiple, duplicateCount)
                },
                textAlign = TextAlign.Start,
                modifier = Modifier.align(Alignment.Start)
            )

            if (!playlist.playlist.isLocal) {
                Text(stringResource(R.string.playlist_synced_duplicates_note))
            }
        }
    }
}
