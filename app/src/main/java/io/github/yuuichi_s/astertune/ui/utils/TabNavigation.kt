/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.utils

import androidx.navigation.NavController
import io.github.yuuichi_s.astertune.ui.screens.Screens

/**
 * Switches to the tab at [route], which must not be the screen shown now.
 *
 * The screens opened in the tab being left come back when the user returns to it, unless settings, history or
 * stats is among them.
 */
fun NavController.switchTab(route: String) {
    val keepScreens = !isSettingsHistoryOrStatsOpen()
    val isInBackStack = runCatching { getBackStackEntry(route) }.isSuccess

    if (route == Screens.Home.route && isInBackStack) {
        // Keep the Home entry and its lifecycle for the chip BackHandler
        popBackStack(route, inclusive = false, saveState = keepScreens)
    } else if (isInBackStack) {
        navigate(route) {
            popUpTo(route)
            launchSingleTop = true
        }
    } else {
        navigate(route) {
            popUpTo(graph.startDestinationId) {
                saveState = keepScreens
            }
            launchSingleTop = true
            restoreState = route != Screens.Home.route
        }
    }
}

private fun NavController.isSettingsHistoryOrStatsOpen() = graph.any { destination ->
    isSettingsHistoryOrStats(destination.route) && runCatching { getBackStackEntry(destination.id) }.isSuccess
}

private fun isSettingsHistoryOrStats(route: String?) =
    route == Screens.SETTINGS_ROUTE || route?.startsWith("${Screens.SETTINGS_ROUTE}/") == true ||
            route == Screens.HISTORY_ROUTE || route == Screens.STATS_ROUTE
