package io.github.yuuichi_s.astertune.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Ignore
import androidx.room.Junction
import androidx.room.Relation

@Immutable
data class Song(
    @Embedded val song: SongEntity,
    @Relation(
        entity = ArtistEntity::class,
        entityColumn = "id",
        parentColumn = "id",
        associateBy = Junction(
            value = SortedSongArtistMap::class,
            parentColumn = "songId",
            entityColumn = "artistId"
        )
    )
    private val unorderedArtists: List<ArtistEntity>,
    @Relation(
        entity = AlbumEntity::class,
        entityColumn = "id",
        parentColumn = "id",
        associateBy = Junction(
            value = SongAlbumMap::class,
            parentColumn = "songId",
            entityColumn = "albumId"
        )
    )
    val album: AlbumEntity?,
    @Relation(
        entity = GenreEntity::class,
        entityColumn = "id",
        parentColumn = "id",
        associateBy = Junction(
            value = SongGenreMap::class,
            parentColumn = "songId",
            entityColumn = "genreId"
        )
    )
    private val unorderedGenres: List<GenreEntity>?,

    @Relation(
        entity = PlayCountEntity::class,
        entityColumn = "song",
        parentColumn = "id",
    )
    val playCount: List<PlayCountEntity>?,
    @Relation(entityColumn = "songId", parentColumn = "id")
    private val artistMaps: List<SongArtistMap>,
    @Relation(entityColumn = "songId", parentColumn = "id")
    private val genreMaps: List<SongGenreMap>,
) : LocalItem() {
    @Ignore
    constructor(
        song: SongEntity,
        artists: List<ArtistEntity>,
        album: AlbumEntity? = null,
        genre: List<GenreEntity>? = null,
        playCount: List<PlayCountEntity>? = null,
    ) : this(song, artists, album, genre, playCount, emptyList(), emptyList())

    @Ignore
    val artists: List<ArtistEntity> = artistMaps.associate { it.artistId to it.position }
        .let { positions -> unorderedArtists.sortedBy { positions[it.id] } }

    @Ignore
    val genre: List<GenreEntity>? = genreMaps.associate { it.genreId to it.index }
        .let { positions -> unorderedGenres?.sortedBy { positions[it.id] } }

    override val id: String
        get() = song.id
    override val title: String
        get() = song.title
    override val thumbnailUrl: String?
        get() = song.thumbnailUrl
}

data class QueueSong(
    @Embedded val song: Song,
    @ColumnInfo(name = "shuffledIndex") val shuffledIndex: Int
)