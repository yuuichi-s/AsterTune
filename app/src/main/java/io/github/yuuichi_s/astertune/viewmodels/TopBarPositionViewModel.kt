/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.viewmodels

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Retains the top bar position for each back stack entry across configuration changes. */
@HiltViewModel
class TopBarPositionViewModel @Inject constructor() : ViewModel() {
    val heightOffsets = mutableMapOf<String, Float>()
    var previousEntryId: String? = null
    var previousRoute: String? = null
}
