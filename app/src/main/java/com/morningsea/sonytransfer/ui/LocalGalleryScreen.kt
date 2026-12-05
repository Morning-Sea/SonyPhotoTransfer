package com.morningsea.sonytransfer.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morningsea.sonytransfer.R
import com.morningsea.sonytransfer.local.LocalAlbumSummary
import com.morningsea.sonytransfer.local.LocalBrowseScope
import com.morningsea.sonytransfer.local.LocalDateSection
import com.morningsea.sonytransfer.local.LocalGalleryUiState
import com.morningsea.sonytransfer.local.LocalMediaFilter
import com.morningsea.sonytransfer.local.LocalMediaItem
import com.morningsea.sonytransfer.local.LocalSortOrder
import com.morningsea.sonytransfer.local.LocalGalleryOrganizer
import com.morningsea.sonytransfer.ptp.PhotoType
import com.morningsea.sonytransfer.storage.AppSettings
import com.morningsea.sonytransfer.storage.StorageMode
import com.morningsea.sonytransfer.transfer.formatFileSize
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalGalleryScreen(
    state: LocalGalleryUiState,
    settings: AppSettings,
    gridState: LazyGridState,
    bottomBarPadding: Dp,
    loadThumbnail: suspend (LocalMediaItem) -> Bitmap?,
    onSelectScope: (LocalBrowseScope) -> Unit,
    onFilterChange: (LocalMediaFilter) -> Unit,
    onSortChange: (LocalSortOrder) -> Unit,
    onToggleSelect: (String) -> Unit,
    onToggleDaySelect: (List<LocalMediaItem>) -> Unit,
    onSelectAllVisible: () -> Unit,
    onInvertSelection: () -> Unit,
    onClearSelection: () -> Unit,
    onOpenViewer: (String) -> Unit,
    onShareSelected: () -> Unit,
    onRequestDeleteSelected: () -> Unit,
    onRefresh: () -> Unit,
    onGoToTransfer: () -> Unit,
    onRequestStoragePermission: () -> Unit
) {
    val visibleItems = state.visibleItems
    val sections = state.sections
    val inSelectionMode = state.selectedIds.isNotEmpty()
    val totalSizeBytes = remember(state.allItems) {
        state.allItems.sumOf { it.fileSize.coerceAtLeast(0L) }
    }
    val selectedItems = remember(state.allItems, state.selectedIds) {
        state.allItems.filter { it.id in state.selectedIds }
    }
    val selectedSizeBytes = remember(selectedItems) {
        selectedItems.sumOf { it.fileSize.coerceAtLeast(0L) }
    }

    var showScopeSheet by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showSelectMenu by remember { mutableStateOf(false) }

    val topBarColor by animateColorAsState(
        targetValue = if (inSelectionMode) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = tween(200),
        label = "local_topbar_bg"
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (showScopeSheet) 180f else 0f,
        label = "scope_chevron"
    )

    val downloadFolderLabel = remember(settings) {
        if (settings.storageMode == StorageMode.SAF_TREE && !settings.safDisplayName.isNullOrBlank()) {
            settings.safDisplayName
        } else {
            settings.mediaStoreRelativePath
        }
    }

    val activeScopeTitle = when (val s = state.scope) {
        is LocalBrowseScope.DownloadFolder -> stringResource(R.string.local_scope_download_folder)
        is LocalBrowseScope.AllDeviceMedia -> stringResource(R.string.local_scope_all_device)
        is LocalBrowseScope.DeviceAlbum -> s.bucketName
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = topBarColor),
                    navigationIcon = {
                        if (inSelectionMode) {
                            IconButton(onClick = onClearSelection) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.action_clear_selection)
                                )
                            }
                        }
                    },
                    title = {
                        if (inSelectionMode) {
                            Text(
                                text = stringResource(
                                    R.string.selection_summary,
                                    selectedItems.size,
                                    formatFileSize(selectedSizeBytes)
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { showScopeSheet = true }
                                    .padding(vertical = 2.dp, horizontal = 2.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = activeScopeTitle,
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.width(2.dp))
                                    Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = stringResource(R.string.local_scope_picker_title),
                                        modifier = Modifier
                                            .size(22.dp)
                                            .graphicsLayer { rotationZ = chevronRotation }
                                    )
                                }
                                val sub = if (state.scope is LocalBrowseScope.DownloadFolder) {
                                    "$downloadFolderLabel · ${state.allItems.size} · ${formatFileSize(totalSizeBytes)}"
                                } else {
                                    stringResource(
                                        R.string.local_scope_summary,
                                        state.allItems.size,
                                        formatFileSize(totalSizeBytes)
                                    )
                                }
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        if (inSelectionMode) {
                            TextButton(onClick = onSelectAllVisible) {
                                Text(stringResource(R.string.action_select_all_short))
                            }
                            TextButton(onClick = onInvertSelection) {
                                Text(stringResource(R.string.action_invert_selection))
                            }
                        } else {
                            Box {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(
                                        Icons.Default.SwapVert,
                                        contentDescription = stringResource(R.string.local_sort_menu)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false }
                                ) {
                                    LocalSortOrderOption(
                                        label = stringResource(R.string.local_sort_date_desc),
                                        selected = state.sortOrder == LocalSortOrder.DATE_DESC,
                                        onClick = { showSortMenu = false; onSortChange(LocalSortOrder.DATE_DESC) }
                                    )
                                    LocalSortOrderOption(
                                        label = stringResource(R.string.local_sort_date_asc),
                                        selected = state.sortOrder == LocalSortOrder.DATE_ASC,
                                        onClick = { showSortMenu = false; onSortChange(LocalSortOrder.DATE_ASC) }
                                    )
                                    LocalSortOrderOption(
                                        label = stringResource(R.string.local_sort_size_desc),
                                        selected = state.sortOrder == LocalSortOrder.SIZE_DESC,
                                        onClick = { showSortMenu = false; onSortChange(LocalSortOrder.SIZE_DESC) }
                                    )
                                }
                            }
                            if (visibleItems.isNotEmpty()) {
                                Box {
                                    IconButton(onClick = { showSelectMenu = true }) {
                                        Icon(
                                            Icons.Default.Checklist,
                                            contentDescription = stringResource(R.string.action_select_menu)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showSelectMenu,
                                        onDismissRequest = { showSelectMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.action_select_all_visible)) },
                                            onClick = { showSelectMenu = false; onSelectAllVisible() }
                                        )
                                        if (sections.isNotEmpty()) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.local_select_latest_group)) },
                                                onClick = {
                                                    showSelectMenu = false
                                                    onToggleDaySelect(sections.first().items)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (state.isSafUnavailable && state.scope is LocalBrowseScope.DownloadFolder) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_storage_saf_invalid),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                LocalFilterChipBar(
                    items = state.allItems,
                    activeFilter = state.activeFilter,
                    onFilterChange = onFilterChange
                )

                PullToRefreshBox(
                    isRefreshing = state.isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.fillMaxSize()
                ) {
                    when {
                        state.isLoading && state.allItems.isEmpty() -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }

                        !state.hasStoragePermission && state.allItems.isEmpty() -> {
                            LocalEmptyActionPane(
                                icon = Icons.Default.FolderOpen,
                                title = stringResource(R.string.local_perm_required_title),
                                subtitle = stringResource(R.string.local_perm_required_desc),
                                primaryLabel = stringResource(R.string.perm_status_request),
                                onPrimaryClick = onRequestStoragePermission,
                                secondaryLabel = stringResource(R.string.local_scope_switch_action),
                                onSecondaryClick = { showScopeSheet = true }
                            )
                        }

                        state.allItems.isEmpty() -> {
                            LocalEmptyActionPane(
                                icon = Icons.Default.PhotoLibrary,
                                title = if (state.scope is LocalBrowseScope.DownloadFolder) {
                                    stringResource(R.string.local_empty_download_title)
                                } else {
                                    stringResource(R.string.local_empty_album_title)
                                },
                                subtitle = if (state.scope is LocalBrowseScope.DownloadFolder) {
                                    stringResource(R.string.local_empty_download_desc, downloadFolderLabel)
                                } else {
                                    stringResource(R.string.local_empty_album_desc)
                                },
                                primaryLabel = stringResource(R.string.local_empty_go_transfer),
                                onPrimaryClick = onGoToTransfer,
                                secondaryLabel = if (state.albums.isNotEmpty() || state.scope !is LocalBrowseScope.DownloadFolder) {
                                    stringResource(R.string.local_scope_switch_action)
                                } else null,
                                onSecondaryClick = { showScopeSheet = true }
                            )
                        }

                        visibleItems.isEmpty() -> {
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
                        }

                        else -> {
                            val bottomPad = if (inSelectionMode) 96.dp else bottomBarPadding + 14.dp
                            LazyVerticalGrid(
                                state = gridState,
                                columns = GridCells.Adaptive(minSize = 112.dp),
                                contentPadding = PaddingValues(start = 6.dp, end = 6.dp, bottom = bottomPad),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                sections.forEach { section ->
                                    if (section.dateKey.isNotEmpty() || section.representativeDate != null) {
                                        item(
                                            key = "local_hdr_${section.dateKey.ifEmpty { "unknown" }}",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            LocalDateSectionHeader(
                                                section = section,
                                                selectedIds = state.selectedIds,
                                                inSelectionMode = inSelectionMode,
                                                onToggleDay = { onToggleDaySelect(section.items) }
                                            )
                                        }
                                    }

                                    items(
                                        items = section.items,
                                        key = { it.id }
                                    ) { item ->
                                        val isSelected = item.id in state.selectedIds
                                        LocalPhotoGridTile(
                                            item = item,
                                            isSelected = isSelected,
                                            inSelectionMode = inSelectionMode,
                                            loadThumbnail = loadThumbnail,
                                            onTapBody = {
                                                if (inSelectionMode) {
                                                    onToggleSelect(item.id)
                                                } else {
                                                    onOpenViewer(item.id)
                                                }
                                            },
                                            onLongPress = { onToggleSelect(item.id) },
                                            onToggleCheckbox = { onToggleSelect(item.id) },
                                            onQuickPreview = { onOpenViewer(item.id) },
                                            modifier = Modifier.animateItem(
                                                fadeInSpec = tween(180),
                                                fadeOutSpec = tween(160),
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
        }

        // Contextual multi-select action bar sliding up seamlessly in place of the hidden NavigationBar
        AnimatedVisibility(
            visible = inSelectionMode,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(tween(180)),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 6.dp,
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = onShareSelected,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Share, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.local_action_share_count, selectedItems.size))
                    }
                    Button(
                        onClick = onRequestDeleteSelected,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.local_action_delete_count, selectedItems.size))
                    }
                }
            }
        }
    }

    // DJI-style Album / Folder Scope Picker Sheet
    if (showScopeSheet) {
        ModalBottomSheet(onDismissRequest = { showScopeSheet = false }) {
            LocalScopePickerSheetContent(
                activeScope = state.scope,
                downloadFolderLabel = downloadFolderLabel,
                albums = state.albums,
                onSelect = { next ->
                    showScopeSheet = false
                    onSelectScope(next)
                }
            )
        }
    }
}

