/*
 * Copyright (C) 2024 z-huang/InnerTune
 * Copyright (C) 2025 O⁠ute⁠rTu⁠ne Project
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.player

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastAny
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.media3.common.Player.STATE_ENDED
import androidx.navigation.NavController
import io.github.yuuichi_s.astertune.LocalMenuState
import io.github.yuuichi_s.astertune.LocalPlayerAwareWindowInsets
import io.github.yuuichi_s.astertune.LocalPlayerConnection
import io.github.yuuichi_s.astertune.LocalTabMode
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.constants.CONTENT_TYPE_SONG
import io.github.yuuichi_s.astertune.constants.InsetsSafeE
import io.github.yuuichi_s.astertune.constants.InsetsSafeS
import io.github.yuuichi_s.astertune.constants.InsetsSafeSE
import io.github.yuuichi_s.astertune.constants.InsetsSafeSTE
import io.github.yuuichi_s.astertune.constants.InsetsSafeT
import io.github.yuuichi_s.astertune.constants.ListItemHeight
import io.github.yuuichi_s.astertune.constants.ListThumbnailSize
import io.github.yuuichi_s.astertune.constants.LockQueueKey
import io.github.yuuichi_s.astertune.constants.MiniPlayerHeight
import io.github.yuuichi_s.astertune.constants.PLAYER_DEBUG
import io.github.yuuichi_s.astertune.constants.PlayerHorizontalPadding
import io.github.yuuichi_s.astertune.constants.SeekIncrement
import io.github.yuuichi_s.astertune.constants.SeekIncrementKey
import io.github.yuuichi_s.astertune.constants.ShowQueueTitleKey
import io.github.yuuichi_s.astertune.extensions.metadata
import io.github.yuuichi_s.astertune.extensions.move
import io.github.yuuichi_s.astertune.extensions.queueEntry
import io.github.yuuichi_s.astertune.extensions.togglePlayPause
import io.github.yuuichi_s.astertune.extensions.toggleRepeatMode
import io.github.yuuichi_s.astertune.extensions.usesLandscapePlayer
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import io.github.yuuichi_s.astertune.models.QueueEntry
import io.github.yuuichi_s.astertune.playback.MusicService.CurrentQueueSongRemoval
import io.github.yuuichi_s.astertune.playback.PlayerConnection
import io.github.yuuichi_s.astertune.ui.component.BottomSheet
import io.github.yuuichi_s.astertune.ui.component.BottomSheetState
import io.github.yuuichi_s.astertune.ui.component.EmptyPlaceholder
import io.github.yuuichi_s.astertune.ui.component.LazyColumnScrollbar
import io.github.yuuichi_s.astertune.ui.component.SelectHeader
import io.github.yuuichi_s.astertune.ui.component.button.ResizableIconButton
import io.github.yuuichi_s.astertune.ui.component.items.MediaMetadataListItem
import io.github.yuuichi_s.astertune.ui.menu.PlayerMenu
import io.github.yuuichi_s.astertune.ui.menu.QueueMenu
import io.github.yuuichi_s.astertune.utils.makeTimeString
import io.github.yuuichi_s.astertune.utils.rememberEnumPreference
import io.github.yuuichi_s.astertune.utils.rememberPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlin.math.roundToInt

@Composable
fun QueueSheet(
    state: BottomSheetState,
    onTerminate: () -> Unit,
    playerBottomSheetState: BottomSheetState,
    navController: NavController,
    modifier: Modifier = Modifier,
) {
    if (PLAYER_DEBUG) Log.v("QueueSheet", "Q-1")
    val haptic = LocalHapticFeedback.current
    BottomSheet(
        state = state,
        background = {
            Box(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceColorAtElevation(NavigationBarDefaults.Elevation))
                    .fillMaxSize()
            )
        },
        modifier = modifier,
        collapsedContent = {
            if (PLAYER_DEBUG) Log.v("QueueSheet", "Q-2")
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(
                        WindowInsets.systemBars
                            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                    )
                    .clickable {
                        state.expandSoft()
                        haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                    }
            ) {
                Icon(
                    imageVector = Icons.Rounded.ExpandLess,
                    tint = MaterialTheme.colorScheme.onSurface,
                    contentDescription = null,
                )
                QueueHandleTitle()
            }
        },
    ) {
        QueueContent(
            queueState = state,
            onTerminate = onTerminate,
            playerState = playerBottomSheetState,
            navController = navController
        )
    }
}

/**
 * Displays the name of the current queue under the queue handle's chevron,
 * when enabled in settings.
 */
