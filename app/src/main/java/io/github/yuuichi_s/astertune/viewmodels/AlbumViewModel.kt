package io.github.yuuichi_s.astertune.viewmodels

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.AlbumEntity
import io.github.yuuichi_s.astertune.utils.reportException
import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.models.AlbumItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AlbumViewModel @Inject constructor(
    database: MusicDatabase,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    val albumId = savedStateHandle.get<String>("albumId")!!
    val albumWithSongs = database.albumWithSongs(albumId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Whether this local album is no longer in the database. */
    val isLocalAlbumMissing = database.album(albumId)
        .map { it == null && AlbumEntity.isLocalId(albumId) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val otherVersions = MutableStateFlow<List<AlbumItem>>(emptyList())

    val isLoading = MutableStateFlow(true)

    init {
        viewModelScope.launch {
            isLoading.value = true
            val album = database.album(albumId).first()
            if (album?.album?.isLocal ?: AlbumEntity.isLocalId(albumId)) return@launch
            YouTube.album(albumId).onSuccess {
                database.transaction {
                    val savedAlbum = albumById(albumId)
                    if (savedAlbum == null) {
                        insert(it)
                    } else if (!savedAlbum.isFetched || savedAlbum.songCount != it.songs.size ||
                        songsOfOtherAlbums(it).isNotEmpty()
                    ) {
                        update(savedAlbum, it)
                    }
                }
                otherVersions.value = it.otherVersions
            }.onFailure {
                isLoading.value = false
                reportException(it)
                if (it.message?.contains("NOT_FOUND") == true && album?.album?.isFetched != false) {
                    // This album no longer exists in YouTube Music
                    database.query {
                        album?.album?.let(::delete)
                    }
                }
            }
        }
    }
}
