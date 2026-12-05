package com.morningsea.sonytransfer.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morningsea.sonytransfer.PreviewState
import com.morningsea.sonytransfer.R
import com.morningsea.sonytransfer.codec.RawDecodeQuality
import com.morningsea.sonytransfer.codec.RawDecoderEngine
import com.morningsea.sonytransfer.local.LocalGalleryOrganizer
import com.morningsea.sonytransfer.local.LocalMediaItem
import com.morningsea.sonytransfer.ptp.PhotoType
import com.morningsea.sonytransfer.transfer.formatFileSize

private data class RawUpgradeState(
    val isDecoding: Boolean = false,
    val hdBitmap: Bitmap? = null
)

/**
 * Full-screen offline local photo, Sony `.ARW` RAW, and video viewer/launcher.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LocalPhotoViewerScreen(
    items: List<LocalMediaItem>,
    viewerItemId: String,
    isVideoPackInstalled: Boolean = false,
    preferExtensionVideoPlayer: Boolean = true,
    isRawPackInstalled: Boolean = false,
    rawDecodeQuality: RawDecodeQuality = RawDecodeQuality.BALANCED_HD,
    loadThumbnail: suspend (LocalMediaItem) -> Bitmap?,
    loadFullPreview: suspend (LocalMediaItem) -> PreviewState,
    onPlayWithExtension: (LocalMediaItem) -> Unit = {},
    onOpenExtensionManager: () -> Unit = {},
    onCurrentItemChanged: (String) -> Unit = {},
    onRequestDelete: (LocalMediaItem) -> Unit,
    onShare: (LocalMediaItem) -> Unit,
    onShowMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val context = LocalContext.current
    val targetIdx = remember(items, viewerItemId) {
        items.indexOfFirst { it.id == viewerItemId }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(initialPage = targetIdx, pageCount = { items.size })

    LaunchedEffect(viewerItemId, items.size) {
        val idx = items.indexOfFirst { it.id == viewerItemId }
        if (idx >= 0 && idx != pagerState.currentPage && idx < items.size) {
            pagerState.scrollToPage(idx)
        }
    }

    val currentItem = items[pagerState.currentPage.coerceIn(0, items.lastIndex)]
    LaunchedEffect(currentItem.id) {
        onCurrentItemChanged(currentItem.id)
    }
    var showChrome by remember { mutableStateOf(true) }
    var dismissDragProgress by remember { mutableFloatStateOf(0f) }
    var showExifSheet by remember { mutableStateOf(false) }
    var currentPreviewState by remember(currentItem.id) {
        mutableStateOf(PreviewState(isLoading = !currentItem.isVideo))
    }
    var currentRawHdActive by remember(currentItem.id) { mutableStateOf(false) }

    val backdropAlpha = (1f - dismissDragProgress * 0.72f).coerceIn(0.25f, 1f)
    val overlayVisible = showChrome && dismissDragProgress < 0.05f
    val chooserTitle = stringResource(R.string.local_open_with_chooser)
    val noAppMsg = stringResource(R.string.local_no_external_app)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = backdropAlpha))
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val pageItem = items[page]
            val thumb by produceState<Bitmap?>(null, pageItem.id, pageItem.fileSize) {
                value = loadThumbnail(pageItem)
            }
            val preview by produceState(
                initialValue = PreviewState(isLoading = !pageItem.isVideo),
                key1 = pageItem.id,
                key2 = pageItem.fileSize
            ) {
                value = loadFullPreview(pageItem)
            }

            val rawUpgrade by produceState(
                initialValue = RawUpgradeState(),
                key1 = pageItem.id,
                key2 = isRawPackInstalled,
                key3 = rawDecodeQuality
            ) {
                if (isRawPackInstalled && pageItem.photoType == PhotoType.RAW && !pageItem.isVideo) {
                    value = RawUpgradeState(isDecoding = true, hdBitmap = null)
                    val decoded = RawDecoderEngine.decodeUri(
                        context = context,
                        uri = Uri.parse(pageItem.uriString),
                        knownSize = pageItem.fileSize,
                        quality = rawDecodeQuality
                    )
                    value = RawUpgradeState(isDecoding = false, hdBitmap = decoded)
                } else {
                    value = RawUpgradeState(isDecoding = false, hdBitmap = null)
                }
            }

            if (page == pagerState.currentPage) {
                LaunchedEffect(preview) {
                    currentPreviewState = preview
                }
                LaunchedEffect(rawUpgrade.hdBitmap) {
                    currentRawHdActive = rawUpgrade.hdBitmap != null
                }
            }

            if (pageItem.isVideo) {
                val launchExternalDefault = {
                    val launched = openMediaExternally(
                        context = context,
                        uriString = pageItem.uriString,
                        mimeType = pageItem.mimeType,
                        forceChooser = false,
                        chooserTitle = chooserTitle
                    )
                    if (!launched) {
                        val chosen = openMediaExternally(
                            context = context,
                            uriString = pageItem.uriString,
                            mimeType = pageItem.mimeType,
                            forceChooser = true,
                            chooserTitle = chooserTitle
                        )
                        if (!chosen) onShowMessage(noAppMsg)
                    }
                }
                val launchExternalChooser = {
                    val chosen = openMediaExternally(
                        context = context,
                        uriString = pageItem.uriString,
                        mimeType = pageItem.mimeType,
                        forceChooser = true,
                        chooserTitle = chooserTitle
                    )
                    if (!chosen) onShowMessage(noAppMsg)
                }

                LocalVideoPageContent(
                    item = pageItem,
                    poster = preview.bitmap ?: thumb,
                    isVideoPackInstalled = isVideoPackInstalled,
                    preferExtensionVideoPlayer = preferExtensionVideoPlayer,
                    onSingleTap = { showChrome = !showChrome },
                    onPlayPrimary = {
                        if (isVideoPackInstalled && preferExtensionVideoPlayer) {
                            onPlayWithExtension(pageItem)
                        } else {
                            launchExternalDefault()
                        }
                    },
                    onPlayChoosePlayer = launchExternalChooser,
                    onPlayExtension = { onPlayWithExtension(pageItem) },
                    onOpenExtensionManager = onOpenExtensionManager
                )
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    ZoomablePhotoCanvas(
                        itemKey = pageItem.id,
                        thumbnail = thumb,
                        fullBitmap = rawUpgrade.hdBitmap ?: preview.bitmap,
                        contentDescription = pageItem.displayName,
                        onSingleTap = { showChrome = !showChrome },
                        onDismissDragProgress = { progress ->
                            if (page == pagerState.currentPage) dismissDragProgress = progress
                        },
                        onDismiss = onBack
                    )

                    if (preview.isLoading || rawUpgrade.isDecoding) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(top = 68.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = when {
                                        rawUpgrade.isDecoding -> stringResource(R.string.viewer_decoding_raw_hd)
                                        pageItem.photoType == PhotoType.RAW -> stringResource(R.string.viewer_loading_raw)
                                        else -> stringResource(R.string.viewer_loading_full)
                                    },
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    } else if (preview.error != null && preview.bitmap == null && thumb == null) {
                        Text(
                            text = "${stringResource(R.string.viewer_load_failed)}\n${preview.error}",
                            color = Color(0xFFFFB4AB),
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        )
                    }
                }
            }
        }

        // Top translucent bar
        AnimatedVisibility(
            visible = overlayVisible,
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent))
                    )
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        tint = Color.White
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentItem.displayName,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${pagerState.currentPage + 1} / ${items.size} · ${formatFileSize(currentItem.fileSize)}",
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                if (currentItem.photoType == PhotoType.RAW) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.9f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.padding(end = 10.dp)
                    ) {
                        Text(
                            text = if (currentRawHdActive) "RAW · HD" else "RAW",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        // Bottom bar: EXIF summary pill (photos) + 4 quick actions
        AnimatedVisibility(
            visible = overlayVisible,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f)))
                    )
                    .navigationBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                if (!currentItem.isVideo) {
                    val pills = currentPreviewState.exif?.summaryPills().orEmpty()
                    Surface(
                        color = Color.White.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showExifSheet = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            if (pills.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    pills.forEach { pill ->
                                        Surface(
                                            color = Color.White.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                text = pill,
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = when {
                                        currentPreviewState.isLoading -> stringResource(R.string.exif_loading)
                                        currentItem.width > 0 ->
                                            "${currentItem.width} × ${currentItem.height} · ${currentItem.photoType.name}"
                                        else -> stringResource(R.string.viewer_exif_title)
                                    },
                                    color = Color.White.copy(alpha = 0.85f),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.8f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    ViewerBottomActionItem(
                        icon = Icons.Default.Share,
                        label = stringResource(R.string.local_action_share),
                        onClick = { onShare(currentItem) }
                    )
                    ViewerBottomActionItem(
                        icon = Icons.Default.Info,
                        label = stringResource(R.string.local_action_info),
                        onClick = { showExifSheet = true }
                    )
                    ViewerBottomActionItem(
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        label = stringResource(R.string.local_action_open_other),
                        onClick = {
                            val ok = openMediaExternally(
                                context = context,
                                uriString = currentItem.uriString,
                                mimeType = currentItem.mimeType,
                                forceChooser = true,
                                chooserTitle = chooserTitle
                            )
                            if (!ok) onShowMessage(noAppMsg)
                        }
                    )
                    ViewerBottomActionItem(
                        icon = Icons.Default.DeleteOutline,
                        label = stringResource(R.string.local_action_delete),
                        tint = Color(0xFFFFB4AB),
                        onClick = { onRequestDelete(currentItem) }
                    )
                }
            }
        }
    }

    if (showExifSheet) {
        ModalBottomSheet(onDismissRequest = { showExifSheet = false }) {
            ExifDetailsSheetContent(
                filename = currentItem.displayName,
                fileSize = currentItem.fileSize,
                imageWidth = currentItem.width,
                imageHeight = currentItem.height,
                captureDate = currentItem.captureDate,
                exif = currentPreviewState.exif,
                isLoading = currentPreviewState.isLoading,
                folderPath = currentItem.relativePath ?: currentItem.bucketName,
                videoDurationText = if (currentItem.isVideo && currentItem.durationMs > 0L) {
                    LocalGalleryOrganizer.formatVideoDuration(currentItem.durationMs)
                } else null
            )
        }
    }
}

@Composable
private fun LocalVideoPageContent(
    item: LocalMediaItem,
    poster: Bitmap?,
    isVideoPackInstalled: Boolean,
    preferExtensionVideoPlayer: Boolean,
    onSingleTap: () -> Unit,
    onPlayPrimary: () -> Unit,
    onPlayChoosePlayer: () -> Unit,
    onPlayExtension: () -> Unit,
    onOpenExtensionManager: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onSingleTap),
        contentAlignment = Alignment.Center
    ) {
        if (poster != null) {
            Image(
                bitmap = poster.asImageBitmap(),
                contentDescription = item.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
            )
        } else {
            Icon(
                Icons.Default.Videocam,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.25f),
                modifier = Modifier.size(84.dp)
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.58f),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onPlayPrimary)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = stringResource(R.string.local_play_video),
                        tint = Color.White,
                        modifier = Modifier.size(40.dp)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            val metaParts = buildList {
                if (item.is4K) add("4K")
                if (item.width > 0 && item.height > 0) add("${item.width}×${item.height}")
                if (item.durationMs > 0L) add(LocalGalleryOrganizer.formatVideoDuration(item.durationMs))
                if (item.fileSize > 0L) add(formatFileSize(item.fileSize))
            }
            if (metaParts.isNotEmpty()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onPlayPrimary,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.local_play_video))
                }
                FilledTonalButton(
                    onClick = onPlayChoosePlayer,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(stringResource(R.string.local_choose_player))
                }
            }

            if (!isVideoPackInstalled) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = Color.Black.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenExtensionManager)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Icon(
                            Icons.Default.Extension,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.local_video_ext_hint),
                            color = Color.White.copy(alpha = 0.9f),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            } else if (!preferExtensionVideoPlayer) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onPlayExtension) {
                    Icon(
                        Icons.Default.Extension,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.local_play_with_extension),
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewerBottomActionItem(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = tint.copy(alpha = 0.92f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1
        )
    }
}
