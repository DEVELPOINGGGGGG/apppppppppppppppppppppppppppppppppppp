package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onNavigateToDownloader: () -> Unit,
    onTrackClick: (DownloadedTrack, List<DownloadedTrack>, Int) -> Unit,
    onScrollDirectionChange: (isScrollingDown: Boolean) -> Unit = {},
    onPasteMusicLink: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()

    // Clear focus on setup
    LaunchedEffect(Unit) {
        focusManager.clearFocus()
    }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    val tracks by viewModel.tracks.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val activeDownloads by DownloadStorageManager.activeDownloads.collectAsState()
    val animationLevel by AudioSettingsManager.animationLevel.collectAsState()

    var isSelectMode by remember { mutableStateOf(false) }
    val selectedTrackIds = remember { mutableStateListOf<String>() }

    var trackToRename by remember { mutableStateOf<DownloadedTrack?>(null) }
    var trackToDelete by remember { mutableStateOf<DownloadedTrack?>(null) }
    var trackDetailsToShow by remember { mutableStateOf<DownloadedTrack?>(null) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    val currentPlayingTrack by BackgroundAudioService.currentTrackState.collectAsState()
    val isPlaying by BackgroundAudioService.isPlayingState.collectAsState()

    val currentSort by viewModel.sortBy.collectAsState()

    // Removed Category Filter tracking
    
    val totalBytes = remember(tracks) {
        tracks.sumOf { it.fileSizeBytes }
    }
    val formattedTotalStorage = remember(totalBytes) {
        val mb = totalBytes / (1024.0 * 1024.0)
        if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }

    // Deep Dark OLED theme with rich midnight-indigo vertical gradient (zero lag)
    val darkGradient = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF070B14),
            Color(0xFF0F172A),
            Color(0xFF1E1B4B),
            Color(0xFF0F172A),
            Color(0xFF070B14)
        )
    )

    // Detect scroll direction on downloads list to hide/show bottom bar
    LaunchedEffect(listState) {
        var previousFirstVisibleItem = listState.firstVisibleItemIndex
        var previousFirstVisibleOffset = listState.firstVisibleItemScrollOffset
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (currentIndex, currentOffset) ->
                val isScrollingDown = if (currentIndex != previousFirstVisibleItem) {
                    currentIndex > previousFirstVisibleItem
                } else {
                    currentOffset > previousFirstVisibleOffset + 8
                }
                val isScrollingUp = if (currentIndex != previousFirstVisibleItem) {
                    currentIndex < previousFirstVisibleItem
                } else {
                    currentOffset < previousFirstVisibleOffset - 8
                }

                if (isScrollingDown) {
                    onScrollDirectionChange(true)
                } else if (isScrollingUp || currentIndex == 0) {
                    onScrollDirectionChange(false)
                }

                previousFirstVisibleItem = currentIndex
                previousFirstVisibleOffset = currentOffset
            }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(darkGradient)
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    focusManager.clearFocus()
                })
            }
            .testTag("downloads_screen")
    ) {
        // Background Animation controlled by Settings (LOW = very subtle, MED = standard, HIGH = super vibrant)
        DownloadsBackgroundAnimation(animationLevel = animationLevel)

        Column(modifier = Modifier.fillMaxSize()) {
            // Frosted Dark Glass Header Container
            Surface(
                color = Color(0xFFFFFFFF).copy(alpha = 0.05f),
                tonalElevation = 0.dp,
                shadowElevation = 4.dp,
                border = BorderStroke(1.dp, Color(0xFFFFFFFF).copy(alpha = 0.1f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Top Row: Title, Storage & Actions (Horizontally scrollable for small screens)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(end = 4.dp)
                        ) {
                            Text(
                                text = "Downloads",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = (-0.5).sp
                                ),
                                color = Color(0xFFF8FAFC)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFF1E293B).copy(alpha = 0.6f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "${tracks.size} • ${formattedTotalStorage.ifBlank { "0 B" }}",
                                    color = Color(0xFF38BDF8),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        // Select Mode toggle button - ALWAYS VISIBLE
                        Surface(
                            onClick = {
                                if (tracks.isEmpty()) {
                                    Toast.makeText(context, "No downloaded tracks to select", Toast.LENGTH_SHORT).show()
                                } else {
                                    isSelectMode = !isSelectMode
                                    if (!isSelectMode) selectedTrackIds.clear()
                                }
                            },
                            shape = CircleShape,
                            color = if (isSelectMode) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.1f),
                            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                            modifier = Modifier
                                .height(34.dp)
                                .testTag("select_mode_btn")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isSelectMode) Icons.Default.Close else Icons.Default.CheckCircle,
                                    contentDescription = "Select Mode",
                                    tint = if (isSelectMode) Color(0xFF090D16) else Color(0xFF38BDF8),
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (isSelectMode) "Done" else "Select",
                                    color = if (isSelectMode) Color(0xFF090D16) else Color(0xFFE2E8F0),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        // Sort Dropdown Button
                        Box {
                            Surface(
                                onClick = { showSortMenu = true },
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.1f),
                                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .height(34.dp)
                                    .testTag("sort_menu_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Sort,
                                        contentDescription = "Sort Options",
                                        tint = Color(0xFF38BDF8),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = when (currentSort) {
                                            DownloadsViewModel.SortOption.DATE_DESC -> "Newest"
                                            DownloadsViewModel.SortOption.DATE_ASC -> "Oldest"
                                            DownloadsViewModel.SortOption.TITLE_ASC -> "A-Z"
                                            DownloadsViewModel.SortOption.DURATION_DESC -> "Duration"
                                            DownloadsViewModel.SortOption.SIZE_DESC -> "Size"
                                        },
                                        color = Color(0xFFE2E8F0),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = null,
                                        tint = Color(0xFF94A3B8),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                                modifier = Modifier
                                    .background(Color(0xFF1E293B))
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(12.dp))
                            ) {
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.ArrowDownward, contentDescription = null, tint = Color(0xFF38BDF8)) },
                                    text = { Text("Newest First", color = Color(0xFFE2E8F0)) },
                                    onClick = { viewModel.setSortOption(DownloadsViewModel.SortOption.DATE_DESC); showSortMenu = false }
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.History, contentDescription = null, tint = Color(0xFF38BDF8)) },
                                    text = { Text("Oldest First", color = Color(0xFFE2E8F0)) },
                                    onClick = { viewModel.setSortOption(DownloadsViewModel.SortOption.DATE_ASC); showSortMenu = false }
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.SortByAlpha, contentDescription = null, tint = Color(0xFF38BDF8)) },
                                    text = { Text("Title (A-Z)", color = Color(0xFFE2E8F0)) },
                                    onClick = { viewModel.setSortOption(DownloadsViewModel.SortOption.TITLE_ASC); showSortMenu = false }
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.Timer, contentDescription = null, tint = Color(0xFF38BDF8)) },
                                    text = { Text("Longest Duration", color = Color(0xFFE2E8F0)) },
                                    onClick = { viewModel.setSortOption(DownloadsViewModel.SortOption.DURATION_DESC); showSortMenu = false }
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null, tint = Color(0xFF38BDF8)) },
                                    text = { Text("Largest Size", color = Color(0xFFE2E8F0)) },
                                    onClick = { viewModel.setSortOption(DownloadsViewModel.SortOption.SIZE_DESC); showSortMenu = false }
                                )
                            }
                        }

                        // Settings Button (Equalizer, Bass Boost, Sound Volume, Notifications, Updates)
                        Surface(
                            onClick = onOpenSettings,
                            shape = CircleShape,
                            color = Color(0xFF38BDF8).copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("settings_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "Settings",
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Compact Search Bar
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF131D31).copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, Color(0xFF1E293B)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Search tracks, artists...",
                                        color = Color(0xFF64748B),
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { viewModel.onSearchQueryChanged(it) },
                                    singleLine = true,
                                    textStyle = androidx.compose.ui.text.TextStyle(
                                        color = Color(0xFFF8FAFC),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    ),
                                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(0xFF38BDF8)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("downloads_search_input")
                                )
                            }
                            if (searchQuery.isNotBlank()) {
                                IconButton(
                                    onClick = { viewModel.onSearchQueryChanged("") },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear",
                                        tint = Color(0xFF94A3B8),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Removed Category Filter Chips
                }
            }

            // Active Downloads Banner
            if (activeDownloads.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    activeDownloads.values.forEach { item ->
                        val progressRatio = if (item.bytesTotal > 0L) {
                            (item.bytesDownloaded.toFloat() / item.bytesTotal.toFloat()).coerceIn(0f, 1f)
                        } else {
                            (item.progress / 100f).coerceIn(0f, 1f)
                        }

                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.4f)),
                            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("active_download_item_${item.downloadId}")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CloudDownload,
                                        contentDescription = "Downloading",
                                        tint = Color(0xFF38BDF8),
                                        modifier = Modifier.size(18.dp)
                                    )

                                    Spacer(modifier = Modifier.width(8.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = OverlayDownloadManager.decodeCleanText(item.title),
                                            color = Color(0xFFF8FAFC),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val boostText = if (item.threadsActive > 1) " • ⚡ ${item.threadsActive}x" else ""
                                        Text(
                                            text = "${item.progress}% • ${item.getFormattedEta()} • ${item.getFormattedProgressMb()}$boostText",
                                            color = Color(0xFF38BDF8),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            DownloadStorageManager.cancelDownload(context, item.downloadId)
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Cancel Download",
                                            tint = Color(0xFFF43F5E),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                // Progress Bar
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color(0xFF1E293B))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth(progressRatio)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(Color(0xFF38BDF8), Color(0xFF818CF8))
                                                )
                                            )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Track List or Modern Dark Empty State
            if (tracks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        shape = RoundedCornerShape(26.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A).copy(alpha = 0.95f)),
                        border = BorderStroke(1.5.dp, Color(0xFF1E293B)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                        modifier = Modifier.fillMaxWidth(0.92f)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(80.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(0xFF1E293B), Color(0xFF131D31))
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(40.dp)
                                )
                            }

                            Text(
                                text = if (searchQuery.isNotBlank()) "No Matching Tracks" else "Collection is Empty",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = (-0.3).sp
                                ),
                                color = Color(0xFFF8FAFC),
                                textAlign = TextAlign.Center
                            )

                            Text(
                                text = if (searchQuery.isNotBlank())
                                    "Try adjusting your search query or filters."
                                else
                                    "Search and download audio or video streams in Downloader to build your offline music collection.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFF94A3B8),
                                textAlign = TextAlign.Center,
                                lineHeight = 20.sp
                            )

                            Button(
                                onClick = onNavigateToDownloader,
                                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .fillMaxWidth(0.9f)
                                    .height(52.dp)
                                    .shadow(8.dp, CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(Color(0xFF38BDF8), Color(0xFF818CF8))
                                        ),
                                        CircleShape
                                    )
                                    .testTag("go_to_downloader_btn")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = null,
                                        tint = Color(0xFF090D16),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Open Web Downloader",
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF090D16),
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Box(modifier = Modifier.weight(1f)) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 10.dp, top = 4.dp, end = 10.dp, bottom = 80.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(items = tracks, key = { _, item -> item.id }) { index, track ->
                            val isCurrentlyPlayingThis = (currentPlayingTrack?.id == track.id)
                            val isSelected = selectedTrackIds.contains(track.id)
                            
                            DarkTrackCard(
                                track = track,
                                isCurrent = isCurrentlyPlayingThis,
                                isPlaying = isCurrentlyPlayingThis && isPlaying,
                                isSelectMode = isSelectMode,
                                isSelected = isSelected,
                                onSelectToggle = {
                                    if (isSelected) selectedTrackIds.remove(track.id) else selectedTrackIds.add(track.id)
                                },
                                onClick = {
                                    if (isSelectMode) {
                                        if (isSelected) selectedTrackIds.remove(track.id) else selectedTrackIds.add(track.id)
                                    } else {
                                        onTrackClick(track, tracks, index)
                                    }
                                },
                                onQuickPlayPause = {
                                    if (isCurrentlyPlayingThis) {
                                        BackgroundAudioService.togglePlayPause(context)
                                    } else {
                                        onTrackClick(track, tracks, index)
                                    }
                                },
                                onRename = { trackToRename = track },
                                onDelete = { trackToDelete = track },
                                onShare = { shareAudioFile(context, track) },
                                onDetails = { trackDetailsToShow = track }
                            )
                        }
                    }

                    // Floating Multi-Select Action Bar
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp)
                    ) {
                        AnimatedVisibility(
                            visible = isSelectMode && selectedTrackIds.isNotEmpty(),
                            enter = slideInVertically(initialOffsetY = { fullHeight -> fullHeight }) + fadeIn(),
                            exit = slideOutVertically(targetOffsetY = { fullHeight -> fullHeight }) + fadeOut()
                        ) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = Color(0xFF0F172A).copy(alpha = 0.96f),
                                border = BorderStroke(1.5.dp, Color(0xFFF43F5E)),
                                shadowElevation = 12.dp,
                                modifier = Modifier
                                    .fillMaxWidth(0.9f)
                                    .height(54.dp)
                            ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${selectedTrackIds.size} selected",
                                    color = Color(0xFFF8FAFC),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        selectedTrackIds.clear()
                                        selectedTrackIds.addAll(tracks.map { it.id })
                                    }) {
                                        Text("Select All", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }

                                    Button(
                                        onClick = { showBatchDeleteConfirm = true },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF43F5E)),
                                        shape = CircleShape
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Delete (${selectedTrackIds.size})", color = Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp)
                                    }
                                }
                            }
                            }
                        }
                    }
                }
            }
        }
    }

    // Rename Dialog
    trackToRename?.let { track ->
        RenameTrackDialog(
            track = track,
            onDismiss = { trackToRename = null },
            onConfirm = { newName ->
                viewModel.renameTrack(track, newName)
                trackToRename = null
            }
        )
    }

    // Single Track Delete Dialog
    trackToDelete?.let { track ->
        AlertDialog(
            onDismissRequest = { trackToDelete = null },
            containerColor = Color(0xFF0F172A),
            shape = RoundedCornerShape(20.dp),
            title = { Text("Delete Track?", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Black) },
            text = {
                Text(
                    "Are you sure you want to delete \"${track.title}\"? The local audio file will be permanently removed.",
                    color = Color(0xFF94A3B8)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteTrack(track)
                        trackToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF43F5E)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Delete Permanently", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { trackToDelete = null }) {
                    Text("Cancel", color = Color(0xFF38BDF8), fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    // Batch Delete Dialog
    if (showBatchDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            containerColor = Color(0xFF0F172A),
            shape = RoundedCornerShape(20.dp),
            title = { Text("Delete ${selectedTrackIds.size} Tracks?", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Black) },
            text = {
                Text(
                    "Are you sure you want to permanently delete all ${selectedTrackIds.size} selected songs? Physical storage files will be deleted.",
                    color = Color(0xFF94A3B8)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val tracksToDelete = tracks.filter { selectedTrackIds.contains(it.id) }
                        tracksToDelete.forEach { viewModel.deleteTrack(it) }
                        selectedTrackIds.clear()
                        isSelectMode = false
                        showBatchDeleteConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF43F5E)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Delete All Selected", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) {
                    Text("Cancel", color = Color(0xFF38BDF8), fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    // Track Details Dialog
    trackDetailsToShow?.let { track ->
        TrackDetailsDialog(
            track = track,
            onDismiss = { trackDetailsToShow = null },
            onShare = { shareAudioFile(context, track) }
        )
    }
}

/**
 * Modern Dark OLED Track Card with Spinning Vinyl Disc & Glowing Neon Visualizer
 */
@Composable
fun DarkTrackCard(
    track: DownloadedTrack,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isSelectMode: Boolean = false,
    isSelected: Boolean = false,
    onSelectToggle: () -> Unit = {},
    onClick: () -> Unit,
    onQuickPlayPause: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    onDetails: () -> Unit
) {
    val context = LocalContext.current
    var showMenu by remember { mutableStateOf(false) }
    var isPressed by remember { mutableStateOf(false) }

    // Touch scale spring animation
    val cardScale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = spring(stiffness = 400f, dampingRatio = 0.6f),
        label = "cardScale"
    )

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isCurrent) Color(0xFFFFFFFF).copy(alpha = 0.12f) else Color(0xFFFFFFFF).copy(alpha = 0.05f)
        ),
        border = BorderStroke(
            width = if (isCurrent) 1.5.dp else 1.dp,
            color = if (isCurrent) Color(0xFF38BDF8).copy(alpha = 0.85f) else Color(0xFFFFFFFF).copy(alpha = 0.1f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .scale(cardScale)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        tryAwaitRelease()
                        isPressed = false
                    },
                    onTap = { onClick() }
                )
            }
            .testTag("track_item_${track.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (isSelectMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onSelectToggle() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = Color(0xFF38BDF8),
                        uncheckedColor = Color(0xFF64748B)
                    )
                )
                Spacer(modifier = Modifier.width(4.dp))
            }

            // Spinning Vinyl Disc / Artwork Thumbnail with Quick Play Overlay
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1E293B))
                    .clickable { onQuickPlayPause() },
                contentAlignment = Alignment.Center
            ) {
                if (track.thumbnailUri.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(File(track.thumbnailUri).takeIf { it.exists() } ?: track.thumbnailUri)
                            .crossfade(true)
                            .build(),
                        contentDescription = "Thumbnail",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = if (isCurrent) Color(0xFF38BDF8) else Color(0xFF64748B),
                        modifier = Modifier.size(24.dp)
                    )
                }

                // Center Spindle Hole overlay for Vinyl LP look
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF090D16))
                        .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.6f), CircleShape)
                )

                if (isCurrent) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF090D16).copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isPlaying) {
                            AnimatedEqualizerBars()
                        } else {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Play",
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Track Details: Single clean column
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = OverlayDownloadManager.decodeCleanText(track.title),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (isCurrent) FontWeight.Black else FontWeight.Bold,
                        fontSize = 13.5.sp
                    ),
                    color = if (isCurrent) Color(0xFF38BDF8) else Color(0xFFF8FAFC),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val isMp4 = track.localFilePath.endsWith(".mp4", ignoreCase = true) ||
                        track.localFilePath.endsWith(".m4v", ignoreCase = true) ||
                        track.localFilePath.endsWith(".webm", ignoreCase = true)

                    Text(
                        text = OverlayDownloadManager.decodeCleanText(track.artist).ifBlank { if (isMp4) "Video" else "Audio Stream" },
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    Text(text = "•", color = Color(0xFF475569), fontSize = 10.sp)

                    Text(
                        text = track.formattedDuration,
                        color = Color(0xFF38BDF8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(text = "•", color = Color(0xFF475569), fontSize = 10.sp)

                    Text(
                        text = track.formattedSize,
                        color = Color(0xFFA78BFA),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Normal
                    )
                }
            }

            // Quick Play/Pause Action Button
            IconButton(
                onClick = onQuickPlayPause,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (isCurrent && isPlaying) Color(0xFF38BDF8).copy(alpha = 0.15f) else Color.White.copy(alpha = 0.05f))
            ) {
                Icon(
                    imageVector = if (isCurrent && isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isCurrent && isPlaying) "Pause" else "Play",
                    tint = if (isCurrent && isPlaying) Color(0xFF38BDF8) else Color(0xFFE2E8F0),
                    modifier = Modifier.size(20.dp)
                )
            }

            // Quick Context Menu
            Box {
                IconButton(
                    onClick = { showMenu = true },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "More Options",
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(20.dp)
                    )
                }

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                    modifier = Modifier
                        .background(Color(0xFF1E293B))
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0xFF334155), RoundedCornerShape(12.dp))
                ) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null, tint = Color(0xFF38BDF8)) },
                        text = { Text("Share Track", color = Color(0xFFF1F5F9), fontWeight = FontWeight.Medium) },
                        onClick = {
                            showMenu = false
                            onShare()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, tint = Color(0xFF38BDF8)) },
                        text = { Text("Rename", color = Color(0xFFF1F5F9), fontWeight = FontWeight.Medium) },
                        onClick = {
                            showMenu = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Info, contentDescription = null, tint = Color(0xFF38BDF8)) },
                        text = { Text("Track Details", color = Color(0xFFF1F5F9), fontWeight = FontWeight.Medium) },
                        onClick = {
                            showMenu = false
                            onDetails()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFF43F5E)) },
                        text = { Text("Delete Track", color = Color(0xFFF43F5E), fontWeight = FontWeight.Bold) },
                        onClick = {
                            showMenu = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

/**
 * Animated dancing visualizer for active playing track (single smooth phase animator)
 */
@Composable
fun AnimatedEqualizerBars() {
    val transition = rememberInfiniteTransition(label = "EqualizerAnimation")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    val bar1 = (11f + 7f * kotlin.math.sin(phase)).coerceIn(4f, 18f)
    val bar2 = (11f + 7f * kotlin.math.sin(phase + 1.6f)).coerceIn(4f, 18f)
    val bar3 = (11f + 7f * kotlin.math.sin(phase + 3.2f)).coerceIn(4f, 18f)
    val bar4 = (11f + 7f * kotlin.math.sin(phase + 4.8f)).coerceIn(4f, 18f)

    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier.height(20.dp)
    ) {
        Box(modifier = Modifier.width(2.5.dp).height(bar1.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xFF38BDF8)))
        Box(modifier = Modifier.width(2.5.dp).height(bar2.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xFF818CF8)))
        Box(modifier = Modifier.width(2.5.dp).height(bar3.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xFFF43F5E)))
        Box(modifier = Modifier.width(2.5.dp).height(bar4.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xFF38BDF8)))
    }
}

