package io.github.yuuichi_s.astertune.db.daos

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.zionhuang.innertube.models.AlbumItem
import io.github.yuuichi_s.astertune.constants.AlbumFilter
import io.github.yuuichi_s.astertune.constants.AlbumSortType
import io.github.yuuichi_s.astertune.db.LocalAlbumSong
import io.github.yuuichi_s.astertune.db.entities.Album
import io.github.yuuichi_s.astertune.db.entities.AlbumArtistMap
import io.github.yuuichi_s.astertune.db.entities.AlbumEntity
import io.github.yuuichi_s.astertune.db.entities.AlbumThumbnail
import io.github.yuuichi_s.astertune.db.entities.AlbumWithSongs
import io.github.yuuichi_s.astertune.db.entities.AlbumWithYear
import io.github.yuuichi_s.astertune.db.entities.ArtistEntity
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.entities.SongAlbumMap
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import io.github.yuuichi_s.astertune.db.splitLocalAlbum
import io.github.yuuichi_s.astertune.extensions.reversed
import io.github.yuuichi_s.astertune.tagedit.TagValues
import io.github.yuuichi_s.astertune.utils.IMAGE_DEBUG_NEWEST_ARTIST_ALBUM_QUERY
import io.github.yuuichi_s.astertune.utils.sortLocalAlbumSongs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.time.LocalDateTime
import java.time.ZoneOffset

/*
 * Logic related to albums entities and their mapping
 */

@Dao
interface AlbumsDao : ArtistsDao {

    // region Gets
    @Transaction
    @Query("""
        SELECT album.*, count(song.dateDownload) downloadCount
        FROM album
            LEFT JOIN song ON song.albumId = album.id
        WHERE album.id = :id
        GROUP BY album.id
    """)
    fun album(id: String): Flow<Album?>

    @Transaction
    @Query("""
        SELECT album.*, count(song.dateDownload) downloadCount
        FROM album
            LEFT JOIN song ON song.albumId = album.id
        WHERE album.isLocal = 1
            AND album.id IN (:ids)
        GROUP BY album.id
    """)
    fun localAlbumsByIds(ids: List<String>): Flow<List<Album>>

    @Query("SELECT * FROM album WHERE id = :id")
    fun albumById(id: String): AlbumEntity?

    @Transaction
    @Query("""
        SELECT album.*, count(song.dateDownload) downloadCount
        FROM album
            LEFT JOIN song ON song.albumId = album.id
        WHERE album.title LIKE '%' || :query || '%' 
            AND (song.inLibrary IS NOT NULL OR song.dateDownload IS NOT NULL)
            AND (album.isLocal = 1 OR album.playlistId IS NOT NULL)
        GROUP BY album.id
        LIMIT :previewSize
    """)
    fun searchAlbums(query: String, previewSize: Int = Int.MAX_VALUE): Flow<List<Album>>

    @Transaction
    @Query("""
        SELECT *
        FROM album
        WHERE album.isLocal = 1 
            AND album.title LIKE '%' || :query || '%'
        LIMIT :previewSize
    """)
    fun localAlbumsByNameFuzzy(query: String, previewSize: Int = Int.MAX_VALUE): List<AlbumEntity>

    /**
     * All local albums in insertion order, so callers that merge duplicates can pick the oldest
     * row of a group without another sort.
     */
    @Query("SELECT * FROM album WHERE album.isLocal = 1 ORDER BY album.rowId ASC")
    fun allLocalAlbums(): List<AlbumEntity>

    /**
     * Relink songs of [oldId] to [newId]. Rows whose song is already linked to [newId] would
     * violate the (songId, albumId) primary key, so they are left behind for [deleteSongAlbumMap]
     * to remove.
     */
    @Transaction
    @Query("UPDATE OR IGNORE song_album_map SET albumId = :newId WHERE albumId = :oldId")
    fun updateSongAlbumMap(oldId: String, newId: String)

    /**
     * Relinks song.albumId of local songs pointing to [oldId] to [newId], mirroring
     * [updateSongAlbumMap] for the denormalized column read by stats, home, and library search queries.
     */
    @Query("UPDATE song SET albumId = :newId WHERE isLocal = 1 AND albumId = :oldId")
    fun updateSongAlbumId(oldId: String, newId: String)

