package com.morningsea.sonytransfer.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.morningsea.sonytransfer.ConnectionState
import com.morningsea.sonytransfer.R
import com.morningsea.sonytransfer.UiState
import com.morningsea.sonytransfer.storage.AppSettings
import com.morningsea.sonytransfer.storage.SavedCamera
import com.morningsea.sonytransfer.util.LocationWifiReadiness
import com.morningsea.sonytransfer.util.PermissionHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectScreen(
    state: UiState,
    settings: AppSettings,
    savedCameras: List<SavedCamera>,
    listState: LazyListState = rememberLazyListState(),
    bottomBarPadding: Dp = 0.dp,
    onScanQr: () -> Unit,
    onConnectSavedCamera: (SavedCamera) -> Unit,
    onDeleteSavedCamera: (String) -> Unit,
    onConnectCurrentWifi: () -> Unit,
    onCancelConnect: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var permSnapshot by remember { mutableStateOf(PermissionHelper.readSnapshot(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permSnapshot = PermissionHelper.readSnapshot(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.connect_hero_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        when (state.connectionState) {
            ConnectionState.CONNECTING_WIFI,
            ConnectionState.CONNECTING_PTP -> {
                ConnectingProgressPane(
                    message = state.statusMessage,
                    cameraName = state.activeCamera?.displayTitle ?: state.cameraIp,
                    onCancel = onCancelConnect,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(bottom = bottomBarPadding)
                )
            }

            ConnectionState.ERROR -> {
                ConnectionErrorPane(
                    message = state.errorMessage ?: "Unknown error",
                    onRetry = {
                        state.activeCamera?.let(onConnectSavedCamera) ?: onConnectCurrentWifi()
                    },
                    onBackHome = onCancelConnect,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(bottom = bottomBarPadding)
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = 12.dp,
                        bottom = bottomBarPadding + 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Hero banner card
                    item {
                        HeroConnectCard(
                            autoConnectOn = settings.autoConnectCamera,
                            manualPaused = state.manualDisconnectPausedAuto,
                            hasSavedCameras = savedCameras.isNotEmpty(),
                            onScanQr = onScanQr,
                            onConnectCurrentWifi = onConnectCurrentWifi
                        )
                    }

                    // Actionable banner when key permissions or background keep-alive are not granted
                    if (permSnapshot.hasMissingRecommended) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                                ),
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Shield,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = stringResource(R.string.perm_banner_missing_title),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    FilledTonalButton(onClick = onOpenSettings) {
                                        Text(stringResource(R.string.perm_banner_action))
                                    }
                                }
                            }
                        }
                    }

                    // Hint if user manually connected to camera Wi-Fi in system settings and disconnected
                    if (state.showSystemWifiHint) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer
                                ),
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.WifiOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.connect_camera_wifi_still_active),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        FilledTonalButton(
                                            onClick = {
                                                context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                                            }
                                        ) {
                                            Text(stringResource(R.string.connect_open_wifi_settings))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Saved cameras section
                    if (savedCameras.isNotEmpty()) {
                        item {
                            val readiness = state.nearbyWifi.readiness
                            val scanStatusText = when (readiness) {
                                LocationWifiReadiness.READY -> stringResource(R.string.connect_searching)
                                LocationWifiReadiness.NEED_LOCATION_SERVICE ->
                                    stringResource(R.string.connect_scan_need_location_service)
                                LocationWifiReadiness.NEED_PERMISSION,
                                LocationWifiReadiness.NEED_PRECISE_PERMISSION ->
                                    stringResource(R.string.connect_scan_need_permission)
                                LocationWifiReadiness.NEED_WIFI_ENABLED ->
                                    stringResource(R.string.connect_scan_need_wifi)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.connect_saved_cameras),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = scanStatusText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (readiness == LocationWifiReadiness.READY) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.clickable(enabled = readiness != LocationWifiReadiness.READY) {
                                        when (readiness) {
                                            LocationWifiReadiness.NEED_LOCATION_SERVICE ->
                                                runCatching { context.startActivity(PermissionHelper.buildLocationSettingsIntent()) }
                                            LocationWifiReadiness.NEED_WIFI_ENABLED ->
                                                runCatching { context.startActivity(PermissionHelper.buildWifiSettingsIntent()) }
                                            else -> onOpenSettings()
                                        }
                                    }
                                )
                            }
                        }

                        items(savedCameras, key = { it.id }) { camera ->
                            val isAlreadyWifi = state.nearbyWifi.connectedCameraSsid == camera.ssid ||
                                (savedCameras.size == 1 && state.nearbyWifi.isCameraGatewayActive)
                            val isDetectedNearby = camera.ssid in state.nearbyWifi.detectedCameraSsids || isAlreadyWifi
                            SavedCameraCard(
                                camera = camera,
                                isAlreadyConnectedWifi = isAlreadyWifi,
                                isDetectedNearby = isDetectedNearby,
                                onConnect = { onConnectSavedCamera(camera) },
                                onDelete = { onDeleteSavedCamera(camera.id) }
                            )
                        }
                    }

                    // First-time guide card
                    item {
                        FirstTimeGuideCard()
                    }

                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}

