package io.github.yuuichi_s.astertune.db.entities

import androidx.room.ColumnInfo
import androidx.room.DatabaseView
import androidx.room.Embedded
import androidx.room.Relation

@DatabaseView(
    viewName = "playlist_song_map_preview",
    value = "SELECT * FROM playlist_song_map WHERE position <= 3 ORDER BY position")
data class PlaylistSongMapPreview(
    @ColumnInfo(index = true) val playlistId: String,
    @ColumnInfo(index = true) val songId: String,
    val position: Int,
)

data class PlaylistPreviewSong(
    @Embedded val map: PlaylistSongMapPreview,
    @Relation(
        entity = SongEntity::class,
        entityColumn = "id",
        parentColumn = "songId",
        projection = ["thumbnailUrl"],
    )
    val thumbnailUrl: String?,
)
