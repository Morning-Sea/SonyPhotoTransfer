package com.morningsea.sonytransfer.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morningsea.sonytransfer.R
import com.morningsea.sonytransfer.TransferStatus
import com.morningsea.sonytransfer.UiState
import com.morningsea.sonytransfer.ptp.ContentItem
import com.morningsea.sonytransfer.ptp.PhotoType
import com.morningsea.sonytransfer.transfer.DateSection
import com.morningsea.sonytransfer.transfer.GalleryFilter
import com.morningsea.sonytransfer.transfer.GalleryOrganizer
import com.morningsea.sonytransfer.transfer.formatFileSize
import com.morningsea.sonytransfer.transfer.formatTransferSpeed
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    state: UiState,
    gridState: LazyGridState = rememberLazyGridState(),
    bottomBarPadding: Dp = 0.dp,
    loadThumbnail: suspend (ContentItem) -> Bitmap?,
    formatEta: (Long?) -> String,
    onFilterChange: (GalleryFilter) -> Unit,
    onToggleSelect: (ContentItem) -> Unit,
    onToggleDaySelect: (List<ContentItem>) -> Unit,
    onSelectUndownloaded: () -> Unit,
    onSelectAllVisible: () -> Unit,
    onSelectByType: (PhotoType) -> Unit,
    onInvertSelection: () -> Unit,
    onClearSelection: () -> Unit,
    onOpenViewer: (Int) -> Unit,
    onStartTransfer: () -> Unit,
    onOpenTransferSheet: () -> Unit,
    onResumeLastSession: () -> Unit,
    onDismissPendingBanner: () -> Unit,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit
) {
    val filteredItems = remember(state.contents, state.activeFilter, state.downloadedFingerprints) {
        GalleryOrganizer.filterItems(state.contents, state.activeFilter, state.downloadedFingerprints)
    }
    val dateSections = remember(filteredItems) {
        GalleryOrganizer.groupByDate(filteredItems)
    }
    val indexLookup = remember(filteredItems) {
        filteredItems.mapIndexed { idx, item -> item.fingerprint to idx }.toMap()
    }

    val inSelectionMode = state.selectedFingerprints.isNotEmpty()
    val hasMiniBar = state.transferTasks.isNotEmpty() && !state.isTransferSheetVisible
    val selectedSizeBytes = remember(state.contents, state.selectedFingerprints) {
        state.contents
            .filter { it.fingerprint in state.selectedFingerprints }
            .sumOf { it.fileSize.coerceAtLeast(0L) }
    }
    val topBarContainer by animateColorAsState(
        targetValue = if (inSelectionMode) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = tween(200),
        label = "camera_gallery_topbar"
    )

    var showSelectMenu by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    if (inSelectionMode) {
                        Text(
                            text = stringResource(
                                R.string.selection_summary,
                                state.selectedFingerprints.size,
                                formatFileSize(selectedSizeBytes)
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Column {
                            Text(
                                text = state.cameraModelName.ifBlank { stringResource(R.string.app_name) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(
                                    R.string.status_connected_summary,
                                    state.contents.size,
                                    state.cameraIp
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    if (inSelectionMode) {
                        IconButton(onClick = onClearSelection) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_clear_selection))
                        }
                    } else {
                        IconButton(onClick = onDisconnect) {
                            Icon(Icons.Default.LinkOff, contentDescription = stringResource(R.string.action_disconnect))
                        }
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showSelectMenu = true }) {
                            Icon(Icons.Default.Checklist, contentDescription = stringResource(R.string.action_select_menu))
                        }
                        DropdownMenu(
                            expanded = showSelectMenu,
                            onDismissRequest = { showSelectMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_select_undownloaded)) },
                                onClick = { showSelectMenu = false; onSelectUndownloaded() }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_select_all_visible)) },
                                onClick = { showSelectMenu = false; onSelectAllVisible() }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_select_jpg)) },
                                onClick = { showSelectMenu = false; onSelectByType(PhotoType.JPEG) }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_select_raw)) },
                                onClick = { showSelectMenu = false; onSelectByType(PhotoType.RAW) }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_select_video)) },
                                onClick = { showSelectMenu = false; onSelectByType(PhotoType.VIDEO) }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_invert_selection)) },
                                onClick = { showSelectMenu = false; onInvertSelection() }
                            )
                            if (inSelectionMode) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_clear_selection)) },
                                    onClick = { showSelectMenu = false; onClearSelection() }
                                )
                            }
                        }
                    }
                    if (!inSelectionMode) {
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_refresh))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = topBarContainer)
            )
        },
        bottomBar = {
            Column(
                modifier = if (inSelectionMode) {
                    Modifier.navigationBarsPadding()
                } else {
                    Modifier.padding(bottom = bottomBarPadding)
                }
            ) {
                AnimatedVisibility(visible = hasMiniBar) {
                    TransferMiniBar(
                        state = state,
                        formatEta = formatEta,
                        onClick = onOpenTransferSheet
                    )
                }
                AnimatedVisibility(
                    visible = inSelectionMode,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(tween(180)),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(150))
                ) {
                    GalleryBottomActionBar(
                        selectedCount = state.selectedFingerprints.size,
                        selectedSizeBytes = selectedSizeBytes,
                        undownloadedCount = state.contents.count { it.fingerprint !in state.downloadedFingerprints },
                        onSelectUndownloaded = onSelectUndownloaded,
                        onStartTransfer = onStartTransfer
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Unfinished transfer resume banner from a previous disconnected session
            AnimatedVisibility(visible = state.pendingResumeItems.isNotEmpty() && !state.isTransferring) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.pending_resume_banner, state.pendingResumeItems.size),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismissPendingBanner) {
                            Text(stringResource(R.string.pending_dismiss_action))
                        }
                        FilledTonalButton(onClick = onResumeLastSession) {
                            Text(stringResource(R.string.pending_resume_action))
                        }
                    }
                }
            }

            // Filter chip bar
            GalleryFilterBar(
                contents = state.contents,
                downloadedFingerprints = state.downloadedFingerprints,
                activeFilter = state.activeFilter,
                onFilterChange = onFilterChange
            )

            // Date-grouped photo grid
            if (filteredItems.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.empty_filter_result),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 112.dp),
                    contentPadding = PaddingValues(start = 6.dp, end = 6.dp, bottom = 14.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    dateSections.forEach { section ->
                        item(
                            key = "header_${section.dateKey.ifEmpty { "unknown" }}",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            DateSectionHeader(
                                section = section,
                                selectedFingerprints = state.selectedFingerprints,
                                downloadedFingerprints = state.downloadedFingerprints,
                                onToggleDay = { onToggleDaySelect(section.items) }
                            )
                        }

                        items(
                            items = section.items,
                            key = { item -> "${item.handle}_${item.fingerprint}" }
                        ) { item ->
                            val isSelected = item.fingerprint in state.selectedFingerprints
                            val isDownloaded = item.fingerprint in state.downloadedFingerprints
                            val viewerIdx = indexLookup[item.fingerprint] ?: 0
                            PhotoGridTile(
                                item = item,
                                isSelected = isSelected,
                                isDownloaded = isDownloaded,
                                inSelectionMode = inSelectionMode,
                                loadThumbnail = loadThumbnail,
                                onTapBody = {
                                    if (inSelectionMode) onToggleSelect(item) else onOpenViewer(viewerIdx)
                                },
                                onLongPress = { onToggleSelect(item) },
                                onToggleCheckbox = { onToggleSelect(item) },
                                onQuickPreview = { onOpenViewer(viewerIdx) },
                                modifier = Modifier.animateItem(
                                    placementSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryFilterBar(
    contents: List<ContentItem>,
    downloadedFingerprints: Set<String>,
    activeFilter: GalleryFilter,
    onFilterChange: (GalleryFilter) -> Unit
) {
    val newCount = remember(contents, downloadedFingerprints) {
        contents.count { it.fingerprint !in downloadedFingerprints }
    }
    val jpgCount = remember(contents) { contents.count { it.photoType == PhotoType.JPEG } }
    val rawCount = remember(contents) { contents.count { it.photoType == PhotoType.RAW } }
    val vidCount = remember(contents) { contents.count { it.photoType == PhotoType.VIDEO } }

    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            FilterChip(
                selected = activeFilter == GalleryFilter.ALL,
                onClick = { onFilterChange(GalleryFilter.ALL) },
                label = { Text(stringResource(R.string.filter_all, contents.size)) }
            )
        }
        item {
            FilterChip(
                selected = activeFilter == GalleryFilter.UNDOWNLOADED,
                onClick = { onFilterChange(GalleryFilter.UNDOWNLOADED) },
                label = { Text(stringResource(R.string.filter_undownloaded, newCount)) }
            )
        }
        if (jpgCount > 0) {
            item {
                FilterChip(
                    selected = activeFilter == GalleryFilter.JPEG,
                    onClick = { onFilterChange(GalleryFilter.JPEG) },
                    label = { Text(stringResource(R.string.filter_jpg, jpgCount)) }
                )
            }
        }
        if (rawCount > 0) {
            item {
                FilterChip(
                    selected = activeFilter == GalleryFilter.RAW,
                    onClick = { onFilterChange(GalleryFilter.RAW) },
                    label = { Text(stringResource(R.string.filter_raw, rawCount)) }
                )
            }
        }
        if (vidCount > 0) {
            item {
                FilterChip(
                    selected = activeFilter == GalleryFilter.VIDEO,
                    onClick = { onFilterChange(GalleryFilter.VIDEO) },
                    label = { Text(stringResource(R.string.filter_video, vidCount)) }
                )
            }
        }
    }
}

@Composable
private fun DateSectionHeader(
    section: DateSection,
    selectedFingerprints: Set<String>,
    downloadedFingerprints: Set<String>,
    onToggleDay: () -> Unit
) {
    val allDaySelected = section.items.isNotEmpty() &&
        section.items.all { it.fingerprint in selectedFingerprints }
    val savedInDay = section.items.count { it.fingerprint in downloadedFingerprints }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 4.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = formatLocalizedSectionDate(section.representativeDate),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            val subtitle = buildString {
                append(stringResource(R.string.date_group_count, section.items.size))
                if (savedInDay > 0) {
                    append(" · ")
                    append(stringResource(R.string.date_group_downloaded, savedInDay))
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        TextButton(onClick = onToggleDay) {
            Icon(
                imageVector = if (allDaySelected) Icons.Default.CheckCircle else Icons.Default.Checklist,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (allDaySelected) stringResource(R.string.deselect_day)
                else stringResource(R.string.select_day)
            )
        }
    }
}

@Composable
private fun formatLocalizedSectionDate(date: Date?): String {
    if (date == null) return stringResource(R.string.date_unknown)
    val todayCal = Calendar.getInstance()
    val targetCal = Calendar.getInstance().apply { time = date }
    val fmt = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()) }
    val formatted = fmt.format(date)

    val sameYear = todayCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR)
    val dayDiff = todayCal.get(Calendar.DAY_OF_YEAR) - targetCal.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> "${stringResource(R.string.date_today)} · $formatted"
        sameYear && dayDiff == 1 -> "${stringResource(R.string.date_yesterday)} · $formatted"
        else -> formatted
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhotoGridTile(
    item: ContentItem,
    isSelected: Boolean,
    isDownloaded: Boolean,
    inSelectionMode: Boolean,
    loadThumbnail: suspend (ContentItem) -> Bitmap?,
    onTapBody: () -> Unit,
    onLongPress: () -> Unit,
    onToggleCheckbox: () -> Unit,
    onQuickPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    val thumb by produceState<Bitmap?>(initialValue = null, key1 = item.fingerprint) {
        value = loadThumbnail(item)
    }

    val insetPadding by animateDpAsState(targetValue = if (isSelected) 6.dp else 2.dp, label = "inset")
    val cornerRadius by animateDpAsState(targetValue = if (isSelected) 14.dp else 8.dp, label = "corner")
    val shape = RoundedCornerShape(cornerRadius)

    val (badgeBg, badgeLabel) = when (item.photoType) {
        PhotoType.JPEG -> MaterialTheme.colorScheme.secondaryContainer to "JPG"
        PhotoType.RAW -> MaterialTheme.colorScheme.tertiaryContainer to "RAW"
        PhotoType.VIDEO -> MaterialTheme.colorScheme.primaryContainer to "VID"
        PhotoType.OTHER -> MaterialTheme.colorScheme.surfaceVariant to "FILE"
    }
    val badgeFg = when (item.photoType) {
        PhotoType.JPEG -> MaterialTheme.colorScheme.onSecondaryContainer
        PhotoType.RAW -> MaterialTheme.colorScheme.onTertiaryContainer
        PhotoType.VIDEO -> MaterialTheme.colorScheme.onPrimaryContainer
        PhotoType.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .padding(insetPadding)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(
                if (isSelected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, shape)
                else Modifier
            )
            .combinedClickable(
                onClick = onTapBody,
                onLongClick = onLongPress
            )
    ) {
        val bmp = thumb
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.filename,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (item.photoType == PhotoType.VIDEO) Icons.Default.Videocam else Icons.Default.PhotoLibrary,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(30.dp)
                )
            }
        }

        // Gentle dark dimming overlay for downloaded items (preserves natural photo colors)
        if (isDownloaded && !isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.34f))
            )
        }

        // Top-left format badge + compact downloaded pill (never obstructs subject center)
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = badgeBg.copy(alpha = 0.92f),
                shape = RoundedCornerShape(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    if (item.photoType == PhotoType.VIDEO) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = badgeFg,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                    Text(
                        text = badgeLabel,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeFg
                    )
                }
            }
            if (isDownloaded) {
                Surface(
                    color = Color.Black.copy(alpha = 0.62f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            Icons.Default.CloudDone,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(10.dp)
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            text = stringResource(R.string.badge_downloaded),
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White
                        )
                    }
                }
            }
        }

        // Top-right direct selection circle
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .clickable(onClick = onToggleCheckbox)
                .padding(6.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = if (isSelected) MaterialTheme.colorScheme.primary
                else Color.Black.copy(alpha = 0.42f),
                modifier = Modifier
                    .size(24.dp)
                    .border(
                        width = 1.5.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f),
                        shape = CircleShape
                    )
            ) {
                if (isSelected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(3.dp)
                    )
                }
            }
        }

        // Bottom info gradient (filename + size + quick preview button in selection mode)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)))
                )
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.filename,
                    fontSize = 9.sp,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Medium
                )
                if (item.fileSize > 0L) {
                    Text(
                        text = formatFileSize(item.fileSize),
                        fontSize = 8.sp,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                }
            }
            if (inSelectionMode) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier
                        .size(22.dp)
                        .clickable(onClick = onQuickPreview)
                ) {
                    Icon(
                        Icons.Default.Fullscreen,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.padding(3.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TransferMiniBar(
    state: UiState,
    formatEta: (Long?) -> String,
    onClick: () -> Unit
) {
    val completed = state.transferTasks.count { it.status == TransferStatus.COMPLETED }
    val total = state.transferTasks.size
    val remaining = state.transferTasks.count {
        it.status == TransferStatus.QUEUED || it.status == TransferStatus.PAUSED || it.status == TransferStatus.FAILED
    }
    val active = state.transferTasks.firstOrNull {
        it.status == TransferStatus.DOWNLOADING || it.status == TransferStatus.RECONNECTING
    }

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = when {
                        state.isTransferring && state.reconnectAttempt > 0 ->
                            stringResource(R.string.transfer_title_reconnecting, completed, total)
                        state.isTransferring ->
                            stringResource(
                                R.string.transfer_mini_bar,
                                completed,
                                total,
                                formatTransferSpeed(state.overallSpeedBytesPerSec),
                                formatEta(state.overallEtaSeconds)
                            )
                        remaining > 0 -> stringResource(R.string.transfer_mini_paused, remaining)
                        else -> stringResource(R.string.transfer_mini_done, completed, total)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.Default.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (state.isTransferring && active != null) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { active.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            }
        }
    }
}

@Composable
private fun GalleryBottomActionBar(
    selectedCount: Int,
    selectedSizeBytes: Long,
    undownloadedCount: Int,
    onSelectUndownloaded: () -> Unit,
    onStartTransfer: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (selectedCount > 0) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.selection_summary, selectedCount, formatFileSize(selectedSizeBytes)),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(12.dp))
                Button(
                    onClick = onStartTransfer,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_transfer, selectedCount))
                }
            } else {
                Text(
                    text = stringResource(R.string.selection_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (undownloadedCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = onSelectUndownloaded,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(stringResource(R.string.action_select_undownloaded))
                    }
                }
            }
        }
    }
}