@Composable
private fun HeroConnectCard(
    autoConnectOn: Boolean,
    manualPaused: Boolean,
    hasSavedCameras: Boolean,
    onScanQr: () -> Unit,
    onConnectCurrentWifi: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        ),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(52.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.CameraAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.connect_hero_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (hasSavedCameras) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when {
                                manualPaused -> stringResource(R.string.connect_auto_connect_paused)
                                autoConnectOn -> stringResource(R.string.connect_auto_connect_on)
                                else -> stringResource(R.string.status_ready)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onScanQr,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                ) {
                    Icon(Icons.Default.QrCodeScanner, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.connect_scan_qr),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = onConnectCurrentWifi,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.height(50.dp)
                ) {
                    Icon(Icons.Default.Wifi, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.connect_manual_wifi),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedCameraCard(
    camera: SavedCamera,
    isAlreadyConnectedWifi: Boolean,
    isDetectedNearby: Boolean,
    onConnect: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isDetectedNearby) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isDetectedNearby) Icons.Default.WifiFind else Icons.Default.CameraAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = camera.displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = camera.ssid,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = isAlreadyConnectedWifi || isDetectedNearby) {
                AssistChip(
                    onClick = onConnect,
                    label = {
                        Text(
                            if (isAlreadyConnectedWifi) stringResource(R.string.connect_already_wifi)
                            else stringResource(R.string.connect_nearby_ready)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Wifi,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.padding(top = 10.dp)
                )
            }

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onConnect,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Wifi, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.connect_button))
            }
        }
    }
}

@Composable
private fun FirstTimeGuideCard() {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.connect_guide_title),
                style = MaterialTheme.typography.titleMedium
            )
            GuideStep("1", stringResource(R.string.connect_guide_step_1))
            GuideStep("2", stringResource(R.string.connect_guide_step_2))
            GuideStep("3", stringResource(R.string.connect_guide_step_3))
            GuideStep("4", stringResource(R.string.connect_guide_step_4))

            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.connect_guide_forget_system_wifi),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideStep(number: String, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(24.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = number,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ConnectingProgressPane(
    message: String,
    cameraName: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(54.dp),
            strokeWidth = 4.dp
        )
        Spacer(Modifier.height(24.dp))
        if (cameraName.isNotBlank()) {
            Text(
                text = cameraName,
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(Modifier.height(8.dp))
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(28.dp))
        OutlinedButton(onClick = onCancel, shape = RoundedCornerShape(14.dp)) {
            Text(stringResource(R.string.action_cancel))
        }
    }
}

@Composable
private fun ConnectionErrorPane(
    message: String,
    onRetry: () -> Unit,
    onBackHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.size(64.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(34.dp)
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(18.dp)
            )
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onBackHome, shape = RoundedCornerShape(14.dp)) {
                Text(stringResource(R.string.action_back))
            }
            Button(onClick = onRetry, shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_retry))
            }
        }
    }
}