    /**
     * Corrects song.albumId for local songs whose single song_album_map entry points to a
     * different local album row, restoring them to stats, home, and library search queries that
     * join on song.albumId.
     */
    @Query("""
        UPDATE song
        SET albumId = (
            SELECT song_album_map.albumId
            FROM song_album_map
            WHERE song_album_map.songId = song.id
        )
        WHERE song.isLocal = 1
            AND (SELECT COUNT(*) FROM song_album_map WHERE song_album_map.songId = song.id) = 1
            AND EXISTS (
                SELECT 1
                FROM song_album_map
                    JOIN album ON album.id = song_album_map.albumId
                WHERE song_album_map.songId = song.id
                    AND album.isLocal = 1
                    AND song.albumId IS NOT song_album_map.albumId
            )
    """)
    fun fixLocalSongAlbumIdMismatches()

    @Query("UPDATE song SET albumName = :name WHERE isLocal = 1 AND albumId = :albumId")
    fun updateLocalSongAlbumName(albumId: String, name: String)

    /** Includes songs outside the library. */
    @Query("SELECT songId FROM song_album_map WHERE albumId = :albumId")
    fun albumSongIds(albumId: String): List<String>

    @Query("DELETE FROM song_album_map WHERE albumId = :albumId")
    fun deleteSongAlbumMap(albumId: String)

    /** Finds the album in [albums] named [title], ignoring case. */
    fun findLocalAlbum(albums: List<AlbumEntity>, title: String): AlbumEntity? {
        val key = TagValues.localNameKey(title)
        return albums.firstOrNull { TagValues.localNameKey(it.title) == key }
    }

    fun moveLocalAlbumSongs(fromId: String, toId: String) {
        updateSongAlbumMap(fromId, toId)
        updateSongAlbumId(fromId, toId)
        deleteSongAlbumMap(fromId)
    }

    /** Saves [target] with the songs and the earliest bookmark of [merged], and deletes [merged]. */
    @Transaction
    fun mergeLocalAlbums(target: AlbumEntity, merged: List<AlbumEntity>) {
        merged.forEach {
            moveLocalAlbumSongs(it.id, target.id)
            delete(it)
        }
        update(target.copy(bookmarkedAt = (merged + target).mapNotNull { it.bookmarkedAt }.minOrNull()))
    }

    /** Songs of all local albums, including songs outside the library. */
    @Query("""
        SELECT song_album_map.songId, song_album_map.albumId, song.localPath, song.discNumber, song.trackNumber,
            song.inLibrary, GROUP_CONCAT(song_artist_map.artistId) AS artistIds
        FROM song_album_map
            INNER JOIN album ON album.id = song_album_map.albumId
            INNER JOIN song ON song.id = song_album_map.songId
            LEFT JOIN song_artist_map ON song_artist_map.songId = song.id
        WHERE album.isLocal = 1
        GROUP BY song_album_map.songId, song_album_map.albumId
        ORDER BY song_album_map.songId
    """)
    fun localAlbumSongs(): List<LocalAlbumSong>

    @Query("UPDATE OR IGNORE song_album_map SET albumId = :toId WHERE songId = :songId AND albumId = :fromId")
    fun updateSongAlbumMap(songId: String, fromId: String, toId: String)

    @Query("DELETE FROM song_album_map WHERE songId = :songId AND albumId = :albumId")
    fun deleteSongAlbumMap(songId: String, albumId: String)

    @Query("UPDATE song SET albumId = :albumId, albumName = :albumName WHERE isLocal = 1 AND id = :songId")
    fun updateLocalSongAlbum(songId: String, albumId: String, albumName: String)

    /**
     * Deletes those of [albums] without songs, including bookmarked ones, if another has songs.
     *
     * Keeps albums in [origins]. Returns the deleted albums.
     */
    fun deleteEmptySameNameAlbums(
        albums: List<AlbumEntity>,
        songs: List<LocalAlbumSong>,
        origins: Map<String, AlbumEntity>,
    ): List<AlbumEntity> {
        if (songs.isEmpty()) return emptyList()
        val usedIds = songs.mapTo(HashSet()) { it.albumId } + origins.values.map { it.id }
        return albums.filter { it.id !in usedIds }.onEach(::delete)
    }

