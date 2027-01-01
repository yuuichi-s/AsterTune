package io.github.yuuichi_s.astertune.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.Embedded
import androidx.room.Ignore
import androidx.room.Junction
import androidx.room.Relation

@Immutable
data class Album(
    @Embedded
    val album: AlbumEntity,
    val downloadCount: Int,
    @Relation(
        entity = ArtistEntity::class,
        entityColumn = "id",
        parentColumn = "id",
        associateBy = Junction(
            value = AlbumArtistMap::class,
            parentColumn = "albumId",
            entityColumn = "artistId"
        )
    )
    private val unorderedArtists: List<ArtistEntity>,
    @Relation(entityColumn = "albumId", parentColumn = "id")
    private val artistMaps: List<AlbumArtistMap>,
) : LocalItem() {
    @Ignore
    constructor(
        album: AlbumEntity,
        downloadCount: Int,
        artists: List<ArtistEntity>,
    ) : this(album, downloadCount, artists, emptyList())

    @Ignore
    val artists: List<ArtistEntity> = unorderedArtists.inAlbumOrder(artistMaps)

    override val id: String
        get() = album.id
    override val title: String
        get() = album.title
    override val thumbnailUrl: String?
        get() = album.thumbnailUrl
}