@Composable
fun QueueHandleTitle() {
    val showQueueTitle by rememberPreference(ShowQueueTitleKey, defaultValue = true)
    val queueTitle = if (showQueueTitle) currentQueueTitle(LocalPlayerConnection.current) else null
    if (queueTitle.isNullOrBlank()) return
    Text(
        text = queueTitle,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    )
}

/**
 * Title of the current queue, including one restored but not yet loaded into the player,
 * or null when there is no queue.
 */
@Composable
private fun currentQueueTitle(playerConnection: PlayerConnection?): String? {
    playerConnection ?: return null
    val queueState by playerConnection.queueState.collectAsState()
    return queueState.currentQueue?.title
}

@Composable
fun QueueScreen(
    onTerminate: () -> Unit,
    playerBottomSheetState: BottomSheetState,
    navController: NavController,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(
                LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom)
                    .add(WindowInsets(bottom = MiniPlayerHeight))
            )
    ) {
        QueueContent(
            onTerminate = onTerminate,
            playerState = playerBottomSheetState,
            navController = navController
        )
    }
}

@OptIn(FlowPreview::class)
@Composable
fun BoxScope.QueueContent(
    queueState: BottomSheetState? = null,
    playerState: BottomSheetState,
    onTerminate: () -> Unit,
    navController: NavController,
) {
    if (PLAYER_DEBUG) Log.v("QueueContent", "QC-1")
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val menuState = LocalMenuState.current
    val playerConnection = LocalPlayerConnection.current ?: return
    val openQueues by playerConnection.queueState.collectAsState()

    // preferences
    var lockQueue by rememberPreference(LockQueueKey, defaultValue = false)

    // player
    val currentWindowIndex by playerConnection.currentWindowIndex.collectAsState()
    val isPlaying by playerConnection.isPlaying.collectAsState()
    val playbackState by playerConnection.playbackState.collectAsState()

    // player controls
    val shuffleModeEnabled by playerConnection.shuffleModeEnabled.collectAsState()
    val canSkipPrevious by playerConnection.canSkipPrevious.collectAsState()
    val canSkipNext by playerConnection.canSkipNext.collectAsState()
    val repeatMode by playerConnection.repeatMode.collectAsState()
    val seekIncrement by rememberEnumPreference(
        key = SeekIncrementKey,
        defaultValue = SeekIncrement.OFF
    )

    // ui
    val tabMode = LocalTabMode.current
    val landscape = usesLandscapePlayer(LocalConfiguration.current, tabMode)

    val insets = LocalPlayerAwareWindowInsets.current
    val insetsSTE = if (!tabMode) {
        InsetsSafeSTE
    } else {
        insets
            .only(WindowInsetsSides.Start + WindowInsetsSides.End)
            .add(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
    }
    val insetsSE = if (!tabMode) {
        InsetsSafeSE
    } else {
        insets.only(WindowInsetsSides.Start + WindowInsetsSides.End)
    }
    val insetsS = if (!tabMode) {
        InsetsSafeS
    } else {
        insets.only(WindowInsetsSides.Start)
    }
    val insetsE = if (!tabMode) {
        InsetsSafeE
    } else {
        insets.only(WindowInsetsSides.End)
    }


    val queueWindows by playerConnection.queueWindows.collectAsState()

    // multi queue vars
    val fallBackQueue = if (queueWindows.isEmpty()) openQueues.currentQueue else null
    var mqExpand by remember { mutableStateOf(fallBackQueue != null) }
    var detachedHead by remember { mutableStateOf(fallBackQueue != null) }
    var detachedQueueId by remember { mutableStateOf(fallBackQueue?.id) }
    val detachedQueue = detachedQueueId?.let { openQueues.queue(it) }
    val mutableQueues = remember { mutableStateListOf<QueueSnapshot>() }
    var playingQueue by remember { mutableIntStateOf(-1) }


    /**
     * SONG LIST
     */
    val mutableSongs = remember { mutableStateListOf<QueueEntry>() }
    val removedEntryIds = remember { HashSet<Long>() }
    var lastHandledQueueId by remember { mutableStateOf<Long?>(null) }
    val lazySongsListState = rememberLazyListState()

    // multiselect
    var inSelectMode by remember {
        mutableStateOf(false)
    }
    val selectedItems = remember { mutableStateListOf<Long>() }
    val onExitSelectionMode = {
        inSelectMode = false
        selectedItems.clear()
    }

    // search
    var isSearching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    var searchQuery by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    val filteredSongs by remember {
        derivedStateOf {
            if (searchQuery.text.isEmpty()) {
                mutableSongs.toList()
            } else {
                mutableSongs.filter { entry ->
                    entry.song.title.contains(searchQuery.text, ignoreCase = true)
                            || entry.song.artists.fastAny { it.name.contains(searchQuery.text, ignoreCase = true) }
                }
            }
        }
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(isSearching) {
        if (isSearching && (queueState == null || queueState.isExpanded)) {
            focusRequester.requestFocus()
        }
    }

    LaunchedEffect(query) {
        snapshotFlow { searchQuery }.debounce { 300L }.collectLatest {
            if (searchQuery.text != query.text) {
                searchQuery = query
            }
        }
    }

    if (inSelectMode) {
        BackHandler(onBack = onExitSelectionMode)
    } else if (isSearching) {
        BackHandler {
            isSearching = false
            query = TextFieldValue()
        }
    }


    // reorder
    var dragInfo by remember {
        mutableStateOf<Pair<Int, Int>?>(null)
    }
    val dragStartSongs = remember { mutableListOf<QueueEntry>() }
    val reorderableState = rememberReorderableLazyListState(
        lazyListState = lazySongsListState,
        scrollThresholdPadding = WindowInsets.systemBars.add(
            WindowInsets(top = ListItemHeight, bottom = ListItemHeight)
        ).asPaddingValues()
    ) { from, to ->
        if (!isSearching) {
            val currentDragInfo = dragInfo
            dragInfo = if (currentDragInfo == null) {
                from.index to to.index
            } else {
                currentDragInfo.first to to.index
            }
            mutableSongs.move(from.index, to.index)
            return@rememberReorderableLazyListState
        }

        val song = filteredSongs.getOrNull(from.index) ?: return@rememberReorderableLazyListState

        if (dragInfo == null) {
            dragStartSongs.clear()
            dragStartSongs.addAll(mutableSongs)
        }

        val startIndex = dragStartSongs.indexOf(song)
        if (startIndex < 0) {
            return@rememberReorderableLazyListState
        }

        val others = dragStartSongs.filter { it != song }
        val shownOthers = filteredSongs.filter { it != song }
        val shownSet = shownOthers.toHashSet()
        val startRow = dragStartSongs.subList(0, startIndex).count { it in shownSet }
        val newIndex = when {
            to.index == startRow -> startIndex
            to.index > startRow -> shownOthers.getOrNull(to.index - 1)?.let {
                others.indexOf(it).takeIf { i -> i >= 0 }?.plus(1)
            }
            else -> shownOthers.getOrNull(to.index)?.let(others::indexOf)
        }

        if (newIndex == null || newIndex < 0) {
            return@rememberReorderableLazyListState
        }

        mutableSongs.move(mutableSongs.indexOf(song), newIndex)
        dragInfo = startIndex to newIndex
    }
    LaunchedEffect(reorderableState.isAnyItemDragging) {
        if (!reorderableState.isAnyItemDragging) {
            val (from, to) = dragInfo ?: return@LaunchedEffect
            dragInfo = null
            val entry = mutableSongs.getOrNull(to)
            if (from != to && entry != null) {
                playerConnection.service.moveCurrentQueueSong(entry.entryId, to)
            }
        }
    }

    fun removeSwipedSong(entry: QueueEntry): Boolean {
        if (entry.entryId in removedEntryIds) return true
        if (lockQueue || inSelectMode || detachedHead || dragInfo != null || reorderableState.isAnyItemDragging) {
            return false
        }

        when (playerConnection.service.removeCurrentQueueSong(entry.entryId)) {
            CurrentQueueSongRemoval.NOT_REMOVED -> return false
            CurrentQueueSongRemoval.REMOVED -> {
                removedEntryIds.add(entry.entryId)
                mutableSongs.remove(entry)
            }
            CurrentQueueSongRemoval.QUEUE_REMOVED -> Unit
            CurrentQueueSongRemoval.PLAYER_CLOSED -> onTerminate()
        }
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)

        return true
    }

    val lazyQueuesListState = rememberLazyListState()
    var dragInfoEx by remember {
        mutableStateOf<Pair<Int, Int>?>(null)
    }
    val reorderableStateEx = rememberReorderableLazyListState(
        lazyListState = lazyQueuesListState,
        scrollThresholdPadding = WindowInsets.systemBars.add(
            WindowInsets(top = ListItemHeight, bottom = ListItemHeight)
        ).asPaddingValues()
    ) { from, to ->
        val currentDragInfo = dragInfoEx
        dragInfoEx = if (currentDragInfo == null) {
            from.index to to.index
        } else {
            currentDragInfo.first to to.index
        }
        mutableQueues.move(from.index, to.index)
    }
    LaunchedEffect(reorderableStateEx.isAnyItemDragging) {
        if (!reorderableStateEx.isAnyItemDragging) {
            dragInfoEx?.let { (from, to) ->
                playerConnection.service.moveQueue(from, to)
                dragInfoEx = null
            }
        }
    }

    // Helpers
    fun exitDetachHead() {
        // Saved queues are not loaded into the player until playback is requested.
        // While the player is empty, keep showing the saved current queue.
        val savedQueue = if (playerConnection.player.mediaItemCount == 0) {
            playerConnection.queueState.value.currentQueue
        } else {
            null
        }

        detachedHead = savedQueue != null
        detachedQueueId = savedQueue?.id // detachedQueueId should only exist in detached mode
        onExitSelectionMode()
    }

    // A shown queue that was removed, such as one replaced by a new queue at the queue limit,
    // stops being shown as when it is deleted from the queue list.
    val detachedQueueRemoved = detachedQueueId != null && detachedQueue == null
    LaunchedEffect(detachedQueueRemoved) {
        if (detachedQueueRemoved) exitDetachHead()
    }

    LaunchedEffect(queueWindows, detachedQueueId) {
        removedEntryIds.clear()
        val shownQueueId = detachedQueueId
        if (shownQueueId != null) {
            val queue = playerConnection.queueState.value.queue(shownQueueId) ?: return@LaunchedEffect
            mutableSongs.apply {
                clear()
                addAll(queue.playbackEntries())
            }
            lazySongsListState.scrollToItem(queue.currentPlaybackPos ?: 0)
            return@LaunchedEffect
        }
        // fallback queue, for before user plays any song
        if (fallBackQueue != null) {
            return@LaunchedEffect
        }

        val newSongs = queueWindows.mapNotNull { w ->
            w.mediaItem.queueEntry ?: w.mediaItem.metadata?.let { QueueEntry(it) }
        }

        // Appending can refresh the existing entries first. Preserve selection and scroll
        // while the same queue keeps the same song IDs at the existing indices.
        val currentQueueId = playerConnection.queueState.value.currentQueueId
        val sameQueue = currentQueueId != null && currentQueueId == lastHandledQueueId
        val canPreserveSelectionAndScroll =
            sameQueue &&
                mutableSongs.isNotEmpty() &&
                newSongs.size >= mutableSongs.size &&
                mutableSongs.indices.all { index ->
                    mutableSongs[index].song.id == newSongs[index].song.id
                }
        if (canPreserveSelectionAndScroll) {
            mutableSongs.indices.forEach { i ->
                if (mutableSongs[i] != newSongs[i]){
                    mutableSongs[i] = newSongs[i]
                }
            }
            mutableSongs.addAll(newSongs.subList(mutableSongs.size, newSongs.size))
            return@LaunchedEffect
        }
        lastHandledQueueId = currentQueueId

        mutableSongs.apply {
            clear()
            addAll(newSongs)
        }

        if (currentWindowIndex != -1 && !isSearching) {
            lazySongsListState.scrollToItem(currentWindowIndex)
        }

        selectedItems.clear()
    }


    LaunchedEffect(Unit) {
        // Reloads the list when a queue is added, removed, moved or renamed.
        val queueList = playerConnection.queueState
            .distinctUntilChangedBy { state -> state.queues.map { it.id to it.title } }
        combine(queueList, playerConnection.service.qbInit) { state, init ->
            state to init
        }.collect { (state, init) ->
            if (PLAYER_DEBUG) Log.d("Queue.kt", "Trigger loading queue. init = $init")
            if (init) {
                mutableQueues.clear()
                mutableQueues.addAll(state.queues)
                playingQueue = state.queues.indexOfFirst { it.id == state.currentQueueId }
            }
        }
    }

    val queueHeader: @Composable ColumnScope.(Modifier) -> Unit = { modifier ->
        if (PLAYER_DEBUG) Log.v("QueueContent", "QC-mq_a")

        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.queues_title),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ResizableIconButton(
                    icon = if (lockQueue) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                    onClick = {
                        lockQueue = !lockQueue
                    },
                )

                if (!landscape) {
                    ResizableIconButton(
                        icon = Icons.Rounded.Close,
                        onClick = {
                            mqExpand = false
                            exitDetachHead()
                        },
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                }
            }
        }
    }

    val queueList: @Composable ColumnScope.(PaddingValues) -> Unit = { contentPadding ->
        if (PLAYER_DEBUG) Log.v("QueueContent", "QC-mq_b")
        LaunchedEffect(mqExpand) { // scroll to queue
            if (mqExpand && playingQueue >= 0) {
                lazyQueuesListState.animateScrollToItem(playingQueue)
                if (currentWindowIndex != -1) {
                    lazySongsListState.scrollToItem(currentWindowIndex)
                }
            }
        }

        if (mutableQueues.isEmpty()) {
            Text(text = stringResource(R.string.queues_empty))
        }

        Box {
            LazyColumn(
                state = lazyQueuesListState,
                contentPadding = contentPadding,
                modifier = if (queueState != null) Modifier.nestedScroll(queueState.preUpPostDownNestedScrollConnection) else Modifier
            ) {
                itemsIndexed(
                    items = mutableQueues,
                    key = { _, item -> item.id }
                ) { index, mq ->
                    ReorderableItem(
                        state = reorderableStateEx,
                        key = mq.id
                    ) {
                        Row( // wrapper
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (playingQueue == index) {
                                        MaterialTheme.colorScheme.tertiary.copy(0.3f)
                                    } else if (detachedHead && detachedQueueId == mq.id) {
                                        MaterialTheme.colorScheme.tertiary.copy(0.1f)
                                    } else {
                                        Color.Transparent
                                    }
                                )
                                .combinedClickable(
                                    onClick = {
                                        // clicking on queue shows it in the ui
                                        if (playingQueue == index) {
                                            exitDetachHead()
                                        } else {
                                            detachedHead = true
                                            isSearching = false
                                            detachedQueueId = mq.id
                                            onExitSelectionMode()
                                        }
                                    },
                                    onLongClick = {
                                        menuState.show {
                                            QueueMenu(
                                                navController = navController,
                                                mq = playerConnection.queueState.value.queue(mq.id) ?: mq,
                                                onDismiss = menuState::dismiss
                                            )
                                        }
                                    }
                                )
                        ) {
                            Row( // row contents (wrapper is needed for margin)
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .padding(horizontal = 40.dp, vertical = 8.dp)
                                    .fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f, false)
                                ) {
                                    if (!lockQueue) {
                                        ResizableIconButton(
                                            icon = Icons.Rounded.Close,
                                            onClick = {
                                                val remainingQueues = playerConnection.service.deleteQueue(mq.id)
                                                val closed = (playingQueue == index || remainingQueues < 1) &&
                                                    playerConnection.service.onCurrentQueueRemoved()
                                                exitDetachHead()
                                                if (closed) {
                                                    onTerminate.invoke()
                                                }
                                            },
                                        )
                                    }
                                    Text(
                                        text = "${index + 1}. ${mq.title}",
                                        maxLines = 1,
                                        overflow = TextOverflow.MiddleEllipsis,
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 0.dp)
                                    )
                                }

                                if (!lockQueue) {
                                    Icon(
                                        imageVector = Icons.Rounded.DragHandle,
                                        contentDescription = null,
                                        modifier = Modifier.draggableHandle()
                                    )
                                }
                            }
                        }
                    }
                }
            }
            LazyColumnScrollbar(
                state = lazyQueuesListState,
                modifier = Modifier
                    .matchParentSize()
                    .padding(contentPadding),
            )
        }
    }

    val songHeader: @Composable ColumnScope.(Modifier) -> Unit = { modifier ->
        if (PLAYER_DEBUG) Log.v("QueueContent", "QC-s_a")
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Column {
                Text(
                    text = stringResource(R.string.songs),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                // play the detached queue
                if (detachedHead) {
                    ResizableIconButton(
                        icon = Icons.Rounded.PlayArrow,
                        onClick = {
                            coroutineScope.launch(Dispatchers.Main) {
                                detachedQueueId?.let { playerConnection.service.playQueueFromList(it) }
                                exitDetachHead()
                            }
                        }
                    )
                }
                if (!isSearching) {
                    ResizableIconButton(
                        icon = Icons.Rounded.Search,
                        onClick = {
                            isSearching = true
                        }
                    )
                }
            }
        }
    }

    val songList: @Composable ColumnScope.(PaddingValues) -> Unit = { contentPadding ->
        if (PLAYER_DEBUG) Log.v("QueueContent", "QC-s_b")
        Box {
            LazyColumn(
                state = lazySongsListState,
                contentPadding = contentPadding,
                modifier = if (queueState != null) Modifier.nestedScroll(queueState.preUpPostDownNestedScrollConnection) else Modifier
            ) {
                if ((if (isSearching) filteredSongs else mutableSongs).isEmpty()) {
                    item {
                        EmptyPlaceholder(
                            icon = Icons.Rounded.MusicNote,
                            text = stringResource(if (isSearching) R.string.no_results_found else R.string.queues_empty),
                            modifier = Modifier.animateItem()
                        )
                    }
                }

                val thumbnailSize = (ListThumbnailSize.value * density.density).roundToInt()
                itemsIndexed(
                    items = if (isSearching) filteredSongs else mutableSongs,
                    key = { _, item -> item.entryId },
                    contentType = { _, _ -> CONTENT_TYPE_SONG }
                ) { index, window ->
                    ReorderableItem(
                        state = reorderableState,
                        key = window.entryId
                    ) {
                        val dismissState = rememberSwipeToDismissBoxState(
                            positionalThreshold = { totalDistance ->
                                totalDistance
                            }
                        )

                        val onCheckedChange: (Boolean) -> Unit = {
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            if (it) {
                                selectedItems.add(window.entryId)
                            } else {
                                selectedItems.remove(window.entryId)
                            }
                        }

                        val queueIndex = if (isSearching) mutableSongs.indexOf(window) else index

                        val content = @Composable {
                            MediaMetadataListItem(
                                mediaMetadata = window.song,
                                isActive = (queueIndex == currentWindowIndex && !detachedHead) ||
                                    queueIndex == detachedQueue?.let { it.currentPlaybackPos ?: 0 },
                                isPlaying = isPlaying && !detachedHead,
                                trailingContent = {
                                    if (inSelectMode) {
                                        Checkbox(
                                            checked = window.entryId in selectedItems,
                                            onCheckedChange = onCheckedChange
                                        )
                                    } else {
                                        IconButton(
                                            onClick = {
                                                menuState.show {
                                                    PlayerMenu(
                                                        mediaMetadata = window.song,
                                                        navController = navController,
                                                        playerBottomSheetState = playerState,
                                                        onDismiss = {
                                                            menuState.dismiss()
                                                        },
                                                    )
                                                }
                                                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.MoreVert,
                                                contentDescription = null
                                            )
                                        }
                                        if (!lockQueue && !detachedHead) {
                                            Icon(
                                                imageVector = Icons.Rounded.DragHandle,
                                                contentDescription = null,
                                                modifier = Modifier
                                                    .padding(end = 16.dp)
                                                    .draggableHandle()
                                            )
                                        }
                                    }
                                },
                                isSelected = inSelectMode && window.entryId in selectedItems,
                                preferredSize = thumbnailSize,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = {
                                            if (inSelectMode) {
                                                onCheckedChange(window.entryId !in selectedItems)
                                            } else {
                                                coroutineScope.launch(Dispatchers.Main) {
                                                    if (detachedHead) {
                                                        detachedQueueId?.let { playerConnection.service.selectQueueSong(it, queueIndex) }
                                                    } else {
                                                        val playerIndex = playerConnection.service.playerIndexOfEntry(window.entryId) ?: return@launch
                                                        if (playerIndex == currentWindowIndex) {
                                                            playerConnection.player.togglePlayPause()
                                                            return@launch
                                                        }
                                                        playerConnection.player.seekToDefaultPosition(playerIndex)
                                                    }
                                                    playerConnection.player.prepare() // else cannot click to play after auto-skip onError stop
                                                    playerConnection.player.playWhenReady = true
                                                    exitDetachHead()
                                                }
                                            }
                                        },
                                        onLongClick = {
                                            if (!inSelectMode) {
                                                inSelectMode = true
                                                selectedItems.add(window.entryId)
                                            }
                                        }
                                    )
                            )
                        }

                        if (!lockQueue && !inSelectMode && !detachedHead) {
                            SwipeToDismissBox(
                                state = dismissState,
                                backgroundContent = {},
                                onDismiss = {
                                    if (!removeSwipedSong(window)) {
                                        coroutineScope.launch { dismissState.reset() }
                                    }
                                },
                                content = { content() }
                            )
                        } else {
                            // Consumes horizontal drags so that combinedClickable does not treat a swipe as a click or long click.
                            Box(
                                modifier = Modifier.draggable(
                                    state = rememberDraggableState {},
                                    orientation = Orientation.Horizontal
                                )
                            ) {
                                content()
                            }
                        }
                    }
                }
            }
            LazyColumnScrollbar(
                state = lazySongsListState,
                modifier = Modifier
                    .matchParentSize()
                    .padding(contentPadding),
            )
        }
    }

    val searchBar: @Composable ColumnScope.() -> Unit = {
        if (PLAYER_DEBUG) Log.v("QueueContent", "QC-searchbar")
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    if (isSearching) {
                        isSearching = false
                        query = TextFieldValue()
                    } else {
                        navController.navigateUp()
                    }
                },
                modifier = Modifier.padding(start = 16.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null
                )
            }
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = {
                    Text(
                        text = stringResource(R.string.search),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.titleLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
            )
        }
    }

    // selection header shown under the search bar, acting on the search results only
    val searchSelectHeader: @Composable () -> Unit = {
        if (inSelectMode) {
            Row {
                SelectHeader(
                    navController = navController,
                    selectedItems = selectedItems.mapNotNull { entryId ->
                        filteredSongs.find { it.entryId == entryId }?.song
                    },
                    totalItemCount = filteredSongs.size,
                    onSelectAll = {
                        selectedItems.clear()
                        selectedItems.addAll(filteredSongs.map { it.entryId })
                    },
                    onDeselectAll = { selectedItems.clear() },
                    menuState = menuState,
                    onDismiss = onExitSelectionMode
                )
            }
        }
    }