    /**
     * Regroups the [songs] of [albums], which all have the same name, by [splitLocalAlbum].
     *
     * If they are one album, the first of [albums] with songs remains.
     *
     * @param origins Albums by song ID. The group with the most songs of an album takes its ID, and
     *     every group with any of its songs takes its bookmark.
     * @return IDs of the songs that moved to another album
     */
    @Transaction
    fun regroupSameNameAlbums(
        albums: List<AlbumEntity>,
        songs: List<LocalAlbumSong>,
        origins: Map<String, AlbumEntity>,
    ): List<String> {
        val groups = splitLocalAlbum(songs)
        if (groups.size <= 1) {
            val albumIds = songs.mapTo(HashSet()) { it.albumId }
            val target = albums.firstOrNull { it.id in albumIds } ?: albums.first()
            if (albums.size > 1) mergeLocalAlbums(target, albums - target)
            return songs.filter { it.albumId != target.id }.map { it.songId }
        }

        val albumsById = albums.associateBy { it.id }
        val originIds = origins.values.mapTo(HashSet()) { it.id }
        val targets = HashMap<List<LocalAlbumSong>, AlbumEntity>()
        val usedIds = HashSet<String>()
        groups
            .flatMap { group ->
                group.mapNotNull { origins[it.songId] }.groupBy { it.id }.values.map { Triple(group, it.first(), it.size) }
            }
            .sortedWith(
                compareByDescending<Triple<List<LocalAlbumSong>, AlbumEntity, Int>> { it.third }
                    .thenBy { it.second.id }
                    .thenBy { it.first.first().songId }
            )
            .forEach { (group, origin, _) ->
                if (group in targets || origin.id in usedIds) return@forEach
                // A rename may have deleted the album or left it under its old name.
                targets[group] = albumsById[origin.id]
                    ?: origin.takeIf { insert(it) != -1L }
                    ?: return@forEach
                usedIds += origin.id
            }

        groups.forEach { group ->
            val current = albumsById.getValue(group.first().albumId)
            val target = targets[group]
                ?: (listOf(current) + albums).firstOrNull { it.id !in originIds && it.id !in usedIds }
                ?: AlbumEntity(
                    id = AlbumEntity.generateAlbumId(),
                    title = current.title,
                    songCount = 0,
                    duration = 0,
                    isLocal = true,
                ).also { insert(it) }
            usedIds += target.id
            val sources = group.mapNotNull { origins[it.songId] } + listOfNotNull(target.takeIf { it.id !in originIds })
            val bookmarkedAt = sources.mapNotNull { it.bookmarkedAt }.minOrNull()
            if (bookmarkedAt != target.bookmarkedAt) update(target.copy(bookmarkedAt = bookmarkedAt))
            group.filter { it.albumId != target.id }.forEach {
                updateSongAlbumMap(it.songId, it.albumId, target.id)
                deleteSongAlbumMap(it.songId, it.albumId)
                updateLocalSongAlbum(it.songId, target.id, target.title)
            }
            targets[group] = target
        }
        albums.filter { it.id !in usedIds && (it.id in originIds || it.bookmarkedAt == null) }.forEach(::delete)
        return targets.flatMap { (group, target) -> group.filter { it.albumId != target.id }.map { it.songId } }
    }

    /** Refreshes local album metadata using songs in the library. */
    @Transaction
    fun refreshLocalAlbums() {
        recountLocalAlbums()
        deleteLocalAlbumArtistMaps()
        insertLocalAlbumArtistMaps()
        updateLocalAlbumThumbnails()
    }

    @Query("DELETE FROM album_artist_map WHERE albumId IN (SELECT id FROM album WHERE isLocal = 1)")
    fun deleteLocalAlbumArtistMaps()

    /**
     * Links each local album to the artists of its library songs, using each artist's smallest
     * position on those songs as the mapping's order.
     */
    @Query("""
        INSERT OR IGNORE INTO album_artist_map (albumId, artistId, `order`)
        SELECT song_album_map.albumId, song_artist_map.artistId, MIN(song_artist_map.position)
        FROM song_album_map
            INNER JOIN album ON song_album_map.albumId = album.id
            INNER JOIN song ON song_album_map.songId = song.id
            INNER JOIN song_artist_map ON song_artist_map.songId = song.id
        WHERE album.isLocal = 1
            AND song.inLibrary IS NOT NULL
        GROUP BY song_album_map.albumId, song_artist_map.artistId
    """)
    fun insertLocalAlbumArtistMaps()

