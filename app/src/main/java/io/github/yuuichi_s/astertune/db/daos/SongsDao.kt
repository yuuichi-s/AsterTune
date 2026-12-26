package io.github.yuuichi_s.astertune.db.daos

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Transaction
import androidx.room.Update
import io.github.yuuichi_s.astertune.constants.SongSortType
import io.github.yuuichi_s.astertune.db.entities.PlayCountEntity
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import io.github.yuuichi_s.astertune.extensions.reversed
import io.github.yuuichi_s.astertune.utils.fixFilePath
import io.github.yuuichi_s.astertune.utils.pathPrefixUpperBound
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.LocalDateTime
import java.time.ZoneOffset

// Year-only tags use January 1 in epoch milliseconds.
// Check for NULL because printf() would format it as 0000.
private const val RELEASE_DATE_ORDER =
    "COALESCE(date, CASE WHEN year IS NOT NULL THEN strftime('%s', printf('%04d-01-01', year)) * 1000 END)"

@Dao
interface SongsDao {

    // region Gets
    @Transaction
    @Query("SELECT * FROM song WHERE id = :songId")
    fun song(songId: String?): Flow<Song?>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 1 AND id IN (:ids)")
    fun localSongsByIds(ids: List<String>): Flow<List<Song>>

    /**
     * Returns matching local songs in the order specified by [ids].
     *
     * Queries IDs in batches to stay within SQLite's limit on bound parameters.
     */
    fun localSongsInOrder(ids: List<String>): Flow<List<Song>> {
        if (ids.isEmpty()) return flowOf(emptyList())
        return combine(ids.distinct().chunked(500).map(::localSongsByIds)) { chunks ->
            val songs = chunks.flatMap { it }.associateBy { it.id }
            ids.mapNotNull(songs::get)
        }
    }

    @Transaction
    @Query("SELECT * FROM song WHERE title LIKE '%' || :query || '%' AND (inLibrary IS NOT NULL OR dateDownload IS NOT NULL) LIMIT :previewSize")
    fun searchSongs(query: String, previewSize: Int = Int.MAX_VALUE): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE title LIKE '%' || :query || '%' LIMIT :previewSize")
    fun searchSongsInDb(query: String, previewSize: Int = Int.MAX_VALUE): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE title LIKE '%' || :query || '%' AND isLocal = 1 LIMIT :previewSize")
    fun searchSongsAllLocal(query: String, previewSize: Int = Int.MAX_VALUE): Flow<List<Song>>


    /**
     * Does not include unavailable songs
     */
    fun searchSongsAllLocalInDir(dir: String, query: String, previewSize: Int = Int.MAX_VALUE): Flow<List<Song>> {
        val fixedDir = fixFilePath(dir)
        return _searchSongsAllLocalInDir(fixedDir, pathPrefixUpperBound(fixedDir), query, previewSize)
    }

    @Transaction
    @Query("""
        SELECT * FROM song
        WHERE isLocal = 1 AND inLibrary IS NOT NULL AND localPath >= :dir AND localPath < :dirEnd
        AND title LIKE '%' || :query || '%'
        LIMIT :previewSize
        """)
    fun _searchSongsAllLocalInDir(dir: String, dirEnd: String, query: String, previewSize: Int): Flow<List<Song>>

    @Transaction
    @Query("""
        SELECT *
        FROM song
        WHERE id IN (SELECT songId
                     FROM event
                     WHERE timestamp > :fromTimeStamp
                     GROUP BY songId
                     ORDER BY SUM(playTime) DESC
                     LIMIT :limit
                     OFFSET :offset)
    """)
    fun mostPlayedSongs(fromTimeStamp: Long, limit: Int = 6, offset: Int = 0): Flow<List<Song>>

    @Query("SELECT sum(count) from playCount WHERE song = :songId")
    fun getLifetimePlayCount(songId: String?): Int

    @Query("SELECT * FROM playCount WHERE song = :songId")
    fun playCountsBySong(songId: String): List<PlayCountEntity>

    @Query("SELECT sum(count) from playCount WHERE song = :songId AND year = :year")
    fun getPlayCountByYear(songId: String?, year: Int): Flow<Int>

    @Query("SELECT count from playCount WHERE song = :songId AND year = :year AND month = :month")
    fun getPlayCountByMonth(songId: String?, year: Int, month: Int): Flow<Int>

    @Transaction
    @Query("SELECT * FROM song WHERE liked AND dateDownload IS NULL")
    fun likedSongsNotDownloaded(): Flow<List<Song>>