@Composable
fun RenameTrackDialog(
    track: DownloadedTrack,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var titleInput by remember { mutableStateOf(track.title) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F172A),
        shape = RoundedCornerShape(20.dp),
        title = { Text("Rename Track", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Black) },
        text = {
            OutlinedTextField(
                value = titleInput,
                onValueChange = { titleInput = it },
                label = { Text("Title", color = Color(0xFF38BDF8)) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color(0xFFF8FAFC),
                    unfocusedTextColor = Color(0xFFF8FAFC),
                    focusedBorderColor = Color(0xFF38BDF8),
                    unfocusedBorderColor = Color(0xFF334155),
                    focusedContainerColor = Color(0xFF1E293B),
                    unfocusedContainerColor = Color(0xFF131D31)
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(titleInput) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Save", color = Color(0xFF090D16), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Color(0xFF64748B))
            }
        }
    )
}

@Composable
fun TrackDetailsDialog(
    track: DownloadedTrack,
    onDismiss: () -> Unit,
    onShare: () -> Unit
) {
    val dateStr = SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault()).format(Date(track.downloadDate))

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F172A),
        shape = RoundedCornerShape(20.dp),
        title = { Text("Track Information", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Black) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailItem("Title", track.title)
                DetailItem("Artist", track.artist)
                DetailItem("Duration", track.formattedDuration)
                DetailItem("File Size", track.formattedSize)
                DetailItem("Downloaded Date", dateStr)
                DetailItem("Local Storage Path", track.localFilePath)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onShare()
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, tint = Color(0xFF090D16), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Share File", color = Color(0xFF090D16), fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = Color(0xFF64748B), fontWeight = FontWeight.Bold)
                }
            }
        }
    )
}

