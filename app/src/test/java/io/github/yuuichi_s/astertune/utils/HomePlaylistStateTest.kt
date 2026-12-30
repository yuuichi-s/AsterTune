/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import android.app.Application
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.pages.PlaylistPage
import io.github.yuuichi_s.astertune.constants.HideOwnPlaylistVideosKey
import io.github.yuuichi_s.astertune.constants.HidePlaylistVideosKey
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.createEmptyTestDatabase
import io.github.yuuichi_s.astertune.db.entities.Playlist
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.insertPlaylistSongs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/** Which playlists on Home are hidden because no row is left once their videos are hidden. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class HomePlaylistStateTest {
    private lateinit var database: MusicDatabase
    private val othersOnly = PlaylistVideoSettings(othersPlaylists = true, ownPlaylists = false)
    private val ownOnly = PlaylistVideoSettings(othersPlaylists = false, ownPlaylists = true)

    private val videosOnly = listOf(testSongItem("v1", "MUSIC_VIDEO_TYPE_OMV"), testSongItem("v2", "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC"))
    private val videosAndSong = videosOnly + testSongItem("s1", "MUSIC_VIDEO_TYPE_ATV")

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
    }

    @After
    fun tearDown() = database.close()

    private suspend fun save(browseId: String, isEditable: Boolean, songs: List<SongItem>): Playlist {
        val entity = PlaylistEntity(
            id = "local$browseId", name = browseId, browseId = browseId, isEditable = isEditable,
            bookmarkedAt = LocalDateTime.now(),
        )
        database.insert(entity)
        database.insertPlaylistSongs(entity.id, songs)
        return database.playlistByBrowseId(browseId).first()!!
    }

    private fun state(id: String, saved: Playlist?, settings: PlaylistVideoSettings, firstPageHasSongs: Map<String, Boolean> = emptyMap()) =
        homePlaylistState(id, saved?.playlist?.isEditable == true, saved, settings, emptyMap(), firstPageHasSongs)

    @Test
    fun savedPlaylistsOfOnlyVideosAreHiddenUnderTheSettingOfTheirOwner() = runBlocking {
        val own = save("PLown", isEditable = true, videosOnly)
        val others = save("PLothers", isEditable = false, videosOnly)

        assertEquals(HomePlaylistState.HIDDEN, state("PLown", own, ownOnly))
        assertEquals(HomePlaylistState.SHOWN, state("PLown", own, othersOnly))
        assertEquals(HomePlaylistState.HIDDEN, state("PLothers", others, othersOnly))
        assertEquals(HomePlaylistState.SHOWN, state("PLothers", others, ownOnly))
        assertEquals(HomePlaylistState.SHOWN, state("PLown", own, PlaylistVideoSettings.None))
    }

    @Test
    fun savedPlaylistsWithASongAreShown() = runBlocking {
        val own = save("PLown", isEditable = true, videosAndSong)
        val others = save("PLothers", isEditable = false, videosAndSong)

        assertEquals(HomePlaylistState.SHOWN, state("PLown", own, PlaylistVideoSettings.All))
        assertEquals(HomePlaylistState.SHOWN, state("PLothers", others, PlaylistVideoSettings.All))
    }

    @Test
    fun unsavedPlaylistsAreShownUntilTheirFirstPageIsChecked() = runBlocking {
        val pages = mapOf(
            "PLvideos" to PlaylistPage(testPlaylistItem("PLvideos"), videosOnly, "more", null),
            "PLsong" to PlaylistPage(testPlaylistItem("PLsong"), videosAndSong, "more", null),
        )
        val checks = PlaylistSongChecks(
            fetchFirstPage = { id -> Result.success(pages.getValue(id)) },
            savedPlaylist = { null },
            playlistSongCounts = PlaylistSongCounts({ Result.failure(IllegalStateException()) }, this),
            scope = this,
        )
        fun state(id: String) = state(id, null, othersOnly, checks.firstPageHasSongs.value)

        assertEquals(HomePlaylistState.UNCHECKED, state("PLvideos"))

        for (id in listOf("PLvideos", "PLsong")) checks.request(id)
        withTimeout(5_000) { checks.firstPageHasSongs.first { it.size == 2 } }
        assertEquals(HomePlaylistState.HIDDEN, state("PLvideos"))
        assertEquals(HomePlaylistState.SHOWN, state("PLsong"))
    }

    @Test
    fun randomPlaybackChecksUnsavedPlaylistsOnlyWhileTheirVideosAreHidden() = runBlocking {
        val pages = mapOf(
            "PLvideos" to PlaylistPage(testPlaylistItem("PLvideos"), videosOnly, "more", null),
            "PLsong" to PlaylistPage(testPlaylistItem("PLsong"), videosAndSong, "more", null),
        )
        val fetched = mutableListOf<String>()
        val checks = PlaylistSongChecks(
            fetchFirstPage = { id ->
                fetched += id
                if (id in pages) Result.success(pages.getValue(id)) else Result.failure(IllegalStateException())
            },
            savedPlaylist = { null },
            playlistSongCounts = PlaylistSongCounts({ Result.failure(IllegalStateException()) }, this),
            scope = this,
        )
        suspend fun shown(id: String, settings: PlaylistVideoSettings) = playlistShownOnHome(
            id, isEditable = false, saved = null, settings,
            fetchedCounts = { emptyMap() },
            firstPageHasSongs = { checks.firstPageHasSongs.value },
            check = { checks.check(id) },
        )

        assertEquals(true, shown("PLvideos", PlaylistVideoSettings.None))
        assertEquals(true, shown("PLvideos", ownOnly))
        assertEquals(emptyList<String>(), fetched)

        assertEquals(false, shown("PLvideos", othersOnly))
        assertEquals(true, shown("PLsong", othersOnly))
        // A playlist that could not be checked is played, as Home shows it.
        assertEquals(true, shown("PLunreachable", othersOnly))
        assertEquals(listOf("PLvideos", "PLsong", "PLunreachable"), fetched)
    }

    @Test
    fun savedPlaylistDecidesTheOwnerWhenYouTubeDoesNotTell() = runBlocking {
        val own = save("PLown", isEditable = true, videosOnly)

        // Items in YouTube Music sections come without the owner.
        assertEquals(HomePlaylistState.HIDDEN, homePlaylistState("PLown", false, own, ownOnly, emptyMap(), emptyMap()))
        assertEquals(HomePlaylistState.SHOWN, homePlaylistState("PLown", false, own, othersOnly, emptyMap(), emptyMap()))
    }

    @Test
    fun unsavedPlaylistMarkedAsYoursIsHiddenUnderTheSettingForYourPlaylists() {
        val firstPageHasSongs = mapOf("PLown" to false)

        assertEquals(HomePlaylistState.HIDDEN, homePlaylistState("PLown", true, null, ownOnly, emptyMap(), firstPageHasSongs))
        assertEquals(HomePlaylistState.SHOWN, homePlaylistState("PLown", true, null, othersOnly, emptyMap(), firstPageHasSongs))
    }

    private fun preferences(settings: PlaylistVideoSettings) = mutablePreferencesOf(
        HidePlaylistVideosKey to settings.othersPlaylists,
        HideOwnPlaylistVideosKey to settings.ownPlaylists,
    )

    @Test
    fun hiddenPlaylistsStayHiddenUntilTheyAreShownAgain() {
        val preferences = preferences(othersOnly)

        preferences.updateHiddenHomePlaylists(
            othersOnly,
            mapOf(
                "PLa" to HomePlaylistState.HIDDEN,
                "PLb" to HomePlaylistState.HIDDEN,
                "PLc" to HomePlaylistState.SHOWN,
                "PLd" to HomePlaylistState.UNCHECKED,
            ),
        )
        assertEquals(setOf("PLa", "PLb"), preferences.hiddenHomePlaylists())

        // "PLb" has left Home.
        preferences.updateHiddenHomePlaylists(othersOnly, mapOf("PLa" to HomePlaylistState.SHOWN))
        assertEquals(setOf("PLb"), preferences.hiddenHomePlaylists())
    }

    @Test
    fun hiddenPlaylistsAreForgottenWhenTheSettingsChange() {
        val preferences = preferences(othersOnly)
        preferences.updateHiddenHomePlaylists(othersOnly, mapOf("PLa" to HomePlaylistState.HIDDEN))

        preferences[HideOwnPlaylistVideosKey] = true
        assertEquals(emptySet<String>(), preferences.hiddenHomePlaylists())

        preferences.updateHiddenHomePlaylists(PlaylistVideoSettings.All, mapOf("PLb" to HomePlaylistState.HIDDEN))
        // States worked out under the old settings do not replace those of the current settings.
        preferences.updateHiddenHomePlaylists(othersOnly, mapOf("PLc" to HomePlaylistState.HIDDEN))
        assertEquals(setOf("PLb"), preferences.hiddenHomePlaylists())
    }
}