    // region Songs Sort
    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL ORDER BY rowId")
    fun songsByRowIdAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL ORDER BY inLibrary")
    fun songsByCreateDateAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL ORDER BY $RELEASE_DATE_ORDER")
    fun songsByReleaseDateAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL ORDER BY dateModified")
    fun songsByDateModifiedAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL ORDER BY title COLLATE NOCASE ASC")
    fun songsByNameAsc(): Flow<List<Song>>

    @Transaction
    @Query("""
        SELECT * FROM song 
        WHERE inLibrary IS NOT NULL 
        ORDER BY (
            SELECT LOWER(GROUP_CONCAT(name, ''))
            FROM artist
            WHERE id IN (SELECT artistId FROM song_artist_map WHERE songId = song.id)
            ORDER BY name
        ) COLLATE NOCASE
    """)
    fun songsByArtistAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT song.* FROM song_artist_map JOIN song ON song_artist_map.songId = song.id WHERE artistId = :artistId AND inLibrary IS NOT NULL LIMIT :previewSize")
    fun artistSongsPreview(artistId: String, previewSize: Int = 3): Flow<List<Song>>

    @RewriteQueriesToDropUnusedColumns
    @Transaction
    @Query("""
        SELECT song.*, (SELECT SUM(playCount.count) 
            FROM playCount 
            WHERE playCount.song = song.id) AS pc 
        FROM song 
        WHERE inLibrary IS NOT NULL 
        ORDER BY pc ASC
    """)
    fun songsByPlayCountAsc(): Flow<List<Song>>

