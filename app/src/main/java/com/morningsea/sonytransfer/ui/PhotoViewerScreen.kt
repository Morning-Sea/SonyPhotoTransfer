package com.morningsea.sonytransfer.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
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
import com.morningsea.sonytransfer.ptp.PhotoExifInfo
import com.morningsea.sonytransfer.ptp.PhotoType
import com.morningsea.sonytransfer.transfer.formatFileSize
import java.text.DateFormat
import java.util.Locale

/**
 * Full-screen swipeable photo & EXIF viewer.
 *
 * - Smooth [HorizontalPager] swipe across photos/videos
 * - Double-tap & pinch-to-zoom without fighting pager swipe at 1x zoom
 * - Progressive preview (instant thumbnail -> full JPEG / extracted Sony ARW preview)
 * - Live bottom EXIF summary pill strip + expandable Material 3 EXIF details sheet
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
    val currentItem = items[pagerState.currentPage]
    val isSelected = currentItem.fingerprint in selectedFingerprints
    val isDownloaded = currentItem.fingerprint in downloadedFingerprints
    val localUri = localUriByFingerprint[currentItem.fingerprint]

    var showExifSheet by remember { mutableStateOf(false) }
    var currentPreviewState by remember(currentItem.fingerprint) {
        mutableStateOf(PreviewState(isLoading = currentItem.photoType != PhotoType.VIDEO))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 0,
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
                onDownloadSingle = { onDownloadSingle(pageItem) }
            )
        }

        // Top translucent bar
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent))
                )
                .statusBarsPadding()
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

        // Bottom EXIF summary bar + Download action
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))
                )
                .navigationBarsPadding()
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
                if (isDownloaded) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                Icons.Default.CloudDone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.viewer_already_saved),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.width(4.dp))
                }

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

    if (showExifSheet) {
        ModalBottomSheet(onDismissRequest = { showExifSheet = false }) {
            ExifDetailsSheetContent(
                item = currentItem,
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
    onDownloadSingle: () -> Unit
) {
    val context = LocalContext.current

    if (item.photoType == PhotoType.VIDEO) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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

    var scale by remember(item.fingerprint) { mutableFloatStateOf(1f) }
    var offset by remember(item.fingerprint) { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(item.fingerprint) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    }
                )
            }
            .pointerInput(item.fingerprint) {
                // Only consume pan when zoomed in so HorizontalPager stays silky at 1x zoom
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val pointerCount = event.changes.count { it.pressed }

                        if (pointerCount >= 2 || scale > 1.02f) {
                            val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
                            scale = nextScale
                            if (nextScale > 1.02f) {
                                val maxOffset = (nextScale - 1f) * 600f
                                offset = Offset(
                                    x = (offset.x + panChange.x).coerceIn(-maxOffset, maxOffset),
                                    y = (offset.y + panChange.y).coerceIn(-maxOffset, maxOffset)
                                )
                                event.changes.forEach { it.consume() }
                            } else {
                                offset = Offset.Zero
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val displayBitmap = preview.bitmap ?: thumbnail
        if (displayBitmap != null) {
            Image(
                bitmap = displayBitmap.asImageBitmap(),
                contentDescription = item.filename,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
            )
        }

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
        } else if (preview.error != null && preview.bitmap == null) {
            Text(
                text = "${stringResource(R.string.viewer_load_failed)}\n${preview.error}",
                color = Color(0xFFFFB4AB),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp)
            )
        }
    }
}

@Composable
private fun ExifDetailsSheetContent(
    item: ContentItem,
    exif: PhotoExifInfo?,
    isLoading: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Text(
            text = stringResource(R.string.viewer_exif_title),
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(14.dp))

        // Hero exposure quartet
        if (exif != null && exif.hasShootingParams) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ExifMetricTile(
                    label = stringResource(R.string.exif_aperture),
                    value = exif.aperture ?: "—",
                    modifier = Modifier.weight(1f)
                )
                ExifMetricTile(
                    label = stringResource(R.string.exif_shutter),
                    value = exif.shutterSpeed ?: "—",
                    modifier = Modifier.weight(1f)
                )
                ExifMetricTile(
                    label = stringResource(R.string.exif_iso),
                    value = exif.iso ?: "—",
                    modifier = Modifier.weight(1f)
                )
                ExifMetricTile(
                    label = stringResource(R.string.exif_focal_length),
                    value = exif.focalLength ?: "—",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(16.dp))
        } else if (isLoading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.exif_loading),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(16.dp))
        } else {
            Text(
                text = stringResource(R.string.exif_unavailable),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(14.dp))
        }

        // Structured metadata rows
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                ExifKeyValueRow(stringResource(R.string.exif_filename), item.filename)
                exif?.cameraModel?.let { ExifKeyValueRow(stringResource(R.string.exif_camera), it) }
                exif?.lensModel?.let { ExifKeyValueRow(stringResource(R.string.exif_lens), it) }
                exif?.focalLength35mm?.let {
                    val combined = if (exif.focalLength != null && exif.focalLength != it) {
                        "${exif.focalLength} (35mm eq: $it)"
                    } else it
                    ExifKeyValueRow(stringResource(R.string.exif_focal_length), combined)
                }
                exif?.exposureBias?.let { ExifKeyValueRow(stringResource(R.string.exif_exposure_bias), it) }
                exif?.whiteBalance?.let { ExifKeyValueRow(stringResource(R.string.exif_white_balance), it) }
                exif?.meteringMode?.let { ExifKeyValueRow(stringResource(R.string.exif_metering), it) }
                exif?.flash?.let { ExifKeyValueRow(stringResource(R.string.exif_flash), it) }

                val w = exif?.width?.takeIf { it > 0 } ?: item.imageWidth
                val h = exif?.height?.takeIf { it > 0 } ?: item.imageHeight
                if (w > 0 && h > 0) {
                    ExifKeyValueRow(stringResource(R.string.exif_dimensions), "$w × $h")
                }
                if (item.fileSize > 0L) {
                    ExifKeyValueRow(stringResource(R.string.exif_file_size), formatFileSize(item.fileSize))
                }
                val dateStr = exif?.dateTime ?: item.captureDate?.let {
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault()).format(it)
                }
                if (!dateStr.isNullOrBlank()) {
                    ExifKeyValueRow(stringResource(R.string.exif_capture_time), dateStr, showDivider = false)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun ExifMetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ExifKeyValueRow(label: String, value: String, showDivider: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
    if (showDivider) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }
}