    /**
     * Recalculates each local album's song count, duration, and year from its library songs.
     *
     * Replaces the running totals maintained during song insertion and scanning.
     * Uses the latest available song year, or null if no song has a year.
     */
    @Query("""
        UPDATE album
        SET songCount = (
                SELECT COUNT(*)
                FROM song_album_map
                    INNER JOIN song ON song_album_map.songId = song.id
                WHERE song_album_map.albumId = album.id
                    AND song.inLibrary IS NOT NULL
            ),
            duration = (
                SELECT COALESCE(SUM(song.duration), 0)
                FROM song_album_map
                    INNER JOIN song ON song_album_map.songId = song.id
                WHERE song_album_map.albumId = album.id
                    AND song.inLibrary IS NOT NULL
            ),
            year = (
                SELECT MAX(song.year)
                FROM song_album_map
                    INNER JOIN song ON song_album_map.songId = song.id
                WHERE song_album_map.albumId = album.id
                    AND song.inLibrary IS NOT NULL
            )
        WHERE album.isLocal = 1
    """)
    fun recountLocalAlbums()

    /**
     * Point each local album's artwork at a file that is still a library song of the album:
     * non-local artwork and artwork whose file is such a song are kept, otherwise a library song
     * of the album is used, or none when the album has no library song.
     */
    @Query("""
        UPDATE album
        SET thumbnailUrl = COALESCE(
                CASE WHEN album.thumbnailUrl NOT LIKE '/%' THEN album.thumbnailUrl END,
                (SELECT s.localPath 
                 FROM song_album_map m
                    INNER JOIN song s ON s.id = m.songId
                 WHERE m.albumId = album.id
                    AND s.localPath = album.thumbnailUrl
                    AND s.inLibrary IS NOT NULL
                 LIMIT 1),
                (SELECT MIN(s.localPath) 
                 FROM song_album_map m 
                    INNER JOIN song s ON s.id = m.songId
                 WHERE m.albumId = album.id 
                    AND s.inLibrary IS NOT NULL 
                    AND s.localPath IS NOT NULL)
            )
        WHERE album.isLocal = 1
    """)
    fun updateLocalAlbumThumbnails()

    /** Local albums with no artwork or whose artwork file is not a library song of the album. */
    @Query("""
        SELECT album.id
        FROM album
        WHERE album.isLocal = 1
            AND (album.thumbnailUrl IS NULL OR album.thumbnailUrl LIKE '/%')
            AND NOT EXISTS (
                SELECT 1
                FROM song_album_map m
                    INNER JOIN song s ON s.id = m.songId
                WHERE m.albumId = album.id
                    AND s.localPath = album.thumbnailUrl
                    AND s.inLibrary IS NOT NULL
            )
    """)
    fun localAlbumIdsWithoutOwnArtwork(): List<String>

    /** File paths of the album's library songs in path order. */
    @Query("""
        SELECT s.localPath
        FROM song_album_map m
            INNER JOIN song s ON s.id = m.songId
        WHERE m.albumId = :albumId
            AND s.inLibrary IS NOT NULL
            AND s.localPath IS NOT NULL
        ORDER BY s.localPath
    """)
    fun localAlbumSongPaths(albumId: String): List<String>

    @Query("UPDATE album SET thumbnailUrl = :thumbnailUrl WHERE id = :albumId")
    fun updateAlbumThumbnail(albumId: String, thumbnailUrl: String)

    /**
     * The album identified by [albumId] and its songs in album order.
     *
     * Omits local songs that are not in the library. Filtering uses each song's own isLocal and
     * inLibrary rather than the album's isLocal, even when their classifications differ.
     *
     * Songs come from [albumSongs] because the relation's junction view does not guarantee their
     * order after a join.
     */
    fun albumWithSongs(albumId: String): Flow<AlbumWithSongs?> =
        combine(album(albumId), albumSongs(albumId)) { album, songs ->
            album?.let {
                AlbumWithSongs(
                    album = it.album,
                    artists = it.artists,
                    songs = songs,
                    downloadCount = it.downloadCount,
                )
            }
        }

    /** Observes the album's songs in local metadata order or the stored online album order. */
    fun albumSongs(albumId: String): Flow<List<Song>> = albumSongRows(albumId).map { rows ->
        val songs = rows.map(AlbumSongRow::song)
        if (rows.firstOrNull()?.albumIsLocal == true) {
            sortLocalAlbumSongs(songs)
        } else {
            songs
        }
    }

