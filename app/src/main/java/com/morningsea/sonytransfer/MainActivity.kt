package com.morningsea.sonytransfer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.morningsea.sonytransfer.ui.CancelTransferConfirmDialog
import com.morningsea.sonytransfer.ui.ConnectScreen
import com.morningsea.sonytransfer.ui.GalleryScreen
import com.morningsea.sonytransfer.ui.PhotoViewerScreen
import com.morningsea.sonytransfer.ui.QrScannerScreen
import com.morningsea.sonytransfer.ui.SettingsScreen
import com.morningsea.sonytransfer.ui.TransferQueueSheet
import com.morningsea.sonytransfer.ui.theme.SonyTransferTheme

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            SonyTransferRootApp()
        }
    }
}

@Composable
fun SonyTransferRootApp(viewModel: CameraViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val savedCameras by viewModel.savedCameras.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    // Request necessary runtime permissions once on launch
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* Permissions checked lazily by each feature */ }

    LaunchedEffect(Unit) {
        val missing = runtimePermissionsNeeded(context)
        if (missing.isNotEmpty()) {
            permLauncher.launch(missing.toTypedArray())
        }
    }

    // Lifecycle-scoped foreground Wi-Fi nearby detection (zero background battery drain)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.startNearbyCameraScan()
                Lifecycle.Event.ON_PAUSE -> viewModel.stopNearbyCameraScan()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Show transient snackbars cleanly
    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.dismissSnackbar()
    }

    BackHandler(enabled = state.route != AppRoute.CONNECT || state.selectedFingerprints.isNotEmpty()) {
        viewModel.navigateBack()
    }

    SonyTransferTheme(
        themeMode = settings.themeMode,
        useDynamicColor = settings.useDynamicColor
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Crossfade(targetState = state.route, label = "route") { route ->
                when (route) {
                    AppRoute.CONNECT -> ConnectScreen(
                        state = state,
                        settings = settings,
                        savedCameras = savedCameras,
                        onScanQr = { viewModel.openQrScanner() },
                        onConnectSavedCamera = { viewModel.connectToSavedCamera(it) },
                        onDeleteSavedCamera = { viewModel.deleteSavedCamera(it) },
                        onConnectCurrentWifi = { viewModel.connectCurrentWifi() },
                        onCancelConnect = { viewModel.disconnect(manualByUser = true) },
                        onOpenSettings = { viewModel.openSettings() }
                    )

                    AppRoute.QR_SCANNER -> QrScannerScreen(
                        onBack = { viewModel.navigateBack() },
                        onCredentialsReady = { ssid, password, model, mac ->
                            viewModel.saveCameraAndConnect(ssid, password, model, mac)
                        }
                    )

                    AppRoute.GALLERY -> GalleryScreen(
                        state = state,
                        loadThumbnail = { item -> viewModel.loadThumbnailBitmap(item) },
                        formatEta = { viewModel.formatEtaText(it) },
                        onFilterChange = { viewModel.setFilter(it) },
                        onToggleSelect = { viewModel.toggleSelection(it) },
                        onToggleDaySelect = { viewModel.toggleDaySelection(it) },
                        onSelectUndownloaded = { viewModel.selectAllUndownloaded() },
                        onSelectAllVisible = { viewModel.selectAllVisible() },
                        onSelectByType = { viewModel.selectByType(it) },
                        onInvertSelection = { viewModel.invertVisibleSelection() },
                        onClearSelection = { viewModel.clearSelection() },
                        onOpenViewer = { idx -> viewModel.openPhotoViewer(idx) },
                        onStartTransfer = { viewModel.startTransferSelected() },
                        onOpenTransferSheet = { viewModel.showTransferSheet() },
                        onResumeLastSession = { viewModel.resumeLastSessionQueue() },
                        onDismissPendingBanner = { viewModel.dismissPendingResumeBanner() },
                        onRefresh = { viewModel.refreshGallery() },
                        onOpenSettings = { viewModel.openSettings() },
                        onDisconnect = { viewModel.disconnect(manualByUser = true) }
                    )

                    AppRoute.PHOTO_VIEWER -> PhotoViewerScreen(
                        items = viewModel.filteredContents(state),
                        initialIndex = state.viewerIndex,
                        selectedFingerprints = state.selectedFingerprints,
                        downloadedFingerprints = state.downloadedFingerprints,
                        localUriByFingerprint = state.localUriByFingerprint,
                        loadThumbnail = { item -> viewModel.loadThumbnailBitmap(item) },
                        loadFullPreview = { item -> viewModel.loadFullPreviewAndExif(item) },
                        onToggleSelect = { viewModel.toggleSelection(it) },
                        onDownloadSingle = { viewModel.startTransferSingle(it) },
                        onBack = { viewModel.navigateBack() }
                    )

                    AppRoute.SETTINGS -> SettingsScreen(
                        settings = settings,
                        savedCameras = savedCameras,
                        cacheSizeBytes = state.cacheSizeBytes,
                        onBack = { viewModel.navigateBack() },
                        onSetAutoConnect = { viewModel.setAutoConnectCamera(it) },
                        onOpenQrScanner = { viewModel.openQrScanner() },
                        onDeleteCamera = { viewModel.deleteSavedCamera(it) },
                        onSelectMediaStorePath = { viewModel.setMediaStorePath(it) },
                        onSelectSafFolder = { uri, name -> viewModel.setSafFolder(uri, name) },
                        onSetOrganizeByDate = { viewModel.setOrganizeByDate(it) },
                        onClearCache = { viewModel.clearCaches() },
                        onSetThemeMode = { viewModel.setThemeMode(it) },
                        onSetDynamicColor = { viewModel.setUseDynamicColor(it) },
                        onSetLanguage = { viewModel.setLanguage(it) }
                    )
                }
            }

            // Per-file transfer sheet
            if (state.isTransferSheetVisible && state.transferTasks.isNotEmpty()) {
                TransferQueueSheet(
                    state = state,
                    formatEta = { viewModel.formatEtaText(it) },
                    onMinimize = { viewModel.minimizeTransferSheet() },
                    onRequestCancel = { viewModel.requestCancelTransfer() },
                    onResumeRemaining = { viewModel.resumePausedOrFailedTasks(onlyFailed = false) },
                    onRetryFailed = { viewModel.resumePausedOrFailedTasks(onlyFailed = true) },
                    onRemoveQueued = { viewModel.removeQueuedTask(it) },
                    onClearDone = { viewModel.clearFinishedQueue() }
                )
            }

            // Anti-mistouch cancel confirmation dialog
            if (state.showCancelConfirmDialog) {
                val activeTask = state.transferTasks.firstOrNull {
                    it.status == TransferStatus.DOWNLOADING || it.status == TransferStatus.RECONNECTING
                }
                CancelTransferConfirmDialog(
                    activeTask = activeTask,
                    onKeepGoing = { viewModel.dismissCancelDialog() },
                    onStopAfterCurrent = { viewModel.stopAfterCurrentFile() },
                    onStopImmediately = { viewModel.stopTransferImmediately() }
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 64.dp)
            )
        }
    }
}

private fun runtimePermissionsNeeded(context: Context): List<String> {
    val wanted = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            add(Manifest.permission.POST_NOTIFICATIONS)
        } else if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
    return wanted.filter { perm ->
        ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
    }
}