// queue info + player controls
    val bottomNav: @Composable ColumnScope.() -> Unit = {
        if (PLAYER_DEBUG) Log.v("QueueContent", "QC-nav")

        Column(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End))
                .clickable {
                    queueState?.collapseSoft()
                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                }
        ) {
            // queue info
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(24.dp, 12.dp)
            ) {
                // handle selection mode
                if (inSelectMode && !isSearching) {
                    SelectHeader(
                        navController = navController,
                        selectedItems = selectedItems.mapNotNull { entryId ->
                            mutableSongs.find { it.entryId == entryId }?.song
                        },
                        totalItemCount = mutableSongs.size,
                        onSelectAll = {
                            selectedItems.clear()
                            selectedItems.addAll(mutableSongs.map { it.entryId })
                        },
                        onDeselectAll = { selectedItems.clear() },
                        menuState = menuState,
                        onDismiss = onExitSelectionMode
                    )
                } else {
                    // queue title and show multiqueue button
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .border(1.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(12.dp))
                            .padding(2.dp)
                            .weight(1f)
                            .clickable(enabled = !landscape) {
                                mqExpand = !mqExpand
                                if (mqExpand) {
                                    exitDetachHead()
                                }
                                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                            }
                    ) {
                        Text(
                            text = detachedQueue?.title ?: mutableQueues.getOrNull(playingQueue)?.title ?: "",
                            style = MaterialTheme.typography.titleMedium,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp)
                        )
                        ResizableIconButton(
                            icon = if (mqExpand) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            enabled = !landscape,
                            onClick = {
                                mqExpand = !mqExpand
                                if (mqExpand) {
                                    exitDetachHead()
                                }
                                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                            },
                            modifier = Modifier.padding(vertical = 6.dp)
                        )
                    }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    ) {
                        fun getQueueLength(): Int {
                            return if (!detachedHead) {
                                queueWindows.sumOf { it.mediaItem.metadata!!.duration }
                            } else detachedQueue?.duration ?: 0
                        }

                        fun getQueuePositionStr(): String {
                            return if (!detachedHead) {
                                "${currentWindowIndex + 1} / ${queueWindows.size}"
                            } else {
                                detachedQueue?.let {
                                    "${(it.currentPlaybackPos ?: 0) + 1} / ${it.size}"
                                } ?: "–/–"
                            }
                        }
                        Text(
                            text = getQueuePositionStr(),
                            style = MaterialTheme.typography.bodyMedium
                        )

                        Text(
                            text = makeTimeString(getQueueLength() * 1000L),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            // player controls
            if (queueState != null) {
                val iconButtonColor = MaterialTheme.colorScheme.onSecondaryContainer
                Row(
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PlayerHorizontalPadding)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        ResizableIconButton(
                            if (shuffleModeEnabled) R.drawable.shuffle_on else R.drawable.shuffle_off,
                            modifier = Modifier
                                .size(32.dp)
                                .padding(4.dp)
                                .align(Alignment.Center),
                            color = iconButtonColor,
                            enabled = !detachedHead,
                            onClick = {
                                playerConnection.triggerShuffle()
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            }
                        )
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        ResizableIconButton(
                            icon = Icons.Rounded.SkipPrevious,
                            modifier = Modifier
                                .size(32.dp)
                                .align(Alignment.Center),
                            color = iconButtonColor,
                            enabled = !detachedHead && canSkipPrevious,
                            onClick = {
                                playerConnection.player.seekToPrevious()
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            }
                        )
                    }

                    if (seekIncrement != SeekIncrement.OFF) {
                        Box(modifier = Modifier.weight(1f)) {
                            ResizableIconButton(
                                icon = Icons.Rounded.FastRewind,
                                modifier = Modifier
                                    .size(32.dp)
                                    .align(Alignment.Center),
                                onClick = {
                                    playerConnection.player.seekTo(playerConnection.player.currentPosition - seekIncrement.millisec)
                                }
                            )
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    Box(modifier = Modifier.weight(1f)) {
                        ResizableIconButton(
                            icon = if (playbackState == STATE_ENDED) Icons.Rounded.Replay else if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            modifier = Modifier
                                .size(36.dp)
                                .align(Alignment.Center),
                            color = iconButtonColor,
                            enabled = !detachedHead,
                            onClick = {
                                if (playbackState == STATE_ENDED) {
                                    playerConnection.player.seekTo(0, 0)
                                    playerConnection.player.playWhenReady = true
                                } else {
                                    playerConnection.player.togglePlayPause()
                                }
                                // play/pause is slightly harder haptic
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            }
                        )
                    }

                    Spacer(Modifier.width(8.dp))

                    if (seekIncrement != SeekIncrement.OFF) {
                        Box(modifier = Modifier.weight(1f)) {
                            ResizableIconButton(
                                icon = Icons.Rounded.FastForward,
                                modifier = Modifier
                                    .size(32.dp)
                                    .align(Alignment.Center),
                                onClick = {
                                    playerConnection.player.seekTo(playerConnection.player.currentPosition + seekIncrement.millisec)
                                }
                            )
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        ResizableIconButton(
                            icon = Icons.Rounded.SkipNext,
                            modifier = Modifier
                                .size(32.dp)
                                .align(Alignment.Center),
                            color = iconButtonColor,
                            enabled = !detachedHead && canSkipNext,
                            onClick = {
                                playerConnection.player.seekToNext()
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            }
                        )
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        ResizableIconButton(
                            icon = when (repeatMode) {
                                REPEAT_MODE_OFF -> R.drawable.repeat_off
                                REPEAT_MODE_ALL -> R.drawable.repeat_on
                                REPEAT_MODE_ONE -> R.drawable.repeat_one
                                else -> throw IllegalStateException()
                            },
                            modifier = Modifier
                                .size(32.dp)
                                .padding(4.dp)
                                .align(Alignment.Center),
                            color = iconButtonColor,
                            enabled = !detachedHead,
                            onClick = {
                                playerConnection.player.toggleRepeatMode()
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            }
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }


// finally render ui
    if (landscape) {
        Row {
            // song header & song list
            Column(
                modifier = Modifier.fillMaxWidth(0.5f)
            ) {
                songHeader(Modifier.windowInsetsPadding(insetsSTE))
                songList(insetsS.asPaddingValues())
            }

            Spacer(Modifier.width(8.dp))

            // multiqueue list & navbar
            Column(
                verticalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxHeight()
            ) {
                Column(
                    modifier = (if (queueState != null) Modifier.nestedScroll(queueState.preUpPostDownNestedScrollConnection) else Modifier)
                        .fillMaxWidth()
                        .weight(1f, false)
                ) {
                    if (isSearching) {
                        Spacer(Modifier.windowInsetsPadding(InsetsSafeT))
                        searchBar()
                        searchSelectHeader()
                    } else {
                        queueHeader(Modifier.windowInsetsPadding(insetsSTE))
                        queueList(insetsE.asPaddingValues())
                    }
                }

                // nav bar
                if (!isSearching) {
                    bottomNav()
                }
            }
        }
    } else {
        if (PLAYER_DEBUG) Log.v("QueueContent", "QC-2.1")
        // queue contents
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxSize()
        ) {
            if (PLAYER_DEBUG) Log.v("QueueContent", "QC-2.2")
            Column(
                modifier = Modifier.weight(1f, false)
            ) {
                if (PLAYER_DEBUG) Log.v("QueueContent", "QC-2.3")
                // multiqueue list
                AnimatedVisibility(
                    visible = isSearching,
                    modifier = Modifier
                        .windowInsetsPadding(InsetsSafeT)
                ) {
                    if (PLAYER_DEBUG) Log.v("QueueContent", "QC-2.4a")
                    Column {
                        Spacer(Modifier.windowInsetsPadding(InsetsSafeT))
                        searchBar()
                        searchSelectHeader()
                    }
                }

                AnimatedVisibility(mqExpand && !isSearching) {
                    if (PLAYER_DEBUG) Log.v("QueueContent", "QC-2.4b")
                    // why cant i just put everything in one column???
                    Column {
                        Column(
                            modifier = Modifier
                                .fillMaxHeight(0.4f)
                        ) {
                            queueHeader(Modifier.windowInsetsPadding(insetsSTE))
                            queueList(insetsSE.asPaddingValues())
                        }
                        Spacer(Modifier.height(12.dp))
                        songHeader(Modifier.windowInsetsPadding(insetsSE)) // song header
                    }
                }

                val songListInsets = if (mqExpand) {
                    insetsSE
                } else {
                    insetsSTE
                }
                songList(songListInsets.asPaddingValues()) // song list
            }

            // nav bar
            if (!isSearching) {
                bottomNav()
            }
        }
    }
}