@Composable
private fun LocalSortOrderOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = {
            if (selected) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        },
        onClick = onClick
    )
}

@Composable
private fun LocalFilterChipBar(
    items: List<LocalMediaItem>,
    activeFilter: LocalMediaFilter,
    onFilterChange: (LocalMediaFilter) -> Unit
) {
    val jpgCount = remember(items) { items.count { it.photoType == PhotoType.JPEG } }
    val rawCount = remember(items) { items.count { it.photoType == PhotoType.RAW } }
    val vidCount = remember(items) { items.count { it.photoType == PhotoType.VIDEO } }

    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            FilterChip(
                selected = activeFilter == LocalMediaFilter.ALL,
                onClick = { onFilterChange(LocalMediaFilter.ALL) },
                label = { Text(stringResource(R.string.filter_all, items.size)) }
            )
        }
        if (jpgCount > 0) {
            item {
                FilterChip(
                    selected = activeFilter == LocalMediaFilter.JPEG,
                    onClick = { onFilterChange(LocalMediaFilter.JPEG) },
                    label = { Text(stringResource(R.string.filter_jpg, jpgCount)) }
                )
            }
        }
        if (rawCount > 0) {
            item {
                FilterChip(
                    selected = activeFilter == LocalMediaFilter.RAW,
                    onClick = { onFilterChange(LocalMediaFilter.RAW) },
                    label = { Text(stringResource(R.string.filter_raw, rawCount)) }
                )
            }
        }
        if (vidCount > 0) {
            item {
                FilterChip(
                    selected = activeFilter == LocalMediaFilter.VIDEO,
                    onClick = { onFilterChange(LocalMediaFilter.VIDEO) },
                    label = { Text(stringResource(R.string.filter_video, vidCount)) }
                )
            }
        }
    }
}

