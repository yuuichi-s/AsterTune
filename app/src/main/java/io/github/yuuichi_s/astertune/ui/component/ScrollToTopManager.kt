/*
 * Copyright (C) 2025 O​u​t​er​Tu​ne Project
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState

@Composable
fun ScrollToTopManager(navController: NavController, lazyListState: LazyListState) =
    ScrollToTopManager(navController) { lazyListState.animateScrollToItem(0) }

@Composable
fun ScrollToTopManager(navController: NavController, lazyGridState: LazyGridState) =
    ScrollToTopManager(navController) { lazyGridState.animateScrollToItem(0) }

@Composable
private fun ScrollToTopManager(navController: NavController, scrollToFirstItem: suspend () -> Unit) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val scrollToTop = backStackEntry?.savedStateHandle?.getStateFlow("scrollToTop", false)?.collectAsState()

    LaunchedEffect(scrollToTop?.value) {
        if (scrollToTop?.value == true) {
            scrollToFirstItem()
            backStackEntry?.savedStateHandle?.set("scrollToTop", false)
        }
    }
}
