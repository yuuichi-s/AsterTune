package io.github.yuuichi_s.astertune.db.daos

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Update
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV
import io.github.yuuichi_s.astertune.constants.PlaylistFilter
import io.github.yuuichi_s.astertune.constants.PlaylistSortType
import io.github.yuuichi_s.astertune.db.entities.Playlist
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSong
import io.github.yuuichi_s.astertune.db.entities.PlaylistSongMap
import io.github.yuuichi_s.astertune.extensions.reversed
import io.github.yuuichi_s.astertune.utils.PlaylistVideoSettings
import io.github.yuuichi_s.astertune.utils.visibleDownloadCount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// Must match isVideo in PlaylistVideos.kt.
private const val IS_VIDEO =
    "(psm.musicVideoType IS NOT NULL AND TRIM(psm.musicVideoType) != '' AND psm.musicVideoType != '$MUSIC_VIDEO_TYPE_ATV')"

private const val VIDEO_COUNTS =
    "SUM(CASE WHEN $IS_VIDEO THEN 1 ELSE 0 END) AS videoCount, " +
        "SUM(CASE WHEN $IS_VIDEO AND s.dateDownload IS NOT NULL THEN 1 ELSE 0 END) AS videoDownloadCount"

/*
 * Logic related to playlists entities and their mapping
 */

@Dao
interface PlaylistsDao {

    // region Gets
    @Transaction
    @Query("""
        SELECT 
            p.*, 
            COUNT(psm.playlistId) AS songCount,
            SUM(CASE WHEN s.dateDownload IS NOT NULL THEN 1 ELSE 0 END) AS downloadCount,
            $VIDEO_COUNTS
        FROM playlist p
            LEFT JOIN playlist_song_map psm ON p.id = psm.playlistId
            LEFT JOIN song s ON psm.songId = s.id
        WHERE p.id = :playlistId
        GROUP BY p.id
    """)
    fun playlist(playlistId: String): Flow<Playlist?>

    @Transaction
    @Query("""
        SELECT 
            p.*, 
            COUNT(psm.playlistId) AS songCount,
            SUM(CASE WHEN s.dateDownload IS NOT NULL THEN 1 ELSE 0 END) AS downloadCount,
            $VIDEO_COUNTS
        FROM playlist p
            LEFT JOIN playlist_song_map psm ON p.id = psm.playlistId
            LEFT JOIN song s ON psm.songId = s.id
        WHERE p.browseId = :browseId
        GROUP BY p.id
    """)
    fun playlistByBrowseId(browseId: String): Flow<Playlist?>

    @Transaction
    @Query("""
        SELECT
            p.*,
            COUNT(psm.playlistId) AS songCount,
            SUM(CASE WHEN s.dateDownload IS NOT NULL THEN 1 ELSE 0 END) AS downloadCount,
            $VIDEO_COUNTS
        FROM playlist p
            LEFT JOIN playlist_song_map psm ON p.id = psm.playlistId
            LEFT JOIN song s ON psm.songId = s.id
        WHERE p.browseId IN (:browseIds)
        GROUP BY p.id
    """)
    fun playlistsByBrowseIds(browseIds: List<String>): Flow<List<Playlist>>

    @Query("SELECT * FROM playlist WHERE browseId = :browseId ORDER BY bookmarkedAt DESC LIMIT 1")
    fun playlistEntityByBrowseId(browseId: String): PlaylistEntity?

    @Query("SELECT * FROM playlist WHERE id = :playlistId")
    fun playlistEntityById(playlistId: String): PlaylistEntity?

    @Transaction
    @Query("""
        SELECT 
            p.*, 
            COUNT(psm.playlistId) AS songCount,
            SUM(CASE WHEN s.dateDownload IS NOT NULL THEN 1 ELSE 0 END) AS downloadCount,
            $VIDEO_COUNTS
        FROM playlist p
            LEFT JOIN playlist_song_map psm ON p.id = psm.playlistId
            LEFT JOIN song s ON psm.songId = s.id
        WHERE p.browseId = :browseId AND (p.bookmarkedAt IS NOT NULL OR p.isLocal = 1)
        GROUP BY p.id
        ORDER BY p.name COLLATE NOCASE DESC
        LIMIT 1
    """)
    fun libraryPlaylistByBrowseId(browseId: String): Flow<Playlist?>