@Composable
fun DetailItem(label: String, value: String) {
    Column {
        Text(text = label, color = Color(0xFF64748B), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Text(text = value, color = Color(0xFFF1F5F9), fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

fun shareAudioFile(context: Context, track: DownloadedTrack) {
    try {
        val file = File(track.localFilePath)
        if (!file.exists()) return
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, track.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share Audio Track"))
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

@Composable
fun DownloadsBackgroundAnimation(animationLevel: AudioSettingsManager.AnimationLevel) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("downloads_background_animation_${animationLevel.name.lowercase()}")
    ) {
        when (animationLevel) {
            AudioSettingsManager.AnimationLevel.LOW -> {
                // VERY BIT LOW: Ultra-subtle, minimal dim ambient corner glow
                val infiniteTransition = rememberInfiniteTransition(label = "low_bg_anim")
                val subtleAlpha by infiniteTransition.animateFloat(
                    initialValue = 0.04f,
                    targetValue = 0.09f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(4500, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "low_alpha"
                )
                Box(
                    modifier = Modifier
                        .size(220.dp)
                        .align(Alignment.TopStart)
                        .background(
                            Brush.radialGradient(
                                listOf(Color(0xFF00C9FF).copy(alpha = subtleAlpha), Color.Transparent)
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .size(220.dp)
                        .align(Alignment.BottomEnd)
                        .background(
                            Brush.radialGradient(
                                listOf(Color(0xFFFF3366).copy(alpha = subtleAlpha * 0.8f), Color.Transparent)
                            )
                        )
                )
            }

            AudioSettingsManager.AnimationLevel.MED -> {
                // MED: Exactly as it was showing before (2 balanced radial neon accents)
                Box(
                    modifier = Modifier
                        .size(340.dp)
                        .align(Alignment.TopStart)
                        .background(Brush.radialGradient(listOf(Color(0x2E00C9FF), Color.Transparent)))
                )
                Box(
                    modifier = Modifier
                        .size(360.dp)
                        .align(Alignment.BottomEnd)
                        .background(Brush.radialGradient(listOf(Color(0x2EFF3366), Color.Transparent)))
                )
            }

            AudioSettingsManager.AnimationLevel.HIGH -> {
                // HIGH ("SO VERY MUCH"): Multi-layered animated floating neon orbs, pulsing cyber waves, and glowing particles
                val infiniteTransition = rememberInfiniteTransition(label = "high_bg_anim")
                val phase1 by infiniteTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(3200, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "high_phase1"
                )
                val phase2 by infiniteTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(2400, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "high_phase2"
                )
                val orbitAngle by infiniteTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(7000, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "high_orbit"
                )

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val rad = Math.toRadians(orbitAngle.toDouble())
                    val cosA = kotlin.math.cos(rad).toFloat()
                    val sinA = kotlin.math.sin(rad).toFloat()

                    // 1. Top-Left Electric Cyan Super-Orb
                    val orb1Center = Offset(
                        x = w * (0.18f + 0.15f * phase1),
                        y = h * (0.14f + 0.10f * phase2)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0x8800E5FF),
                                Color(0x4438BDF8),
                                Color.Transparent
                            ),
                            center = orb1Center,
                            radius = w * (0.62f + 0.12f * phase2)
                        ),
                        radius = w * (0.62f + 0.12f * phase2),
                        center = orb1Center
                    )

                    // 2. Bottom-Right Hot Magenta / Neon Rose Super-Orb
                    val orb2Center = Offset(
                        x = w * (0.82f - 0.16f * phase2),
                        y = h * (0.84f - 0.12f * phase1)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0x88FF1E56),
                                Color(0x44EC4899),
                                Color.Transparent
                            ),
                            center = orb2Center,
                            radius = w * (0.65f + 0.14f * phase1)
                        ),
                        radius = w * (0.65f + 0.14f * phase1),
                        center = orb2Center
                    )

                    // 3. Center Orbiting Violet / Indigo Cyber Core
                    val orb3Center = Offset(
                        x = w * 0.5f + cosA * (w * 0.22f),
                        y = h * 0.48f + sinA * (h * 0.16f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0x77A855F7),
                                Color(0x386366F1),
                                Color.Transparent
                            ),
                            center = orb3Center,
                            radius = w * (0.55f + 0.1f * phase1)
                        ),
                        radius = w * (0.55f + 0.1f * phase1),
                        center = orb3Center
                    )

                    // 4. Counter-Orbiting Emerald / Aqua Energy Pulse
                    val orb4Center = Offset(
                        x = w * 0.5f - sinA * (w * 0.28f),
                        y = h * 0.52f + cosA * (h * 0.20f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0x6610B981),
                                Color(0x3306B6D4),
                                Color.Transparent
                            ),
                            center = orb4Center,
                            radius = w * (0.45f + 0.1f * phase2)
                        ),
                        radius = w * (0.45f + 0.1f * phase2),
                        center = orb4Center
                    )

                    // 5. Expanding Sonic Equalizer Rings
                    val ringCenter = Offset(w * 0.5f, h * 0.5f)
                    drawCircle(
                        color = Color(0xFF38BDF8).copy(alpha = 0.22f * (1f - phase1)),
                        radius = w * (0.20f + 0.45f * phase1),
                        center = ringCenter,
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawCircle(
                        color = Color(0xFFEC4899).copy(alpha = 0.20f * (1f - phase2)),
                        radius = w * (0.15f + 0.50f * phase2),
                        center = ringCenter,
                        style = Stroke(width = 2.5.dp.toPx())
                    )

                    // 6. Floating Neon Spark Particles (12 dynamic glowing particles)
                    val particleColors = listOf(
                        Color(0xFF38BDF8),
                        Color(0xFFEC4899),
                        Color(0xFFA855F7),
                        Color(0xFF10B981),
                        Color(0xFFFBBF24)
                    )
                    for (i in 0 until 12) {
                        val angleOffset = Math.toRadians((orbitAngle * (1.2 + (i % 3) * 0.4) + i * 30).toDouble())
                        val px = (w * (0.12f + (i * 0.073f) % 0.78f) + kotlin.math.cos(angleOffset).toFloat() * 36f)
                        val py = (h * (0.10f + (i * 0.081f) % 0.82f) + kotlin.math.sin(angleOffset).toFloat() * 42f)
                        val pColor = particleColors[i % particleColors.size]
                        val pRadius = (4f + (i % 4) * 2.5f) * (0.75f + 0.45f * if (i % 2 == 0) phase1 else phase2)

                        drawCircle(
                            color = pColor.copy(alpha = 0.45f),
                            radius = pRadius * 2.2f,
                            center = Offset(px, py)
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.75f),
                            radius = pRadius * 0.6f,
                            center = Offset(px, py)
                        )
                    }
                }
            }
        }
    }
}

