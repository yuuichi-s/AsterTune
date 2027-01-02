package io.github.yuuichi_s.astertune.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import io.github.yuuichi_s.astertune.utils.syncCoroutine
import com.zionhuang.innertube.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.apache.commons.lang3.RandomStringUtils
import java.time.LocalDateTime

@Immutable
@Entity(tableName = "album")
data class AlbumEntity(
    @PrimaryKey val id: String,
    val playlistId: String? = null,
    val title: String,
    val year: Int? = null,
    val thumbnailUrl: String? = null,
    val themeColor: Int? = null,
    val songCount: Int,
    val duration: Int,
    val lastUpdateTime: LocalDateTime = LocalDateTime.now(),
    val bookmarkedAt: LocalDateTime? = null,
    @ColumnInfo(name = "isLocal", defaultValue = false.toString())
    val isLocal: Boolean = false
) {

    fun localToggleLike() = copy(
        bookmarkedAt = if (bookmarkedAt != null) null else LocalDateTime.now()
    )

    fun toggleLike() = localToggleLike().also {
        CoroutineScope(syncCoroutine).launch {
            val likedId = playlistId
                ?: if (isLocal) null else YouTube.album(id, withSongs = false).getOrNull()?.album?.playlistId
            if (likedId != null)
                YouTube.likePlaylist(likedId, bookmarkedAt == null)
            this.cancel()
        }
    }

    /** Whether YouTube album information is saved, which an album saved only from its songs lacks. */
    val isFetched: Boolean
        get() = playlistId != null

    companion object {
        fun generateAlbumId() = "LB" + RandomStringUtils.secure().next(8, true, false)

        /** Whether [id] was generated for a local album, including those with a genre-style ID. */
        fun isLocalId(id: String) = id.startsWith("LB") || id.startsWith("LG")
    }
}