    @Transaction
    @Query("""
        SELECT song.*, album.isLocal AS albumIsLocal
        FROM song
            INNER JOIN song_album_map ON song.id = song_album_map.songId
            INNER JOIN album ON song_album_map.albumId = album.id
        WHERE song_album_map.albumId = :albumId
            AND (song.isLocal = 0 OR song.inLibrary IS NOT NULL)
        ORDER BY song_album_map.`index`
    """)
    fun albumSongRows(albumId: String): Flow<List<AlbumSongRow>>

    @Transaction
    @Query("""
        SELECT album.*, count(song.dateDownload) downloadCount
        FROM album
            INNER JOIN song ON album.id = song.albumId
            INNER JOIN event ON song.id = event.songId
        WHERE event.timestamp > :fromTimeStamp
            AND (album.isLocal = 1 OR album.playlistId IS NOT NULL)
        GROUP BY album.id
        ORDER BY SUM(event.playTime) DESC
        LIMIT :limit OFFSET :offset;
    """)
    fun mostPlayedAlbums(fromTimeStamp: Long, limit: Int = 6, offset: Int = 0): Flow<List<Album>>

    @Transaction
    @Query("""
        SELECT album.*, count(song.dateDownload) downloadCount
        FROM album_artist_map 
            INNER JOIN album ON album_artist_map.albumId = album.id
            INNER JOIN song ON album_artist_map.albumId = song.albumId
        WHERE artistId = :artistId
        GROUP BY album.id
        LIMIT :previewSize
    """)
    fun artistAlbumsPreview(artistId: String, previewSize: Int = 6): Flow<List<Album>>

    @Transaction
    @Query("""
        SELECT album.*, count(song.dateDownload) downloadCount
        FROM album_artist_map
            INNER JOIN album ON album_artist_map.albumId = album.id
            INNER JOIN song ON album_artist_map.albumId = song.albumId
        WHERE artistId = :artistId
        GROUP BY album.id
    """)
    fun artistAlbums(artistId: String): Flow<List<Album>>

    /**
     * Albums linked to the artist's library songs through the song-album map.
     *
     * Sorted by year descending, with unknown years last, then by title with NOCASE collation.
     * An album without its own year takes the newest year of the artist's library songs linked
     * to it through either the song's albumId or the song-album map.
     */
    @Transaction
    @Query("""
        WITH artist_library_songs AS (
            SELECT s.id, s.albumId, s.year
            FROM song_artist_map sam
                INNER JOIN song s ON sam.songId = s.id
            WHERE sam.artistId = :artistId
                AND s.inLibrary IS NOT NULL
        ), album_years AS (
            SELECT albumId, MAX(year) AS year
            FROM (
                SELECT albumId, year
                FROM artist_library_songs
                WHERE albumId IS NOT NULL

                UNION ALL

                SELECT m.albumId, s.year
                FROM artist_library_songs s
                    INNER JOIN song_album_map m ON m.songId = s.id
            )
            GROUP BY albumId
        )
        SELECT album.*, count(song.dateDownload) downloadCount,
               COALESCE(album.year, album_years.year) AS sortYear
        FROM song_artist_map
            INNER JOIN song ON song_artist_map.songId = song.id
            INNER JOIN song_album_map ON song_album_map.songId = song.id
            INNER JOIN album ON song_album_map.albumId = album.id
            LEFT JOIN album_years ON album_years.albumId = album.id
        WHERE song_artist_map.artistId = :artistId
            AND song.inLibrary IS NOT NULL
        GROUP BY album.id
        ORDER BY sortYear IS NULL, sortYear DESC, album.title COLLATE NOCASE ASC
    """)
    fun artistSongAlbums(artistId: String): Flow<List<AlbumWithYear>>

    /**
     * Artwork for each album of [artistSongAlbums] that can still be shown: non-local artwork as is,
     * a local album's artwork while its file is a library song of the album, otherwise a library
     * song of the album.
     */
    @Query("""
        SELECT album.id AS albumId,
               COALESCE(
                   CASE WHEN album.thumbnailUrl NOT LIKE '/%' THEN album.thumbnailUrl END,
                   (SELECT s.localPath 
                    FROM song_album_map m
                    INNER JOIN song s ON s.id = m.songId
                    WHERE m.albumId = album.id
                        AND s.localPath = album.thumbnailUrl
                        AND s.inLibrary IS NOT NULL
                    LIMIT 1),
                   (SELECT MIN(s.localPath) 
                    FROM song_album_map m 
                    INNER JOIN song s ON s.id = m.songId
                    WHERE m.albumId = album.id 
                        AND s.inLibrary IS NOT NULL 
                        AND s.localPath IS NOT NULL)
               ) AS thumbnailUrl
        FROM album
        WHERE album.id IN (
            SELECT song_album_map.albumId
            FROM song_artist_map
                INNER JOIN song ON song_artist_map.songId = song.id
                INNER JOIN song_album_map ON song_album_map.songId = song.id
            WHERE song_artist_map.artistId = :artistId
                AND song.inLibrary IS NOT NULL
        )
    """)
    fun artistAlbumThumbnails(artistId: String): Flow<List<AlbumThumbnail>>