    @Transaction
    @Query("""
        SELECT 
            p.*, 
            COUNT(psm.playlistId) AS songCount,
            SUM(CASE WHEN s.dateDownload IS NOT NULL THEN 1 ELSE 0 END) AS downloadCount,
            $VIDEO_COUNTS
        FROM playlist p
            LEFT JOIN playlist_song_map psm ON p.id = psm.playlistId
            LEFT JOIN song s ON psm.songId = s.id
        WHERE name LIKE '%' || :query || '%'
            AND s.inLibrary IS NOT NULL
        GROUP BY p.id
        LIMIT :previewSize
    """)
    fun searchPlaylists(query: String, previewSize: Int = Int.MAX_VALUE): Flow<List<Playlist>>

    @Transaction
    @Query("SELECT * FROM playlist_song_map WHERE playlistId = :playlistId ORDER BY position, id")
    fun playlistSongs(playlistId: String): Flow<List<PlaylistSong>>

    @Query("SELECT DISTINCT songId FROM playlist_song_map WHERE playlistId = :playlistId AND songId IN (:songIds)")
    fun playlistSongIds(playlistId: String, songIds: List<String>): List<String>

    fun playlistDuplicates(playlistId: String, songIds: List<String>): Set<String> =
        songIds.distinct().chunked(500).flatMapTo(HashSet()) { playlistSongIds(playlistId, it) }

    @Query("SELECT * FROM playlist_song_map WHERE songId = :songId")
    fun songMapsToPlaylist(songId: String): List<PlaylistSongMap>

    @Query("SELECT * FROM playlist_song_map WHERE playlistId = :playlistId AND position >= :from ORDER BY position, id")
    fun songMapsToPlaylist(playlistId: String, from: Int): List<PlaylistSongMap>

    @Query("SELECT EXISTS(SELECT 1 FROM playlist WHERE id = :playlistId)")
    fun playlistExists(playlistId: String): Boolean

    @Query("SELECT id FROM song WHERE id IN (:songIds)")
    fun existingSongIds(songIds: List<String>): List<String>

    /**
     * The IDs in [songIds] that belong to songs in the database.
     * Queried in chunks to stay under the SQLite limit on bound parameters.
     */
    fun storedSongIds(songIds: List<String>): Set<String> =
        songIds.distinct().chunked(500).flatMapTo(HashSet()) { existingSongIds(it) }

    @Query("SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = :playlistId")
    fun playlistSongCount(playlistId: String): Int

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_song_map WHERE playlistId = :playlistId")
    fun nextPlaylistPosition(playlistId: String): Int

    @Query("""
        SELECT DISTINCT playlistId
        FROM playlist_song_map
        WHERE songId IN (:songs)
    """)
    fun playlistIdBySongs(songs: List<String>): Flow<List<String>>

    @Transaction
    @RawQuery(observedEntities = [PlaylistEntity::class])
    fun _getPlaylists(query: SupportSQLiteQuery): Flow<List<Playlist>>

    // TODO: do i even want an enum for this
    /**
     * Variant
     *
     * 0 -> Use this one (WHERE p.bookmarkedAt IS NOT NULL OR p.isLocal = 1)
     * 1 -> local playlists (WHERE p.isLocal AND p.bookmarkedAt IS NOT NULL)
     * 2 -> editable playlists (WHERE p.isEditable AND p.bookmarkedAt IS NOT NULL)
     *
     * The downloaded filter counts only the downloads shown under [videoSettings].
     */
    fun playlists(
        filter: PlaylistFilter,
        sortType: PlaylistSortType,
        descending: Boolean,
        variant: Int = 0,
        localSongsOnly: Boolean = false,
        videoSettings: PlaylistVideoSettings = PlaylistVideoSettings.None,
    ): Flow<List<Playlist>> {
        val orderBy = when (sortType) {
            PlaylistSortType.CREATE_DATE -> "p.rowId ASC"
            PlaylistSortType.NAME -> "p.name COLLATE NOCASE ASC"
            PlaylistSortType.SONG_COUNT -> "songCount ASC"
        }

        val having = when (filter) {
            PlaylistFilter.DOWNLOADED -> "HAVING SUM(CASE WHEN s.dateDownload IS NOT NULL THEN 1 ELSE 0 END) > 0"
            else -> ""
        }.let { base ->
            if (!localSongsOnly) base
            else if (base.isEmpty()) "HAVING SUM(CASE WHEN s.isLocal = 0 THEN 1 ELSE 0 END) = 0"
            else "$base AND SUM(CASE WHEN s.isLocal = 0 THEN 1 ELSE 0 END) = 0"
        }

        val where = when (variant) {
            1 -> "WHERE p.isLocal AND p.bookmarkedAt IS NOT NULL"
            2 -> "WHERE p.isEditable AND p.bookmarkedAt IS NOT NULL"
            else -> "WHERE p.bookmarkedAt IS NOT NULL OR p.isLocal = 1"
        }

        val query = SimpleSQLiteQuery("""
            SELECT 
                p.*, 
                COUNT(psm.playlistId) AS songCount,
                SUM(CASE WHEN s.dateDownload IS NOT NULL THEN 1 ELSE 0 END) AS downloadCount,
                $VIDEO_COUNTS
            FROM playlist p
                LEFT JOIN playlist_song_map psm ON p.id = psm.playlistId
                LEFT JOIN song s ON psm.songId = s.id
            $where
            GROUP BY p.id
            $having
            ORDER BY $orderBy
        """)

        return _getPlaylists(query).map { playlists ->
            playlists
                .filter { filter != PlaylistFilter.DOWNLOADED || it.visibleDownloadCount(videoSettings) > 0 }
                .reversed(descending)
        }
    }

