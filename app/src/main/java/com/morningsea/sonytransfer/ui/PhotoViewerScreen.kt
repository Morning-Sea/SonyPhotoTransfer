package com.morningsea.sonytransfer.ui

import android.content.Intent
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import com.morningsea.sonytransfer.ptp.ContentItem
import com.morningsea.sonytransfer.ptp.PhotoType
import com.morningsea.sonytransfer.transfer.formatFileSize

/**
 * Full-screen swipeable camera photo & EXIF viewer.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PhotoViewerScreen(
    items: List<ContentItem>,
    initialIndex: Int,
    selectedFingerprints: Set<String>,
    downloadedFingerprints: Set<String>,
    localUriByFingerprint: Map<String, String>,
    loadThumbnail: suspend (ContentItem) -> Bitmap?,
    loadFullPreview: suspend (ContentItem) -> PreviewState,
    onPageChanged: (Int) -> Unit = {},
    onToggleSelect: (ContentItem) -> Unit,
    onDownloadSingle: (ContentItem) -> Unit,
    onBack: () -> Unit
) {
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val safeStart = initialIndex.coerceIn(0, items.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeStart, pageCount = { items.size })
    LaunchedEffect(pagerState.currentPage) {
        onPageChanged(pagerState.currentPage)
    }
    val currentItem = items[pagerState.currentPage]
    val isSelected = currentItem.fingerprint in selectedFingerprints
    val isDownloaded = currentItem.fingerprint in downloadedFingerprints

    var showChrome by remember { mutableStateOf(true) }
    var dismissDragProgress by remember { mutableFloatStateOf(0f) }
    var showExifSheet by remember { mutableStateOf(false) }
    var currentPreviewState by remember(currentItem.fingerprint) {
        mutableStateOf(PreviewState(isLoading = currentItem.photoType != PhotoType.VIDEO))
    }

    val backdropAlpha = (1f - dismissDragProgress * 0.72f).coerceIn(0.25f, 1f)
    val overlayVisible = showChrome && dismissDragProgress < 0.05f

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
            val thumb by produceState<Bitmap?>(null, pageItem.fingerprint) {
                value = loadThumbnail(pageItem)
            }
            val preview by produceState(
                initialValue = PreviewState(isLoading = pageItem.photoType != PhotoType.VIDEO),
                key1 = pageItem.fingerprint
            ) {
                value = loadFullPreview(pageItem)
            }

            if (page == pagerState.currentPage) {
                LaunchedEffect(preview) {
                    currentPreviewState = preview
                }
            }

            PhotoPageContent(
                item = pageItem,
                thumbnail = thumb,
                preview = preview,
                isDownloaded = pageItem.fingerprint in downloadedFingerprints,
                localUri = localUriByFingerprint[pageItem.fingerprint],
                onSingleTap = { showChrome = !showChrome },
                onDismissDragProgress = { progress ->
                    if (page == pagerState.currentPage) dismissDragProgress = progress
                },
                onDismiss = onBack,
                onDownloadSingle = { onDownloadSingle(pageItem) }
            )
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
                        text = currentItem.filename,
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
                IconButton(onClick = { onToggleSelect(currentItem) }) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White
                    )
                }
                IconButton(onClick = { showExifSheet = true }) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = stringResource(R.string.viewer_exif_title),
                        tint = Color.White
                    )
                }
            }
        }

        // Bottom EXIF summary bar + Download action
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
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))
                    )
                    .navigationBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                // Compact clickable EXIF summary pills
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
                        val pills = currentPreviewState.exif?.summaryPills().orEmpty()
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
                                    currentItem.imageWidth > 0 ->
                                        "${currentItem.imageWidth} × ${currentItem.imageHeight} · ${currentItem.photoType.name}"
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(Modifier.width(4.dp))

                    if (isDownloaded) {
                        FilledTonalButton(
                            onClick = {},
                            enabled = false,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.CloudDone, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.badge_downloaded))
                        }
                    } else {
                        Button(
                            onClick = { onDownloadSingle(currentItem) },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.viewer_download_this))
                        }
                    }
                }
            }
        }
    }

    if (showExifSheet) {
        ModalBottomSheet(onDismissRequest = { showExifSheet = false }) {
            ExifDetailsSheetContent(
                filename = currentItem.filename,
                fileSize = currentItem.fileSize,
                imageWidth = currentItem.imageWidth,
                imageHeight = currentItem.imageHeight,
                captureDate = currentItem.captureDate,
                exif = currentPreviewState.exif,
                isLoading = currentPreviewState.isLoading
            )
        }
    }
}

@Composable
private fun PhotoPageContent(
    item: ContentItem,
    thumbnail: Bitmap?,
    preview: PreviewState,
    isDownloaded: Boolean,
    localUri: String?,
    onSingleTap: () -> Unit,
    onDismissDragProgress: (Float) -> Unit,
    onDismiss: () -> Unit,
    onDownloadSingle: () -> Unit
) {
    val context = LocalContext.current

    if (item.photoType == PhotoType.VIDEO) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onSingleTap),
            contentAlignment = Alignment.Center
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail.asImageBitmap(),
                    contentDescription = item.filename,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.72f)),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.padding(28.dp)
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(60.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Videocam,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = item.filename,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.viewer_video_notice),
                        color = Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    if (isDownloaded && !localUri.isNullOrBlank()) {
                        FilledTonalButton(onClick = {
                            runCatching {
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(Uri.parse(localUri), "video/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(intent)
                            }
                        }) {
                            Icon(Icons.Default.PlayArrow, null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.viewer_open_local_video))
                        }
                    } else if (isDownloaded) {
                        FilledTonalButton(onClick = {}, enabled = false) {
                            Icon(Icons.Default.CloudDone, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.badge_downloaded))
                        }
                    } else {
                        Button(onClick = onDownloadSingle) {
                            Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.viewer_download_this))
                        }
                    }
                }
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ZoomablePhotoCanvas(
            itemKey = item.fingerprint,
            thumbnail = thumbnail,
            fullBitmap = preview.bitmap,
            contentDescription = item.filename,
            onSingleTap = onSingleTap,
            onDismissDragProgress = onDismissDragProgress,
            onDismiss = onDismiss
        )

        if (preview.isLoading) {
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
                        text = if (item.photoType == PhotoType.RAW) {
                            stringResource(R.string.viewer_loading_raw)
                        } else {
                            stringResource(R.string.viewer_loading_full)
                        },
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        } else if (preview.error != null && preview.bitmap == null && thumbnail == null) {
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
