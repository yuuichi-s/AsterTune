/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.constants

import io.github.yuuichi_s.astertune.constants.AndroidAutoTab.ALBUMS
import io.github.yuuichi_s.astertune.constants.AndroidAutoTab.ARTISTS
import io.github.yuuichi_s.astertune.constants.AndroidAutoTab.PLAYLISTS
import io.github.yuuichi_s.astertune.constants.AndroidAutoTab.QUEUES
import io.github.yuuichi_s.astertune.constants.AndroidAutoTab.SONGS
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidAutoTabTest {
    @Test
    fun savedTabsAreShownInTheirSavedOrder() {
        assertEquals(listOf(PLAYLISTS, SONGS), AndroidAutoTab.decode("PS"))
    }

    @Test
    fun selectedTabsAreShownAfterSaving() {
        val selected = listOf(ALBUMS, QUEUES, SONGS)

        assertEquals(selected, AndroidAutoTab.decode(AndroidAutoTab.encode(selected)))
    }

    @Test
    fun defaultTabsAreShownWhenNoTabsAreSaved() {
        assertEquals(AndroidAutoTab.DEFAULT, AndroidAutoTab.decode(null))
    }

    @Test
    fun onlyTheFirstFourOfFiveSavedTabsAreShown() {
        assertEquals(listOf(SONGS, QUEUES, ARTISTS, ALBUMS), AndroidAutoTab.decode("SQALP"))
    }

    @Test
    fun unknownTabsAreSkipped() {
        assertEquals(listOf(SONGS, QUEUES), AndroidAutoTab.decode("SXQ"))
    }

    @Test
    fun defaultTabsAreShownWhenNoSavedTabIsKnown() {
        assertEquals(AndroidAutoTab.DEFAULT, AndroidAutoTab.decode("XYZ"))
    }
}
