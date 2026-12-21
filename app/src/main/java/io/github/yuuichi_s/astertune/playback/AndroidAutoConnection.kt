/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn

// The connection provider and broadcast of the Android for Cars App Library (CarConnection).
private val CAR_CONNECTION_URI = "content://androidx.car.app.connection".toUri()
private const val CAR_CONNECTION_STATE = "CarConnectionState"
private const val ACTION_CAR_CONNECTION_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"

/**
 * Monitors the Android Auto connection while [connected] has subscribers.
 *
 * Resets [connected] to false when the last subscriber leaves.
 */
class AndroidAutoConnection(context: Context, scope: CoroutineScope) {
    private val recheckRequests = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val connected: StateFlow<Boolean> = merge(connectionUpdates(context), recheckRequests)
        .conflate()
        .map { queryConnected(context) }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), false)

    /** Requests a connection check because Android Auto may exit without a broadcast. */
    fun recheck() {
        recheckRequests.tryEmit(Unit)
    }
}

private fun connectionUpdates(context: Context): Flow<Unit> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(Unit)
        }
    }
    ContextCompat.registerReceiver(
        context,
        receiver,
        IntentFilter(ACTION_CAR_CONNECTION_UPDATED),
        ContextCompat.RECEIVER_EXPORTED,
    )
    trySend(Unit)
    awaitClose { context.unregisterReceiver(receiver) }
}

private fun queryConnected(context: Context): Boolean = try {
    context.contentResolver.query(CAR_CONNECTION_URI, arrayOf(CAR_CONNECTION_STATE), null, null, null)?.use {
        val column = it.getColumnIndex(CAR_CONNECTION_STATE)
        column != -1 && it.moveToNext() && it.getInt(column) != 0
    } == true
} catch (_: Exception) {
    false
}