    fun playlistInLibraryAsc() = playlists(PlaylistFilter.LIBRARY, PlaylistSortType.CREATE_DATE, false)
    // endregion

    // region Inserts
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(playlist: PlaylistEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(map: PlaylistSongMap)
    // endregion

    // region Updates
    @Update
    fun update(playlist: PlaylistEntity)

    @Update
    fun update(map: PlaylistSongMap)

    @Update
    fun update(playlistEntity: PlaylistEntity, playlistItem: PlaylistItem) {
        update(playlistEntity.copy(
            name = playlistItem.title.ifBlank { playlistEntity.name },
            browseId = playlistItem.id,
            isEditable = playlistItem.isEditable,
            thumbnailUrl = playlistItem.thumbnail?.takeIf { it.isNotBlank() } ?: playlistEntity.thumbnailUrl,
            remoteSongCount = playlistItem.songCount ?: playlistEntity.remoteSongCount,
            playEndpointParams = playlistItem.playEndpoint?.params,
            shuffleEndpointParams = playlistItem.shuffleEndpoint?.params,
            radioEndpointParams = playlistItem.radioEndpoint?.params?.takeIf { it.isNotBlank() }
                ?: playlistEntity.radioEndpointParams
        ))
    }

    @Query("UPDATE playlist SET remoteSongCount = :songCount WHERE browseId = :browseId")
    fun updateRemoteSongCount(browseId: String, songCount: Int)

    /**
     * Appends the songs still in the database and returns their IDs in the order added.
     * Local songs removed from the library are not recreated, even if the player still shows them.
     */
    @Transaction
    fun addSongToPlaylist(playlistId: String, songIds: List<String>): List<String> {
        var position = nextPlaylistPosition(playlistId)
        val storedIds = storedSongIds(songIds)
        val addedIds = songIds.filter { it in storedIds }
        addedIds.forEach { id ->
            insert(
                PlaylistSongMap(
                    songId = id,
                    playlistId = playlistId,
                    position = position++
                )
            )
        }
        return addedIds
    }

    @Transaction
    fun updatePlaylistPositions(rows: List<PlaylistSongMap>) {
        rows.forEachIndexed { index, row ->
            if (row.position != index) update(row.copy(position = index))
        }
    }

    @Transaction
    @Query("UPDATE playlist SET isLocal = 1 WHERE id = :playlistId")
    fun playlistDesync(playlistId: String)

    @Transaction
    @Query(
        """
        UPDATE playlist_song_map SET position = 
            CASE 
                WHEN position < :fromPosition THEN position + 1
                WHEN position > :fromPosition THEN position - 1
                ELSE :toPosition
            END 
        WHERE playlistId = :playlistId AND position BETWEEN MIN(:fromPosition, :toPosition) AND MAX(:fromPosition, :toPosition)
    """
    )
    fun move(playlistId: String, fromPosition: Int, toPosition: Int)

    @Query("UPDATE playlist_song_map SET position = position + 1 WHERE playlistId = :playlistId AND position >= :fromPosition")
    fun shiftPlaylistPositions(playlistId: String, fromPosition: Int)
    // endregion

    // region Deletes
    @Delete
    fun delete(playlist: PlaylistEntity)

    @Query("DELETE FROM playlist WHERE browseId = :browseId")
    fun deletePlaylistById(browseId: String)

    @Query("DELETE FROM playlist_song_map WHERE playlistId = :playlistId")
    fun clearPlaylist(playlistId: String)

    @Delete
    fun delete(playlistSongMap: PlaylistSongMap)
    // endregion
}
