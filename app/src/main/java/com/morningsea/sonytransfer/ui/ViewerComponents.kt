package com.morningsea.sonytransfer.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.morningsea.sonytransfer.R
import com.morningsea.sonytransfer.ptp.PhotoExifInfo
import com.morningsea.sonytransfer.transfer.formatFileSize
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Interactive photo canvas shared by both camera and local full-screen viewers:
 * - Animated spring double-tap zoom anchored at the tap point (1x <-> 2.5x)
 * - Smooth pinch-to-zoom (1x..5x) & clamped pan without stealing HorizontalPager swipes at 1x
 * - Pull-down-to-dismiss gesture at 1x zoom with proportional backdrop dimming
 * - Progressive thumbnail -> full-resolution crossfade with zero black flicker
 */
@Composable
fun ZoomablePhotoCanvas(
    itemKey: String,
    thumbnail: Bitmap?,
    fullBitmap: Bitmap?,
    contentDescription: String,
    onSingleTap: () -> Unit,
    onDismissDragProgress: (Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = remember(density) { with(density) { 140.dp.toPx() } }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val scaleAnim = remember(itemKey) { Animatable(1f) }
    val offsetAnim = remember(itemKey) { Animatable(Offset.Zero, Offset.VectorConverter) }
    val dismissDragY = remember(itemKey) { Animatable(0f) }

    LaunchedEffect(itemKey) {
        onDismissDragProgress(0f)
    }

    val fullAlpha by animateFloatAsState(
        targetValue = if (fullBitmap != null) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "hd_crossfade"
    )

    val zoomSpring = remember {
        spring<Float>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
    }
    val offsetSpring = remember {
        spring<Offset>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
    }

    fun clampOffset(raw: Offset, s: Float): Offset {
        if (s <= 1.01f || containerSize == IntSize.Zero) return Offset.Zero
        val maxX = ((s - 1f) * containerSize.width) / 2f
        val maxY = ((s - 1f) * containerSize.height) / 2f
        return Offset(
            x = raw.x.coerceIn(-maxX, maxX),
            y = raw.y.coerceIn(-maxY, maxY)
        )
    }

    LaunchedEffect(containerSize) {
        if (containerSize != IntSize.Zero) {
            if (scaleAnim.value <= 1.02f) {
                offsetAnim.snapTo(Offset.Zero)
            } else {
                offsetAnim.snapTo(clampOffset(offsetAnim.value, scaleAnim.value))
            }
        }
    }

    val pullProgress = (dismissDragY.value / dismissThresholdPx).coerceIn(0f, 1f)
    val dismissScale = 1f - pullProgress * 0.18f

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(itemKey) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = { tapOffset ->
                        scope.launch {
                            if (scaleAnim.value > 1.15f) {
                                coroutineScope {
                                    launch { scaleAnim.animateTo(1f, zoomSpring) }
                                    launch { offsetAnim.animateTo(Offset.Zero, offsetSpring) }
                                }
                            } else {
                                val targetScale = 2.5f
                                val targetOffset = if (containerSize != IntSize.Zero) {
                                    val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
                                    val raw = (center - tapOffset) * (targetScale - 1f)
                                    clampOffset(raw, targetScale)
                                } else Offset.Zero
                                coroutineScope {
                                    launch { scaleAnim.animateTo(targetScale, zoomSpring) }
                                    launch { offsetAnim.animateTo(targetOffset, offsetSpring) }
                                }
                            }
                        }
                    }
                )
            }
            .pointerInput(itemKey) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var gestureMode = 0 // 0=undecided, 1=zoom/pan, 2=pull-dismiss
                    var dragAccumX = 0f
                    var dragAccumY = 0f

                    do {
                        val event = awaitPointerEvent()
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val pointerCount = event.changes.count { it.pressed }

                        if (gestureMode == 0) {
                            if (pointerCount >= 2 || abs(zoomChange - 1f) > 0.01f || scaleAnim.value > 1.02f) {
                                gestureMode = 1
                            } else {
                                dragAccumX += panChange.x
                                dragAccumY += panChange.y
                                val touchSlop = viewConfiguration.touchSlop
                                if (dragAccumY > touchSlop && dragAccumY > abs(dragAccumX) * 1.3f) {
                                    gestureMode = 2
                                }
                            }
                        }

                        when (gestureMode) {
                            1 -> {
                                val nextScale = (scaleAnim.value * zoomChange).coerceIn(1f, 5f)
                                val nextOffset = if (nextScale > 1.02f) {
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    val center = if (containerSize != IntSize.Zero) {
                                        Offset(containerSize.width / 2f, containerSize.height / 2f)
                                    } else Offset.Zero
                                    val zoomDeltaFactor = if (scaleAnim.value > 0f) nextScale / scaleAnim.value else 1f
                                    val zoomedOffset = if (centroid != Offset.Unspecified) {
                                        (offsetAnim.value - (centroid - center)) * zoomDeltaFactor +
                                            (centroid - center) + panChange
                                    } else {
                                        offsetAnim.value + panChange
                                    }
                                    clampOffset(zoomedOffset, nextScale)
                                } else {
                                    Offset.Zero
                                }
                                scope.launch {
                                    scaleAnim.snapTo(nextScale)
                                    offsetAnim.snapTo(nextOffset)
                                }
                                event.changes.forEach { it.consume() }
                            }

                            2 -> {
                                val nextDragY = (dismissDragY.value + panChange.y).coerceAtLeast(0f)
                                scope.launch { dismissDragY.snapTo(nextDragY) }
                                onDismissDragProgress((nextDragY / dismissThresholdPx).coerceIn(0f, 1f))
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (gestureMode == 2) {
                        if (dismissDragY.value >= dismissThresholdPx) {
                            onDismiss()
                        } else {
                            scope.launch {
                                dismissDragY.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                            }
                            onDismissDragProgress(0f)
                        }
                    } else if (gestureMode == 1 && scaleAnim.value <= 1.02f) {
                        scope.launch {
                            coroutineScope {
                                launch { scaleAnim.animateTo(1f, zoomSpring) }
                                launch { offsetAnim.animateTo(Offset.Zero, offsetSpring) }
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val activeScale = if (scaleAnim.value <= 1.02f) dismissScale else scaleAnim.value
        val activeTx = if (scaleAnim.value <= 1.02f) 0f else offsetAnim.value.x
        val activeTy = if (scaleAnim.value <= 1.02f) dismissDragY.value else offsetAnim.value.y

        val layerModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = activeScale
                scaleY = activeScale
                translationX = activeTx
                translationY = activeTy
            }

        if (thumbnail != null && fullAlpha < 0.99f) {
            Image(
                bitmap = thumbnail.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = layerModifier
            )
        }
        if (fullBitmap != null) {
            Image(
                bitmap = fullBitmap.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = layerModifier.graphicsLayer { alpha = fullAlpha }
            )
        }
    }
}

/**
 * Shared Material 3 EXIF & file details modal sheet content used by both viewers.
 */
@Composable
fun ExifDetailsSheetContent(
    filename: String,
    fileSize: Long,
    imageWidth: Int,
    imageHeight: Int,
    captureDate: Date?,
    exif: PhotoExifInfo?,
    isLoading: Boolean,
    folderPath: String? = null,
    videoDurationText: String? = null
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

        // Hero exposure quartet (photos only)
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
        } else if (videoDurationText == null) {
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
                val rows = buildList {
                    add(stringResource(R.string.exif_filename) to filename)
                    folderPath?.takeIf { it.isNotBlank() }?.let {
                        add(stringResource(R.string.local_info_folder) to it.trimEnd('/'))
                    }
                    videoDurationText?.takeIf { it.isNotBlank() }?.let {
                        add(stringResource(R.string.local_info_duration) to it)
                    }
                    exif?.cameraModel?.let { add(stringResource(R.string.exif_camera) to it) }
                    exif?.lensModel?.let { add(stringResource(R.string.exif_lens) to it) }
                    exif?.focalLength35mm?.let {
                        val combined = if (exif.focalLength != null && exif.focalLength != it) {
                            "${exif.focalLength} (35mm eq: $it)"
                        } else it
                        add(stringResource(R.string.exif_focal_length) to combined)
                    }
                    exif?.exposureBias?.let { add(stringResource(R.string.exif_exposure_bias) to it) }
                    exif?.whiteBalance?.let { add(stringResource(R.string.exif_white_balance) to it) }
                    exif?.meteringMode?.let { add(stringResource(R.string.exif_metering) to it) }
                    exif?.flash?.let { add(stringResource(R.string.exif_flash) to it) }

                    val w = exif?.width?.takeIf { it > 0 } ?: imageWidth
                    val h = exif?.height?.takeIf { it > 0 } ?: imageHeight
                    if (w > 0 && h > 0) {
                        add(stringResource(R.string.exif_dimensions) to "$w × $h")
                    }
                    if (fileSize > 0L) {
                        add(stringResource(R.string.exif_file_size) to formatFileSize(fileSize))
                    }
                    val dateStr = exif?.dateTime ?: captureDate?.let {
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault()).format(it)
                    }
                    if (!dateStr.isNullOrBlank()) {
                        add(stringResource(R.string.exif_capture_time) to dateStr)
                    }
                }
                rows.forEachIndexed { idx, (label, value) ->
                    ExifKeyValueRow(
                        label = label,
                        value = value,
                        showDivider = idx < rows.lastIndex
                    )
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