    fun songs(sortType: SongSortType, descending: Boolean) =
        when (sortType) {
            SongSortType.CREATE_DATE -> songsByCreateDateAsc()
            SongSortType.MODIFIED_DATE -> songsByDateModifiedAsc()
            SongSortType.RELEASE_DATE -> songsByReleaseDateAsc()
            SongSortType.NAME -> songsByNameAsc()
            SongSortType.ARTIST -> songsByArtistAsc()
            SongSortType.PLAY_COUNT -> songsByPlayCountAsc()
        }.map { it.reversed(descending) }

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 1 and inLibrary IS NOT NULL")
    fun allLocalSongs(): List<Song>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 1 AND inLibrary IS NOT NULL")
    fun allLocalSongsFlow(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 1")
    fun allLocalDbSongs(): List<Song>

    @Transaction
    @Query("""
        SELECT * FROM song
        WHERE isLocal = 1 AND localpath LIKE :filter || '%'
    """)
    fun localDbSongsInDir(filter: String): Flow<List<Song>>

    /**
     * Does not include unavailable songs
     */
    fun localSongsInDirShallow(filter: String): List<Song> {
        val fixedDir = fixFilePath(filter)
        return _localSongsInDirShallow(fixedDir, pathPrefixUpperBound(fixedDir))
    }

    @Transaction
    @Query("""
        SELECT * FROM song
        WHERE isLocal = 1 AND inLibrary IS NOT NULL AND localPath >= :dir AND localPath < :dirEnd
        AND instr(substr(localpath, length(:dir) + 1), '/') = 0
        UNION
        SELECT * FROM song
        WHERE isLocal = 1 AND inLibrary IS NOT NULL AND localPath >= :dir AND localPath < :dirEnd
        GROUP BY rtrim(localPath, replace(localPath, '/', ''))
    """)
    fun _localSongsInDirShallow(dir: String, dirEnd: String): List<Song>

    /**
     * Songs directly in the directory, excluding subdirectories. Does not include unavailable songs
     */
    fun localSongsDirectlyInDir(dir: String): Flow<List<Song>> {
        val fixedDir = fixFilePath(dir)
        return _localSongsDirectlyInDir(fixedDir, pathPrefixUpperBound(fixedDir))
    }

    @Transaction
    @Query("""
        SELECT * FROM song
        WHERE isLocal = 1 AND inLibrary IS NOT NULL AND localPath >= :dir AND localPath < :dirEnd
        AND instr(substr(localpath, length(:dir) + 1), '/') = 0
    """)
    fun _localSongsDirectlyInDir(dir: String, dirEnd: String): Flow<List<Song>>

    fun localSongsInDirDeep(filter: String): List<Song> {
        val fixedDir = fixFilePath(filter)
        return _localSongsInDirDeep(fixedDir, pathPrefixUpperBound(fixedDir))
    }

    @Transaction
    @Query("""
        SELECT * FROM song
        WHERE isLocal = 1 AND inLibrary IS NOT NULL AND localPath >= :dir AND localPath < :dirEnd
    """)
    fun _localSongsInDirDeep(dir: String, dirEnd: String): List<Song>

    /**
     * Number of songs in the directory and its subdirectories. Does not include unavailable songs
     */
    fun localSongCountInPath(path: String): Flow<Int> {
        val fixedDir = fixFilePath(path)
        return _localSongCountInPath(fixedDir, pathPrefixUpperBound(fixedDir))
    }

    @Query("""
        SELECT count(*) FROM song
        WHERE isLocal = 1 AND inLibrary IS NOT NULL AND localPath >= :dir AND localPath < :dirEnd
    """)
    fun _localSongCountInPath(dir: String, dirEnd: String): Flow<Int>

    @Query("""
        SELECT * FROM song
        WHERE localPath IN (
            SELECT localPath
            FROM song
            GROUP BY localPath
            HAVING COUNT(*) > 1
        )
        ORDER BY localPath
    """)
    fun duplicatedLocalSongs(): List<SongEntity>
    // endregion

    // region Liked Songs Sort
    @Query("SELECT COUNT(1) FROM song WHERE liked")
    fun likedSongsCount(): Flow<Int>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY rowId")
    fun likedSongsByRowIdAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY likedDate")
    fun likedSongsByCreateDateAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY $RELEASE_DATE_ORDER")
    fun likedSongsByReleaseDateAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY dateModified")
    fun likedSongsByDateModifiedAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY title COLLATE NOCASE ASC")
    fun likedSongsByNameAsc(): Flow<List<Song>>

    @Transaction
    @Query("""
        SELECT * FROM song 
        WHERE liked 
        ORDER BY (
            SELECT LOWER(GROUP_CONCAT(name, ''))
            FROM artist
            WHERE id IN (SELECT artistId FROM song_artist_map WHERE songId = song.id)
            ORDER BY name
        ) COLLATE NOCASE
    """)
    fun likedSongsByArtistAsc(): Flow<List<Song>>

    @RewriteQueriesToDropUnusedColumns
    @Transaction
    @Query("""
        SELECT song.*, (SELECT SUM(playCount.count) 
            FROM playCount 
            WHERE playCount.song = song.id) AS pc 
        FROM song 
        WHERE liked
        ORDER BY pc ASC
    """)
    fun likedSongsByPlayCountAsc(): Flow<List<Song>>

    fun likedSongs(sortType: SongSortType, descending: Boolean) =
        when (sortType) {
            SongSortType.CREATE_DATE -> likedSongsByCreateDateAsc()
            SongSortType.MODIFIED_DATE -> likedSongsByDateModifiedAsc()
            SongSortType.RELEASE_DATE -> likedSongsByReleaseDateAsc()
            SongSortType.NAME -> likedSongsByNameAsc()
            SongSortType.ARTIST -> likedSongsByArtistAsc()
            SongSortType.PLAY_COUNT -> likedSongsByPlayCountAsc()
        }.map { it.reversed(descending) }
    // endregion

    // region downloaded Songs utils
    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 0 AND dateDownload IS NOT NULL AND dateDownload IS NOT 0")
    fun downloadedSongs(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 0 AND dateDownload = 0")
    fun downloadQueuedSongs(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 0 AND dateDownload IS NOT NULL")
    fun downloadedOrQueuedSongs(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 0 AND dateDownload IS NULL AND localPath IS NULL")
    fun downloadRelinkableSongs(): Flow<List<Song>>

    @Query("UPDATE song SET dateDownload = :dateDownload WHERE id = :songId")
    fun updateDownloadStatus(songId: String, dateDownload: LocalDateTime?)

    @Transaction
    @Query("UPDATE song SET dateDownload = :dateDownload, localPath = :localPath WHERE id = :mediaId AND isLocal = 0")
    fun registerDownloadSong(mediaId: String, dateDownload: LocalDateTime, localPath: String)

    @Transaction
    @Query("UPDATE song SET dateDownload = NULL, localPath = NULL WHERE id = :mediaId AND isLocal = 0")
    fun removeDownloadSong(mediaId: String)

    @Transaction
    @Query("UPDATE song SET dateDownload = NULL, localPath = NULL WHERE isLocal = 0")
    fun removeAllDownloadedSongs()
    // endregion

    // region Downloaded Songs Sort
    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 0 AND dateDownload IS NOT NULL ORDER BY dateDownload")
    fun downloadNoLocalSongs(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 0 AND dateDownload IS NOT NULL ORDER BY inLibrary")
    fun downloadSongsByCreateDateAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 0 AND dateDownload IS NOT NULL ORDER BY $RELEASE_DATE_ORDER")
    fun downloadSongsByReleaseDateAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 0 AND dateDownload IS NOT NULL ORDER BY dateModified")
    fun downloadSongsByDateModifiedAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 0 AND dateDownload IS NOT NULL ORDER BY title COLLATE NOCASE ASC")
    fun downloadSongsByNameAsc(): Flow<List<Song>>

    @Transaction
    @Query("""
        SELECT * FROM song
        WHERE isLocal = 0 AND dateDownload IS NOT NULL
        ORDER BY (
            SELECT LOWER(GROUP_CONCAT(name, ''))
            FROM artist
            WHERE id IN (SELECT artistId FROM song_artist_map WHERE songId = song.id)
            ORDER BY name
        ) COLLATE NOCASE
    """)
    fun downloadSongsByArtistAsc(): Flow<List<Song>>

    @RewriteQueriesToDropUnusedColumns
    @Transaction
    @Query("""
        SELECT song.*, (SELECT SUM(playCount.count) 
            FROM playCount 
            WHERE playCount.song = song.id) AS pc 
        FROM song 
        WHERE isLocal = 0 AND dateDownload IS NOT NULL
        ORDER BY pc ASC
    """)
    fun downloadSongsByPlayCountAsc(): Flow<List<Song>>

    fun downloadSongs(sortType: SongSortType, descending: Boolean) =
        when (sortType) {
            SongSortType.CREATE_DATE -> downloadSongsByCreateDateAsc()
            SongSortType.MODIFIED_DATE -> downloadSongsByDateModifiedAsc()
            SongSortType.RELEASE_DATE -> downloadSongsByReleaseDateAsc()
            SongSortType.NAME -> downloadSongsByNameAsc()
            SongSortType.ARTIST -> downloadSongsByArtistAsc()
            SongSortType.PLAY_COUNT -> downloadSongsByPlayCountAsc()
        }.map { it.reversed(descending) }
    // endregion
    // endregion

    // region Inserts
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(song: SongEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(playCountEntity: PlayCountEntity): Long
    // endregion

    // region Updates
    @Update
    fun update(song: SongEntity)

    @Query("UPDATE playCount SET count = count + 1 WHERE song = :songId AND year = :year AND month = :month")
    fun incrementPlayCount(songId: String, year: Int, month: Int)

    /**
     * Increments the play count for the current year and month.
     *
     * Uses synchronous queries so it can run inside a transaction. Collecting a Flow there may wait
     * for the transaction to end.
     */
    fun incrementPlayCount(songId: String) {
        val time = LocalDateTime.now().atOffset(ZoneOffset.UTC)
        // ignored when the month already has a row
        insert(PlayCountEntity(songId, time.year, time.monthValue, 0))
        incrementPlayCount(songId, time.year, time.monthValue)
    }

    @Transaction
    fun toggleInLibrary(songId: String, inLibrary: LocalDateTime?) {
        inLibrary(songId, inLibrary)
        if (inLibrary == null) {
            removeLike(songId)
        }
    }

    @Query("UPDATE song SET inLibrary = :inLibrary WHERE id = :songId")
    fun inLibrary(songId: String, inLibrary: LocalDateTime?)

    @Query("UPDATE song SET liked = 0, likedDate = null WHERE id = :songId")
    fun removeLike(songId: String)

    @Query("""
        UPDATE song
        SET liked = 1,
            likedDate = CASE WHEN liked THEN likedDate ELSE :now END,
            inLibrary = CASE WHEN isLocal THEN inLibrary ELSE COALESCE(inLibrary, :now) END
        WHERE id = :songId
    """)
    fun likeSong(songId: String, now: LocalDateTime)

    @Query("UPDATE song SET inLibrary = null, localPath = null WHERE id = :songId")
    fun disableLocalSong(songId: String)

    @Query("UPDATE song SET liked = :liked, likedDate = :likedDate WHERE id = :songId")
    fun setLike(songId: String, liked: Boolean, likedDate: LocalDateTime?)

    fun updateLocalSongPath(songId: String, inLibrary: LocalDateTime?, localPath: String?) {
        if (localPath != null) {
            _updateLSP(songId, inLibrary, localPath)
        }
    }

    /**
     * DON'T USE THIS DIRECTLY, USE updateLocalSongPath(...) instead!
     */
    @Query("UPDATE song SET inLibrary = :inLibrary, localPath = :localPath, thumbnailUrl = :localPath WHERE id = :songId")
    fun _updateLSP(songId: String, inLibrary: LocalDateTime?, localPath: String)
    // endregion

    // region Deletes
    @Delete
    fun delete(song: SongEntity)

    @Query("DELETE FROM playCount WHERE song = :songId")
    fun deletePlayCounts(songId: String)

    @Transaction
    @Query("DELETE FROM song WHERE isLocal = 1")
    fun nukeLocalSongs()
    // endregion
}