    /** IMAGE_DEBUG: the header artwork of the newest album, chosen in one query. */
    @Query(IMAGE_DEBUG_NEWEST_ARTIST_ALBUM_QUERY)
    suspend fun debugNewestArtistAlbumThumbnail(artistId: String): AlbumThumbnail?

    @Transaction
    @RawQuery(
        observedEntities = [AlbumEntity::class, SongAlbumMap::class, SongEntity::class, AlbumArtistMap::class, ArtistEntity::class]
    )
    fun _getAlbum(query: SupportSQLiteQuery): Flow<List<Album>>

    fun albums(filter: AlbumFilter, sortType: AlbumSortType, descending: Boolean, localOnly: Boolean? = null): Flow<List<Album>> {
        val orderBy = when (sortType) {
            AlbumSortType.CREATE_DATE -> "album.rowId ASC"
            AlbumSortType.NAME -> "album.title COLLATE NOCASE ASC"
            AlbumSortType.ARTIST -> """(
                                        SELECT LOWER(artist.name)
                                        FROM album_artist_map
                                            JOIN artist ON artist.id = album_artist_map.artistId
                                        WHERE album_artist_map.albumId = album.id
                                        ORDER BY album_artist_map.`order`
                                        LIMIT 1
                                    ) COLLATE NOCASE ASC"""
            AlbumSortType.YEAR -> "album.year ASC"
            AlbumSortType.SONG_COUNT -> "album.songCount ASC"
            AlbumSortType.LENGTH -> "album.duration ASC"
        }

        val where = when (filter) {
            AlbumFilter.DOWNLOADED -> "song.dateDownload IS NOT NULL"
            AlbumFilter.LIBRARY -> "song.inLibrary IS NOT NULL"
            AlbumFilter.LIKED -> "album.bookmarkedAt IS NOT NULL"
        } + if (localOnly == null) {
            ""
        } else if (localOnly) {
            " AND album.isLocal = 1"
        } else {
            " AND album.isLocal = 0"
        }

        val query = SimpleSQLiteQuery("""
            SELECT album.*, count(song.dateDownload) downloadCount
            FROM album
                LEFT JOIN song_album_map ON album.id = song_album_map.albumId
                LEFT JOIN song ON song.id = song_album_map.songId
            WHERE $where
            GROUP BY album.id
            ORDER BY $orderBy
        """)

        return _getAlbum(query).map { it.reversed(descending) }
    }

    fun albumsInLibraryAsc() = albums(AlbumFilter.LIBRARY, AlbumSortType.CREATE_DATE, false)
    fun albumsLikedAsc() = albums(AlbumFilter.LIKED, AlbumSortType.CREATE_DATE, false)

    /** Finds the oldest local album named exactly [name]. */
    @Query("SELECT * FROM album WHERE title = :name AND isLocal = 1 ORDER BY rowId ASC LIMIT 1")
    fun localAlbumByName(name: String): AlbumEntity?

    @Query("""
        SELECT song.*
        FROM song_album_map
            INNER JOIN song ON song.id = song_album_map.songId
        WHERE song_album_map.albumId = :albumId
            AND song.isLocal = 0
            AND song.albumId != :albumId
            AND song.albumId NOT GLOB 'LG*'
            AND song.albumName IS NOT NULL
        ORDER BY song_album_map.`index`
    """)
    fun songsWithOtherAlbumId(albumId: String): List<SongEntity>

    @Transaction
    @Query(
        """
        SELECT song.*
        FROM (
            SELECT songId,
                   SUM(CASE WHEN timestamp < (:now - 86400000 * 30) THEN playTime ELSE 0 END) AS oldPlayTime,
                   SUM(CASE WHEN timestamp >= (:now - 86400000 * 30) THEN playTime ELSE 0 END) AS recentPlayTime
            FROM event
            GROUP BY songId
        ) AS totals
        JOIN song ON song.id = totals.songId
        WHERE totals.oldPlayTime > 0 AND totals.recentPlayTime < 0.2 * totals.oldPlayTime
        ORDER BY totals.oldPlayTime DESC
        LIMIT 100
    """
    )

