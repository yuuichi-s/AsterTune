/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils.scanners

import kotlinx.coroutines.sync.Mutex

internal object LocalSongWriteLock {
    /** Prevents scans from reading or updating song metadata during a tag save. */
    val scanOrSave = Mutex()

    /** Makes concurrent saves wait for each other without returning ScannerBusy. */
    val save = Mutex()
}