@Composable
private fun LocalDateSectionHeader(
    section: LocalDateSection,
    selectedIds: Set<String>,
    inSelectionMode: Boolean,
    onToggleDay: () -> Unit
) {
    val allDaySelected = section.items.isNotEmpty() && section.items.all { it.id in selectedIds }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 4.dp, top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = formatLocalSectionDate(section.representativeDate),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.date_group_count, section.items.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (inSelectionMode) {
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
}

@Composable
private fun formatLocalSectionDate(date: Date?): String {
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
private fun LocalPhotoGridTile(
    item: LocalMediaItem,
    isSelected: Boolean,
    inSelectionMode: Boolean,
    loadThumbnail: suspend (LocalMediaItem) -> Bitmap?,
    onTapBody: () -> Unit,
    onLongPress: () -> Unit,
    onToggleCheckbox: () -> Unit,
    onQuickPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val thumb by produceState<Bitmap?>(initialValue = null, key1 = item.id, key2 = item.fileSize) {
        value = loadThumbnail(item)
    }

    val imageAlpha by animateFloatAsState(
        targetValue = if (thumb != null) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "thumb_fade"
    )
    val insetPadding by animateDpAsState(targetValue = if (isSelected) 7.dp else 2.dp, label = "local_inset")
    val cornerRadius by animateDpAsState(targetValue = if (isSelected) 12.dp else 6.dp, label = "local_corner")
    val shape = RoundedCornerShape(cornerRadius)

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
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                }
            )
    ) {
        val bmp = thumb
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = imageAlpha }
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (item.isVideo) Icons.Default.Videocam else Icons.Default.PhotoLibrary,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.size(30.dp)
                )
            }
        }

        // Top-left type highlight (RAW badge or 4K badge — clean minimal chrome on JPG)
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (item.photoType == PhotoType.RAW) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "RAW",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            } else if (item.is4K) {
                Surface(
                    color = Color.Black.copy(alpha = 0.68f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "4K",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // Top-right selection badge (shown softly in normal mode only on selection, or crisp circle in selection mode)
        AnimatedVisibility(
            visible = inSelectionMode || isSelected,
            enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.7f, animationSpec = spring(stiffness = Spring.StiffnessMedium)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .clickable(onClick = onToggleCheckbox)
                .padding(6.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f),
                modifier = Modifier
                    .size(24.dp)
                    .border(
                        width = 1.5.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.9f),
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

        // Bottom metadata bar for videos or quick-preview icon in selection mode
        if (item.isVideo || inSelectionMode) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))
                    )
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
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
                } else {
                    Spacer(Modifier.width(1.dp))
                }

                if (item.isVideo) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.68f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(11.dp)
                            )
                            if (item.durationMs > 0L) {
                                Spacer(Modifier.width(2.dp))
                                Text(
                                    text = LocalGalleryOrganizer.formatVideoDuration(item.durationMs),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalScopePickerSheetContent(
    activeScope: LocalBrowseScope,
    downloadFolderLabel: String,
    albums: List<LocalAlbumSummary>,
    onSelect: (LocalBrowseScope) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 16.dp)
    ) {
        Text(
            text = stringResource(R.string.local_scope_picker_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
        )

        ScopeSheetRow(
            icon = Icons.Default.Folder,
            title = stringResource(R.string.local_scope_download_folder),
            subtitle = downloadFolderLabel,
            badgeText = stringResource(R.string.local_scope_default_badge),
            selected = activeScope is LocalBrowseScope.DownloadFolder,
            onClick = { onSelect(LocalBrowseScope.DownloadFolder) }
        )

        ScopeSheetRow(
            icon = Icons.Default.Collections,
            title = stringResource(R.string.local_scope_all_device),
            subtitle = stringResource(R.string.local_scope_all_device_desc),
            badgeText = null,
            selected = activeScope is LocalBrowseScope.AllDeviceMedia,
            onClick = { onSelect(LocalBrowseScope.AllDeviceMedia) }
        )

        if (albums.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )
            Text(
                text = stringResource(R.string.local_scope_device_albums),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth()
            ) {
                items(albums, key = { it.bucketId }) { album ->
                    val isSelected = activeScope is LocalBrowseScope.DeviceAlbum &&
                        activeScope.bucketId == album.bucketId
                    ScopeSheetRow(
                        icon = Icons.Default.PhotoLibrary,
                        title = album.bucketName,
                        subtitle = stringResource(R.string.date_group_count, album.count),
                        badgeText = null,
                        selected = isSelected,
                        onClick = {
                            onSelect(LocalBrowseScope.DeviceAlbum(album.bucketId, album.bucketName))
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ScopeSheetRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    badgeText: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!badgeText.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun LocalEmptyActionPane(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    secondaryLabel: String? = null,
    onSecondaryClick: () -> Unit = {}
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(64.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!secondaryLabel.isNullOrBlank()) {
                        FilledTonalButton(
                            onClick = onSecondaryClick,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(secondaryLabel)
                        }
                    }
                    Button(
                        onClick = onPrimaryClick,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(primaryLabel)
                    }
                }
            }
        }
    }
}
