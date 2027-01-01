package com.zionhuang.innertube

import com.zionhuang.innertube.models.response.BrowseResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading the songs and song count from playlist responses, and rejecting unreadable ones. */
class PlaylistResponseTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val responses: JsonObject = javaClass.classLoader!!.getResourceAsStream("playlist_responses.json")!!
        .bufferedReader().use { it.readText() }
        .let { json.parseToJsonElement(it).jsonObject }

    private fun response(name: String): BrowseResponse =
        json.decodeFromJsonElement(BrowseResponse.serializer(), responses[name]!!)

    @Test
    fun emptyPlaylistHasNoSongs() {
        val page = YouTube.parsePlaylistPage("PLempty", response("emptyPlaylist"))

        assertTrue(page.songs.isEmpty())
        assertNull(page.songsContinuation)
    }

    @Test
    fun playlistSongsAndContinuationAreRead() {
        val page = YouTube.parsePlaylistPage("PLsongs", response("playlistWithSongs"))

        assertEquals(listOf("v1"), page.songs.map { it.id })
        assertEquals("next-songs", page.songsContinuation)
    }

    @Test
    fun songCountInTheHeaderIsReadInsteadOfTheViewCount() {
        fun songCount(name: String) = YouTube.parsePlaylistPage("PL", response(name)).playlist.songCount

        assertEquals(3062, songCount("headerWithViewCount"))
        assertEquals(54, songCount("headerWithoutViewCount"))
    }

    @Test
    fun playlistWithoutSongListIsAnError() {
        assertTrue(runCatching { YouTube.parsePlaylistPage("PLbroken", response("noSongList")) }.isFailure)
    }

    @Test
    fun appendedContinuationIsRead() {
        val page = YouTube.parsePlaylistContinuationPage(response("appendContinuation"))

        assertEquals(listOf("v2"), page.songs.map { it.id })
        assertEquals("more-songs", page.continuation)
    }

    @Test
    fun shelfContinuationIsRead() {
        val page = YouTube.parsePlaylistContinuationPage(response("shelfContinuation"))

        assertEquals(listOf("v3"), page.songs.map { it.id })
        assertEquals("shelf-more", page.continuation)
    }

    @Test
    fun greyedOutItemsAreMarkedUnplayable() {
        val page = YouTube.parsePlaylistContinuationPage(response("unplayableItems"))

        assertEquals(listOf("v4" to false, "v5" to true), page.songs.map { it.id to it.isUnplayable })
    }

    @Test
    fun unknownContinuationIsAnError() {
        assertTrue(runCatching { YouTube.parsePlaylistContinuationPage(response("unknownContinuation")) }.isFailure)
    }
}
