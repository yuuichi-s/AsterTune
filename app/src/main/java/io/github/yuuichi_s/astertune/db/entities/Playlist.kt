package io.github.yuuichi_s.astertune.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.Embedded
import androidx.room.Relation

@Immutable
data class Playlist(
    @Embedded
    val playlist: PlaylistEntity,
    val songCount: Int,
    val downloadCount: Int,
    val videoCount: Int,
    val videoDownloadCount: Int,
    @Relation(
        entity = PlaylistSongMapPreview::class,
        entityColumn = "playlistId",
        parentColumn = "id",
    )
    private val previewSongs: List<PlaylistPreviewSong>,
) : LocalItem() {
    override val id: String
        get() = playlist.id
    override val title: String
        get() = playlist.name
    override val thumbnailUrl: String?
        get() = null

    val thumbnails: List<String>
        get() {
            return if (playlist.thumbnailUrl != null)
                listOf(playlist.thumbnailUrl)
            else previewSongs.sortedBy { it.map.position }.mapNotNull { it.thumbnailUrl }
        }
}
