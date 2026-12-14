package io.github.yuuichi_s.astertune.ui.screens.playlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastAny
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.media3.exoplayer.offline.Download
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import io.github.yuuichi_s.astertune.LocalDatabase
import io.github.yuuichi_s.astertune.LocalDownloadUtil
import io.github.yuuichi_s.astertune.LocalMenuState
import io.github.yuuichi_s.astertune.LocalPlayerAwareWindowInsets
import io.github.yuuichi_s.astertune.LocalPlayerConnection
import io.github.yuuichi_s.astertune.LocalSnackbarHostState
import io.github.yuuichi_s.astertune.LocalSyncUtils
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.constants.AlbumThumbnailSize
import io.github.yuuichi_s.astertune.constants.HidePlaylistVideosKey
import io.github.yuuichi_s.astertune.constants.SwipeToQueueKey
import io.github.yuuichi_s.astertune.constants.ThumbnailCornerRadius
import io.github.yuuichi_s.astertune.constants.TopBarInsets
import io.github.yuuichi_s.astertune.extensions.toMediaItem
import io.github.yuuichi_s.astertune.extensions.togglePlayPause
import io.github.yuuichi_s.astertune.models.toMediaMetadata
import io.github.yuuichi_s.astertune.playback.queues.ListQueue
import io.github.yuuichi_s.astertune.ui.component.AutoResizeText
import io.github.yuuichi_s.astertune.ui.component.FloatingFooter
import io.github.yuuichi_s.astertune.ui.component.FontSizeRange
import io.github.yuuichi_s.astertune.ui.component.LazyColumnScrollbar
import io.github.yuuichi_s.astertune.ui.component.ScrollToTopManager
import io.github.yuuichi_s.astertune.ui.component.SelectHeader
import io.github.yuuichi_s.astertune.ui.component.SwipeToQueueBox
import io.github.yuuichi_s.astertune.ui.component.items.YouTubeListItem
import io.github.yuuichi_s.astertune.ui.component.shimmer.ButtonPlaceholder
import io.github.yuuichi_s.astertune.ui.component.shimmer.ListItemPlaceHolder
import io.github.yuuichi_s.astertune.ui.component.shimmer.ShimmerHost
import io.github.yuuichi_s.astertune.ui.component.shimmer.TextPlaceholder
import io.github.yuuichi_s.astertune.ui.dialog.DefaultDialog
import io.github.yuuichi_s.astertune.ui.menu.YouTubePlaylistMenu
import io.github.yuuichi_s.astertune.ui.menu.YouTubeSongMenu
import io.github.yuuichi_s.astertune.ui.utils.getNSongsString
import io.github.yuuichi_s.astertune.utils.getDownloadState
import io.github.yuuichi_s.astertune.utils.hidesVideos
import io.github.yuuichi_s.astertune.utils.isPlaylistVideo
import io.github.yuuichi_s.astertune.utils.joinByBullet
import io.github.yuuichi_s.astertune.utils.rememberPreference
import io.github.yuuichi_s.astertune.utils.removeDownloadsConfirmText
import io.github.yuuichi_s.astertune.utils.visibleRows
import io.github.yuuichi_s.astertune.viewmodels.OnlinePlaylistViewModel
import io.github.yuuichi_s.astertune.viewmodels.onlinePlaylistErrorMessage
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce

/** The next page is loaded once one of the last [LOAD_MORE_THRESHOLD] loaded rows is shown. */
private const val LOAD_MORE_THRESHOLD = 5

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun OnlinePlaylistScreen(
    navController: NavController,
    scrollBehavior: TopAppBarScrollBehavior,
    viewModel: OnlinePlaylistViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val menuState = LocalMenuState.current
    val database = LocalDatabase.current
    val playerConnection = LocalPlayerConnection.current ?: return

    val swipeEnabled by rememberPreference(SwipeToQueueKey, true)

    val isPlaying by playerConnection.isPlaying.collectAsState()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsState()

    val playlist by viewModel.playlist.collectAsState()
    val allSongs by viewModel.playlistSongs.collectAsState()
    val hidePlaylistVideos by rememberPreference(HidePlaylistVideosKey, false)
    val hideVideos = playlist?.hidesVideos(hidePlaylistVideos) == true
    val visibleRows = remember(allSongs, hideVideos) { allSongs.visibleRows(hideVideos) }
    val visibleSongs = remember(visibleRows) { visibleRows.map { it.value } }
    val hiddenCount = allSongs.size - visibleSongs.size

    val isLoading by viewModel.isLoading.collectAsState()
    val continuation by viewModel.continuation.collectAsState()
    val loadError by viewModel.loadError.collectAsState()

    // multiselect
    var inSelectMode by rememberSaveable { mutableStateOf(false) }
    val selection = rememberSaveable(
        saver = listSaver<MutableList<Int>, Int>(
            save = { it.toList() },
            restore = { it.toMutableStateList() }
        )
    ) { mutableStateListOf() }
    val onExitSelectionMode = {
        inSelectMode = false
        selection.clear()
    }

    // search
    var isSearching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    var searchQuery by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    val filteredSongs = remember(visibleRows, searchQuery, isSearching) {
        if (!isSearching || searchQuery.text.isEmpty()) visibleRows
        else visibleRows.filter { (_, song) ->
            song.title.contains(searchQuery.text, ignoreCase = true) ||
                song.artists.fastAny { it.name.contains(searchQuery.text, ignoreCase = true) }
        }
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(isSearching) {
        if (isSearching) {
            focusRequester.requestFocus()
        }
    }

    LaunchedEffect(query) {
        delay(300L)
        searchQuery = query
    }

    if (inSelectMode) {
        BackHandler(onBack = onExitSelectionMode)
    } else if (isSearching) {
        BackHandler {
            isSearching = false
            query = TextFieldValue()
        }
    }

    val dbPlaylist by viewModel.dbPlaylist.collectAsState()

    val lazyListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current

    val showTopBarTitle by remember {
        derivedStateOf {
            lazyListState.firstVisibleItemIndex > 0
        }
    }

    val downloadUtil = LocalDownloadUtil.current
    var downloadState by remember(visibleSongs) {
        mutableStateOf(Download.STATE_STOPPED)
    }

    val syncUtils = LocalSyncUtils.current
    val pendingBookmarks by syncUtils.pendingPlaylistBookmarks.collectAsState()

    LaunchedEffect(visibleSongs) {
        if (visibleSongs.isEmpty()) return@LaunchedEffect
        downloadUtil.downloads.collect { downloads ->
            downloadState = getDownloadState(visibleSongs.map { downloads[it.id] })
        }
    }

    var showRemoveDownloadDialog by remember {
        mutableStateOf(false)
    }

    if (showRemoveDownloadDialog) {
        DefaultDialog(
            onDismiss = { showRemoveDownloadDialog = false },
            content = {
                Text(
                    text = stringResource(removeDownloadsConfirmText(hideVideos), playlist?.title!!),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 18.dp)
                )
            },
            buttons = {
                TextButton(
                    onClick = { showRemoveDownloadDialog = false }
                ) {
                    Text(text = stringResource(android.R.string.cancel))
                }

                TextButton(
                    onClick = {
                        showRemoveDownloadDialog = false
                        if (!hideVideos && dbPlaylist?.playlist?.isEditable == false) {
                            dbPlaylist?.id?.let(syncUtils::clearPlaylistSongs)
                        }

                        visibleSongs.forEach { song ->
                            downloadUtil.removeDownload(song.id)
                        }
                    }
                ) {
                    Text(text = stringResource(android.R.string.ok))
                }
            }
        )
    }

    val hasSearchText = isSearching && searchQuery.text.isNotEmpty()
    val searchListTooShortToScroll = hasSearchText && hiddenCount > 0 && filteredSongs.isNotEmpty() &&
            !lazyListState.canScrollBackward && !lazyListState.canScrollForward
    val loadWhenScrolledToEnd = hasSearchText && visibleSongs.isNotEmpty() && !searchListTooShortToScroll
    fun cannotLoadMore() = continuation == null || isLoading || loadError != null

    if (loadWhenScrolledToEnd) {
        LaunchedEffect(continuation, isLoading, loadError, visibleSongs.size, hideVideos) {
            if (cannotLoadMore()) return@LaunchedEffect
            snapshotFlow { lazyListState.canScrollBackward && !lazyListState.canScrollForward }
                .debounce(100L)
                .collectLatest { atEnd ->
                    if (atEnd) viewModel.loadMoreSongs(hideVideos)
                }
        }
    } else {
        LaunchedEffect(
            continuation,
            isLoading,
            loadError,
            visibleSongs.size,
            isSearching,
            hideVideos
        ) {
            if (cannotLoadMore()) return@LaunchedEffect
            val headerCount = if (isSearching) 0 else 1

            snapshotFlow { lazyListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
                .debounce(100L)
                .collectLatest { lastIndex ->
                    val nearEnd = lastIndex != null &&
                            lastIndex - headerCount >= visibleSongs.size - LOAD_MORE_THRESHOLD
                    if (visibleSongs.isEmpty() || nearEnd) viewModel.loadMoreSongs(hideVideos)
                }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        ScrollToTopManager(navController, lazyListState)
        LazyColumn(
            state = lazyListState,
            contentPadding = LocalPlayerAwareWindowInsets.current.union(WindowInsets.ime).asPaddingValues(),
            modifier = Modifier.padding(bottom = if (inSelectMode) 64.dp else 0.dp)
        ) {
            playlist.let { playlist ->
                if (playlist != null) {
                    if (!isSearching) {
                        item {
                            Column(
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AsyncImage(
                                        model = playlist.thumbnail,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(AlbumThumbnailSize)
                                            .clip(RoundedCornerShape(ThumbnailCornerRadius))
                                    )

                                    Spacer(Modifier.width(16.dp))

                                    Column(
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        AutoResizeText(
                                            text = playlist.title,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            fontSizeRange = FontSizeRange(16.sp, 22.sp)
                                        )

                                        playlist.author?.let { artist ->
                                            val annotatedString = buildAnnotatedString {
                                                withStyle(
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontWeight = FontWeight.Normal,
                                                        color = MaterialTheme.colorScheme.onBackground
                                                    ).toSpanStyle()
                                                ) {
                                                    if (artist.id != null) {
                                                        withLink(
                                                            LinkAnnotation.Clickable(artist.id!!) {
                                                                navController.navigate("artist/${artist.id}")
                                                            }
                                                        ) { append(artist.name) }
                                                    } else append(artist.name)
                                                }
                                            }

                                            Text(annotatedString)
                                        }

                                        val counts = joinByBullet(
                                            if (hideVideos) getNSongsString(visibleSongs.size) else playlist.songCountText,
                                            if (hiddenCount > 0) stringResource(R.string.playlist_hidden_count, hiddenCount) else null
                                        )
                                        if (counts.isNotEmpty()) {
                                            Text(
                                                text = counts,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Normal
                                            )
                                        }

                                        Row {
                                            if (playlist.id != "LM") {
                                                IconButton(
                                                    enabled = playlist.id !in pendingBookmarks,
                                                    onClick = {
                                                        val existing = dbPlaylist?.playlist
                                                        if (existing == null) {
                                                            syncUtils.bookmarkPlaylist(playlist, allSongs)
                                                        } else {
                                                            database.transaction {
                                                                update(existing.toggleLike())
                                                            }
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        painter = painterResource(
                                                            if (dbPlaylist?.playlist?.bookmarkedAt != null) R.drawable.favorite else R.drawable.favorite_border
                                                        ),
                                                        contentDescription = null,
                                                        tint = if (dbPlaylist?.playlist?.bookmarkedAt != null) MaterialTheme.colorScheme.error else LocalContentColor.current
                                                    )
                                                }
                                            }

                                            if (dbPlaylist != null && visibleSongs.isNotEmpty()) {
                                                when (downloadState) {
                                                    Download.STATE_COMPLETED -> {
                                                        IconButton(
                                                            onClick = {
                                                                showRemoveDownloadDialog = true
                                                            }
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.OfflinePin,
                                                                contentDescription = null
                                                            )
                                                        }
                                                    }

                                                    Download.STATE_DOWNLOADING -> {
                                                        IconButton(
                                                            onClick = {
                                                                showRemoveDownloadDialog = true
                                                            }
                                                        ) {
                                                            CircularProgressIndicator(
                                                                strokeWidth = 2.dp,
                                                                modifier = Modifier.size(24.dp)
                                                            )
                                                        }
                                                    }

                                                    else -> {
                                                        IconButton(
                                                            onClick = {
                                                                dbPlaylist?.id?.let { playlistId ->
                                                                    syncUtils.requestPlaylistSync(playlistId, notifySuccess = false)
                                                                }
                                                                val _songs = visibleSongs.map { it.toMediaMetadata() }
                                                                downloadUtil.download(_songs)
                                                            }
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.Download,
                                                                contentDescription = null
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            // Allow the user to load the entire playlist
                                            // Actions such as play, menu, etc will not fetch the entire playlist. By
                                            // design, this will be at the user's discretion
                                            IconButton(
                                                onClick = {
                                                    viewModel.loadRemainingSongs()
                                                },
                                                enabled = !isLoading,
                                            ) {
                                                if (isLoading) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Sync,
                                                        contentDescription = null
                                                    )
                                                }
                                            }

                                            IconButton(
                                                onClick = {
                                                    menuState.show {
                                                        YouTubePlaylistMenu(
                                                            navController = navController,
                                                            playlist = playlist,
                                                            songs = allSongs.takeUnless { it.isEmpty() && continuation != null },
                                                            hasMoreSongs = continuation != null,
                                                            coroutineScope = coroutineScope,
                                                            onDismiss = menuState::dismiss
                                                        )
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    Icons.Rounded.MoreVert,
                                                    contentDescription = null
                                                )
                                            }
                                        }
                                    }
                                }

                                Spacer(Modifier.height(12.dp))

                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    playlist.playEndpoint?.let { playEndpoint ->
                                        Button(
                                            onClick = {
                                                playerConnection.playQueue(
                                                    ListQueue(
                                                        playlistId = playEndpoint.playlistId,
                                                        title = playlist.title,
                                                        items = visibleSongs.map { it.toMediaMetadata() },
                                                    )
                                                )
                                            },
                                            enabled = visibleSongs.isNotEmpty(),
                                            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                Icons.Rounded.PlayArrow,
                                                contentDescription = null,
                                                modifier = Modifier.size(ButtonDefaults.IconSize)
                                            )
                                            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                            Text(stringResource(R.string.play))
                                        }
                                    }

                                    playlist.shuffleEndpoint?.let {
                                        OutlinedButton(
                                            onClick = {
                                                playerConnection.playQueue(
                                                    ListQueue(
                                                        playlistId = playlist.playEndpoint?.playlistId ?: playlist.id,
                                                        title = playlist.title,
                                                        items = visibleSongs.map { it.toMediaMetadata() },
                                                        startShuffled = true,
                                                    )
                                                )
                                            },
                                            enabled = visibleSongs.isNotEmpty(),
                                            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Shuffle,
                                                contentDescription = null,
                                                modifier = Modifier.size(ButtonDefaults.IconSize)
                                            )
                                            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                            Text(stringResource(R.string.shuffle))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    itemsIndexed(
                        items = filteredSongs,
                        key = { _, (index, _) -> index },
                    ) { displayIndex, (index, song) ->
                        val onCheckedChange: (Boolean) -> Unit = {
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            if (it) {
                                selection.add(index)
                            } else {
                                selection.remove(index)
                            }
                        }

                        SwipeToQueueBox(
                            item = song.toMediaItem(),
                            swipeEnabled = swipeEnabled,
                            snackbarHostState = snackbarHostState
                        ) {
                            YouTubeListItem(
                                item = song,
                                isActive = mediaMetadata?.id == song.id,
                                isPlaying = isPlaying,
                                trailingContent = {
                                    if (inSelectMode) {
                                        Checkbox(
                                            checked = index in selection,
                                            onCheckedChange = onCheckedChange
                                        )
                                    } else {
                                        IconButton(
                                            onClick = {
                                                menuState.show {
                                                    YouTubeSongMenu(
                                                        song = song,
                                                        navController = navController,
                                                        onDismiss = menuState::dismiss
                                                    )
                                                }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Rounded.MoreVert,
                                                contentDescription = null
                                            )
                                        }
                                    }
                                },
                                isSelected = inSelectMode && index in selection,
                                modifier = Modifier
                                    .combinedClickable(
                                        onClick = {
                                            if (inSelectMode) {
                                                onCheckedChange(index !in selection)
                                            } else if (song.id == mediaMetadata?.id) {
                                                playerConnection.player.togglePlayPause()
                                            } else {
                                                playerConnection.playQueue(
                                                    ListQueue(
                                                        playlistId = playlist.id,
                                                        title = playlist.title,
                                                        items = filteredSongs.map { it.value.toMediaMetadata() },
                                                        startIndex = displayIndex
                                                    )
                                                )
                                            }
                                        },
                                        onLongClick = {
                                            if (!inSelectMode) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                inSelectMode = true
                                                onCheckedChange(true)
                                            }
                                        }
                                    )
                                    .animateItem()
                            )
                        }
                    }

                    if (continuation != null && (!isSearching || loadError != null)) {
                        item {
                            if (loadError != null) {
                                LoadFailure(message = null, onRetry = viewModel::retry)
                            } else {
                                ShimmerHost {
                                    repeat(2) {
                                        ListItemPlaceHolder()
                                    }
                                }
                            }
                        }
                    }
                } else if (loadError != null) {
                    item {
                        loadError?.let { error ->
                            LoadFailure(
                                message = stringResource(onlinePlaylistErrorMessage(error)),
                                onRetry = viewModel::retry,
                            )
                        }
                    }
                } else {
                    item {
                        ShimmerHost {
                            Column(Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(
                                        modifier = Modifier
                                            .size(AlbumThumbnailSize)
                                            .clip(RoundedCornerShape(ThumbnailCornerRadius))
                                            .background(MaterialTheme.colorScheme.onSurface)
                                    )

                                    Spacer(Modifier.width(16.dp))

                                    Column(
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        TextPlaceholder()
                                        TextPlaceholder()
                                        TextPlaceholder()
                                    }
                                }

                                Spacer(Modifier.padding(8.dp))

                                Row {
                                    ButtonPlaceholder(Modifier.weight(1f))

                                    Spacer(Modifier.width(12.dp))

                                    ButtonPlaceholder(Modifier.weight(1f))
                                }
                            }

                            repeat(6) {
                                ListItemPlaceHolder()
                            }
                        }
                    }
                }
            }
        }
        LazyColumnScrollbar(
            state = lazyListState,
        )

        TopAppBar(
            title = {
                if (isSearching) {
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
                } else if (showTopBarTitle) {
                    Text(playlist?.title.orEmpty())
                }
            },
            navigationIcon = {
                IconButton(
                    onClick = {
                        if (isSearching) {
                            isSearching = false
                            query = TextFieldValue()
                        } else {
                            navController.navigateUp()
                        }
                    }
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = null
                    )
                }
            },
            actions = {
                if (!isSearching) {
                    IconButton(
                        onClick = { isSearching = true }
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = null
                        )
                    }
                }
            },
            windowInsets = TopBarInsets,
            scrollBehavior = scrollBehavior
        )

        FloatingFooter(inSelectMode) {
            SelectHeader(
                navController = navController,
                selectedItems = selection.mapNotNull { index ->
                    allSongs.getOrNull(index)?.takeUnless { hideVideos && it.isPlaylistVideo }
                        ?.toMediaMetadata()
                },
                totalItemCount = visibleRows.size,
                onSelectAll = {
                    selection.clear()
                    selection.addAll(visibleRows.map { it.index })
                },
                onDeselectAll = { selection.clear() },
                menuState = menuState,
                onDismiss = onExitSelectionMode
            )
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.union(WindowInsets.ime))
                .align(Alignment.BottomCenter)
        )
    }
}

@Composable
private fun LoadFailure(
    message: String?,
    onRetry: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        OutlinedButton(onClick = onRetry) {
            Text(stringResource(R.string.retry))
        }
    }
}