    // Event timestamps encode local wall time as UTC.
    fun forgottenFavorites(now: Long = LocalDateTime.now().toInstant(ZoneOffset.UTC).toEpochMilli()): Flow<List<Song>>
    @Transaction
    @Query(
        """
        SELECT song.*
        FROM event
                 INNER JOIN
             song ON event.songId = song.id
        WHERE event.timestamp > (:now - 86400000 * 7 * 2)
        GROUP BY song.albumId
        HAVING song.albumId IS NOT NULL
        ORDER BY sum(event.playTime) DESC
        LIMIT :limit
        OFFSET :offset
        """,
    )

    fun recommendedAlbum(
        now: Long = System.currentTimeMillis(),
        limit: Int = 5,
        offset: Int = 0,
    ): Flow<List<Song>>
    // endregion

    // region Inserts
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(album: AlbumEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(map: SongAlbumMap)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(map: AlbumArtistMap)

    @Transaction
    fun insert(albumItem: AlbumItem) {
        if (insert(AlbumEntity(
                id = albumItem.browseId,
                playlistId = albumItem.playlistId,
                title = albumItem.title,
                year = albumItem.year,
                thumbnailUrl = albumItem.thumbnail,
                songCount = 0,
                duration = 0
            )) == -1L
        ) return
        albumItem.artists
            ?.map { artist ->
                ArtistEntity(
                    id = artist.id ?: artistByName(artist.name)?.id ?: ArtistEntity.generateArtistId(),
                    name = artist.name
                )
            }
            ?.onEach(::insert)
            ?.mapIndexed { index, artist ->
                AlbumArtistMap(
                    albumId = albumItem.browseId,
                    artistId = artist.id,
                    order = index
                )
            }
            ?.forEach(::insert)
    }

    /**
     * Saves [albumItem] as liked.
     *
     * Clears the song count of an album without its YouTube information, so that the library and
     * stats screens fetch it.
     */
    @Transaction
    fun saveLikedAlbum(albumItem: AlbumItem) {
        insert(albumItem)
        val album = albumById(albumItem.browseId) ?: return
        val likedAlbum = album.copy(
            songCount = if (album.isFetched) album.songCount else 0,
            bookmarkedAt = album.bookmarkedAt ?: LocalDateTime.now(),
        )
        if (likedAlbum != album) update(likedAlbum)
    }
    // endregion

    // region Updates
    @Update
    fun update(album: AlbumEntity)

    @Upsert
    fun upsert(album: AlbumEntity)

    @Upsert
    fun upsert(map: SongAlbumMap)

    /**
     * Set artistId
     */
    @Transaction
    @Query("UPDATE OR IGNORE album_artist_map SET artistId = :newId WHERE artistId = :oldId")
    fun updateAlbumArtistMap(oldId: String, newId: String)

    @Query("DELETE FROM album_artist_map WHERE artistId = :artistId")
    fun deleteAlbumArtistMap(artistId: String)

    @Transaction
    @Query("DELETE FROM song_artist_map WHERE songId = :songID")
    fun unlinkSongArtists(songID: String)

    @Transaction
    @Query("DELETE FROM song_album_map WHERE songId = :songID")
    fun unlinkSongAlbums(songID: String)

    @Transaction
    @Query("DELETE FROM song_genre_map WHERE songId = :songID")
    fun unlinkSongGenres(songID: String)
    // endregion

    // region Deletes
    @Delete
    fun delete(album: AlbumEntity)

    @Query("""
        DELETE FROM album
        WHERE isLocal = 1
            AND bookmarkedAt IS NULL
            AND id IS NOT :keepAlbumId
            AND NOT EXISTS (SELECT 1 FROM song_album_map WHERE song_album_map.albumId = album.id)
    """)
    fun deleteUnbookmarkedLocalAlbumsWithoutSongs(keepAlbumId: String? = null)

    @Transaction
    @Query("DELETE FROM album WHERE isLocal = 1")
    fun nukeLocalAlbums()
    // endregion
}

data class AlbumSongRow(
    @Embedded val song: Song,
    val albumIsLocal: Boolean,
)
