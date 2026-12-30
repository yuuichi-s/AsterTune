/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.screens.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.constants.HideOwnPlaylistVideosKey
import io.github.yuuichi_s.astertune.constants.HidePlaylistVideosKey
import io.github.yuuichi_s.astertune.constants.SettingsGroupSpacing
import io.github.yuuichi_s.astertune.ui.component.PreferenceEntry
import io.github.yuuichi_s.astertune.ui.component.PreferenceGroupTitle
import io.github.yuuichi_s.astertune.ui.component.SwitchPreference
import io.github.yuuichi_s.astertune.ui.screens.settings.fragments.LocalizationFrag
import io.github.yuuichi_s.astertune.utils.rememberPreference

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentSettings(
    navController: NavController,
    scrollBehavior: TopAppBarScrollBehavior,
) {
    val (hidePlaylistVideos, onHidePlaylistVideosChange) = rememberPreference(HidePlaylistVideosKey, false)
    val (hideOwnPlaylistVideos, onHideOwnPlaylistVideosChange) = rememberPreference(HideOwnPlaylistVideosKey, false)

    SettingsScaffold(
        title = stringResource(R.string.content),
        navController = navController,
        scrollBehavior = scrollBehavior,
    ) {
        PreferenceGroupTitle(title = stringResource(R.string.grp_localization))
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            LocalizationFrag()
        }
        Spacer(modifier = Modifier.height(SettingsGroupSpacing))

        PreferenceGroupTitle(title = stringResource(R.string.filters))
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            PreferenceEntry(
                title = { Text(stringResource(R.string.home_sections_title)) },
                description = stringResource(R.string.home_sections_description),
                icon = { Icon(Icons.Rounded.Home, null) },
                onClick = { navController.navigate("settings/home_sections") }
            )
            SwitchPreference(
                title = { Text(stringResource(R.string.hide_playlist_videos)) },
                description = stringResource(R.string.hide_playlist_videos_description),
                icon = { Icon(Icons.Rounded.VideocamOff, null) },
                checked = hidePlaylistVideos,
                onCheckedChange = onHidePlaylistVideosChange
            )
            SwitchPreference(
                title = { Text(stringResource(R.string.hide_own_playlist_videos)) },
                description = stringResource(R.string.hide_own_playlist_videos_description),
                icon = { Icon(Icons.Rounded.VideocamOff, null) },
                checked = hideOwnPlaylistVideos,
                onCheckedChange = onHideOwnPlaylistVideosChange
            )
        }
    }
}
