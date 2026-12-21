/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.constants

import androidx.annotation.StringRes
import io.github.yuuichi_s.astertune.R

/** Tabs that Android Auto can show at the top of the browse screen, stored by [code]. */
enum class AndroidAutoTab(val code: Char, @StringRes val titleId: Int) {
    QUEUES('Q', R.string.queues_title),
    SONGS('S', R.string.songs),
    ARTISTS('A', R.string.artists),
    ALBUMS('L', R.string.albums),
    PLAYLISTS('P', R.string.playlists);

    companion object {
        /** Maximum number of tabs the user can enable. */
        const val MAX_TABS = 4

        val DEFAULT = listOf(QUEUES, ARTISTS, ALBUMS, PLAYLISTS)

        /**
         * Returns up to [MAX_TABS] distinct, valid tabs in their stored order.
         *
         * Returns [DEFAULT] if [encoded] is null or contains no valid tabs.
         */
        fun decode(encoded: String?): List<AndroidAutoTab> {
            val tabs = encoded.orEmpty()
                .mapNotNull { code -> entries.firstOrNull { it.code == code } }
                .distinct()
                .take(MAX_TABS)
            return tabs.ifEmpty { DEFAULT }
        }

        fun encode(tabs: List<AndroidAutoTab>): String = tabs.distinct().joinToString("") { it.code.toString() }
    }
}
