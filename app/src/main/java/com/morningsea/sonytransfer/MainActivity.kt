package com.morningsea.sonytransfer

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.morningsea.sonytransfer.codec.CodecPackId
import com.morningsea.sonytransfer.codec.CodecViewModel
import com.morningsea.sonytransfer.local.LocalGalleryViewModel
import com.morningsea.sonytransfer.local.LocalMediaItem
import com.morningsea.sonytransfer.storage.SavedCamera
import com.morningsea.sonytransfer.transfer.formatFileSize
import com.morningsea.sonytransfer.ui.CancelTransferConfirmDialog
import com.morningsea.sonytransfer.ui.ConnectScreen
import com.morningsea.sonytransfer.ui.ExtensionManagerScreen
import com.morningsea.sonytransfer.ui.GalleryScreen
import com.morningsea.sonytransfer.ui.LocalGalleryScreen
import com.morningsea.sonytransfer.ui.LocalPhotoViewerScreen
import com.morningsea.sonytransfer.ui.PhotoViewerScreen
import com.morningsea.sonytransfer.ui.QrScannerScreen
import com.morningsea.sonytransfer.ui.SettingsScreen
import com.morningsea.sonytransfer.ui.TransferQueueSheet
import com.morningsea.sonytransfer.ui.VideoPlayerScreen
import com.morningsea.sonytransfer.ui.openMediaExternally
import com.morningsea.sonytransfer.ui.shareMediaItems
import com.morningsea.sonytransfer.ui.theme.SonyTransferTheme
import com.morningsea.sonytransfer.util.PermissionHelper
import kotlinx.coroutines.launch

enum class MainTab { TRANSFER, PHOTOS, SETTINGS }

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
fun SonyTransferRootApp(
    viewModel: CameraViewModel = viewModel(),
    localViewModel: LocalGalleryViewModel = viewModel(),
    codecViewModel: CodecViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val savedCameras by viewModel.savedCameras.collectAsStateWithLifecycle()
    val localLibraryVersion by viewModel.localLibraryVersion.collectAsStateWithLifecycle()
    val localState by localViewModel.uiState.collectAsStateWithLifecycle()
    val codecSettings by codecViewModel.settings.collectAsStateWithLifecycle()
    val codecState by codecViewModel.uiState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var activeTab by rememberSaveable { mutableStateOf(MainTab.TRANSFER) }
    var qrReturnTab by remember { mutableStateOf(MainTab.TRANSFER) }
    var cameraPendingDelete by remember { mutableStateOf<SavedCamera?>(null) }
    var showExtensionManager by rememberSaveable { mutableStateOf(false) }
    var activeVideoPlayerItem by remember { mutableStateOf<LocalMediaItem?>(null) }

    val connectListState = rememberLazyListState()
    val cameraGridState = rememberLazyGridState()
    val localGridState = rememberLazyGridState()
    val settingsListState = rememberLazyListState()

    // Request initial runtime permissions once on launch
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (activeTab == MainTab.PHOTOS) {
            localViewModel.refreshCurrentScope(settings)
        }
    }

    val localStoragePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        localViewModel.refreshCurrentScope(settings)
    }

    val systemDeleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        localViewModel.onSystemDeleteResult(approved = result.resultCode == Activity.RESULT_OK) { deletedPairs ->
            viewModel.onLocalFilesDeleted(deletedPairs)
        }
    }

    LaunchedEffect(Unit) {
        val missing = runtimePermissionsNeeded(context)
        if (missing.isNotEmpty()) {
            permLauncher.launch(missing.toTypedArray())
        }
    }

    // Tab transition effects: isolate camera Wi-Fi polling & only trigger initial scan on entry
    LaunchedEffect(activeTab) {
        viewModel.setTransferTabActive(activeTab == MainTab.TRANSFER)
        when (activeTab) {
            MainTab.TRANSFER -> {
                if (state.route == AppRoute.CONNECT) {
                    viewModel.startNearbyCameraScan()
                }
            }
            MainTab.PHOTOS -> {
                localViewModel.ensureInitialLoad(settings)
            }
            MainTab.SETTINGS -> {
                viewModel.refreshCacheSize()
            }
        }
    }

    // Refresh Photos tab automatically when background transfers finish or storage destination changes
    LaunchedEffect(localLibraryVersion) {
        if (localLibraryVersion > 0L && activeTab == MainTab.PHOTOS) {
            localViewModel.refreshCurrentScope(settings)
        }
    }
    LaunchedEffect(settings.storageMode, settings.mediaStoreRelativePath, settings.safTreeUri) {
        if (activeTab == MainTab.PHOTOS) {
            localViewModel.refreshCurrentScope(settings)
        }
    }

    // Launch system confirmation dialog for deleting files owned by other apps / older installs
    LaunchedEffect(localState.pendingSystemDeleteIntent) {
        val sender = localState.pendingSystemDeleteIntent ?: return@LaunchedEffect
        runCatching {
            systemDeleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
        }.onFailure {
            localViewModel.onSystemDeleteResult(approved = false) {}
        }
    }

    // Lifecycle-scoped foreground Wi-Fi nearby detection & local album refresh on resume
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.startNearbyCameraScan()
                    if (activeTab == MainTab.PHOTOS) {
                        localViewModel.refreshCurrentScope(settings)
                    }
                }
                Lifecycle.Event.ON_PAUSE -> viewModel.stopNearbyCameraScan()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Unified transient snackbar notifications from both ViewModels
    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.dismissSnackbar()
    }
    LaunchedEffect(localState.snackbarMessage) {
        val msg = localState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        localViewModel.dismissSnackbar()
    }
    LaunchedEffect(codecState.snackbarMessage) {
        val msg = codecState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        codecViewModel.dismissSnackbar()
    }

    val isQrOpen = state.route == AppRoute.QR_SCANNER
    val isCameraViewerOpen = state.route == AppRoute.PHOTO_VIEWER
    val isLocalViewerOpen = activeTab == MainTab.PHOTOS && localState.viewerItemId != null
    val isVideoPlayerOpen = activeVideoPlayerItem != null
    val isCameraSelecting = activeTab == MainTab.TRANSFER &&
        state.route == AppRoute.GALLERY &&
        state.selectedFingerprints.isNotEmpty()
    val isLocalSelecting = activeTab == MainTab.PHOTOS && localState.selectedIds.isNotEmpty()

    val showBottomNav = !isQrOpen &&
        !isCameraViewerOpen &&
        !isLocalViewerOpen &&
        !isVideoPlayerOpen &&
        !showExtensionManager &&
        !isCameraSelecting &&
        !isLocalSelecting

    BackHandler(
        enabled = codecState.pendingDeletePackId != null ||
            state.showCancelConfirmDialog ||
            cameraPendingDelete != null ||
            localState.confirmDeleteItems.isNotEmpty() ||
            state.isTransferSheetVisible ||
            isVideoPlayerOpen ||
            showExtensionManager ||
            isQrOpen ||
            isCameraViewerOpen ||
            isLocalViewerOpen ||
            isLocalSelecting ||
            activeTab != MainTab.TRANSFER ||
            state.selectedFingerprints.isNotEmpty()
    ) {
        when {
            codecState.pendingDeletePackId != null -> codecViewModel.dismissDeleteDialog()
            state.showCancelConfirmDialog -> viewModel.dismissCancelDialog()
            cameraPendingDelete != null -> cameraPendingDelete = null
            localState.confirmDeleteItems.isNotEmpty() -> localViewModel.dismissDeleteDialog()
            state.isTransferSheetVisible && !isQrOpen && !isCameraViewerOpen ->
                viewModel.minimizeTransferSheet()
            isVideoPlayerOpen -> activeVideoPlayerItem = null
            showExtensionManager -> showExtensionManager = false
            isQrOpen -> {
                viewModel.navigateBack()
                activeTab = qrReturnTab
            }
            isCameraViewerOpen -> viewModel.navigateBack()
            isLocalViewerOpen -> localViewModel.closeViewer()
            isLocalSelecting -> localViewModel.clearSelection()
            activeTab != MainTab.TRANSFER -> activeTab = MainTab.TRANSFER
            else -> viewModel.navigateBack()
        }
    }

    val activeTransferCount = remember(state.transferTasks, state.isTransferring) {
        if (!state.isTransferring) 0
        else state.transferTasks.count {
            it.status == TransferStatus.QUEUED ||
                it.status == TransferStatus.DOWNLOADING ||
                it.status == TransferStatus.RECONNECTING
        }
    }

    SonyTransferTheme(
        themeMode = settings.themeMode,
        useDynamicColor = settings.useDynamicColor
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                AnimatedVisibility(
                    visible = showBottomNav,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(tween(180)),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(150))
                ) {
                    MainBottomNavigationBar(
                        activeTab = activeTab,
                        activeTransferCount = activeTransferCount,
                        onSelectTab = { selected ->
                            if (selected == activeTab) {
                                coroutineScope.launch {
                                    when (selected) {
                                        MainTab.TRANSFER -> {
                                            if (state.route == AppRoute.GALLERY) {
                                                cameraGridState.animateScrollToItem(0)
                                            } else {
                                                connectListState.animateScrollToItem(0)
                                            }
                                        }
                                        MainTab.PHOTOS -> localGridState.animateScrollToItem(0)
                                        MainTab.SETTINGS -> settingsListState.animateScrollToItem(0)
                                    }
                                }
                            } else {
                                if (selected == MainTab.PHOTOS) {
                                    localViewModel.onEnterPhotosTab(settings)
                                }
                                activeTab = selected
                            }
                        }
                    )
                }
            },
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = if (!showBottomNav) Modifier.navigationBarsPadding() else Modifier
                )
            }
        ) { outerPadding ->
            val bottomBarPadding = outerPadding.calculateBottomPadding()

            Box(modifier = Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = activeTab,
                    transitionSpec = {
                        (fadeIn(tween(220, delayMillis = 40)) +
                            scaleIn(initialScale = 0.985f, animationSpec = tween(220, delayMillis = 40)))
                            .togetherWith(fadeOut(tween(110)))
                    },
                    label = "main_tabs"
                ) { tab ->
                    when (tab) {
                        MainTab.TRANSFER -> {
                            val showCameraGallery = state.connectionState == ConnectionState.READY &&
                                (state.route == AppRoute.GALLERY || state.route == AppRoute.PHOTO_VIEWER)
                            Crossfade(targetState = showCameraGallery, label = "transfer_route") { inGallery ->
                                if (inGallery) {
                                    GalleryScreen(
                                        state = state,
                                        gridState = cameraGridState,
                                        bottomBarPadding = bottomBarPadding,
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
                                        onDisconnect = { viewModel.disconnect(manualByUser = true) }
                                    )
                                } else {
                                    ConnectScreen(
                                        state = state,
                                        settings = settings,
                                        savedCameras = savedCameras,
                                        listState = connectListState,
                                        bottomBarPadding = bottomBarPadding,
                                        onScanQr = {
                                            qrReturnTab = MainTab.TRANSFER
                                            viewModel.openQrScanner()
                                        },
                                        onConnectSavedCamera = { viewModel.connectToSavedCamera(it) },
                                        onDeleteSavedCamera = { id ->
                                            cameraPendingDelete = savedCameras.firstOrNull { it.id == id }
                                        },
                                        onConnectCurrentWifi = { viewModel.connectCurrentWifi() },
                                        onCancelConnect = { viewModel.disconnect(manualByUser = true) },
                                        onOpenSettings = { activeTab = MainTab.SETTINGS }
                                    )
                                }
                            }
                        }

                        MainTab.PHOTOS -> LocalGalleryScreen(
                            state = localState,
                            settings = settings,
                            gridState = localGridState,
                            bottomBarPadding = bottomBarPadding,
                            loadThumbnail = { item -> localViewModel.loadGridThumbnail(item) },
                            onSelectScope = { scope -> localViewModel.selectScope(scope, settings) },
                            onFilterChange = { localViewModel.setFilter(it) },
                            onSortChange = { localViewModel.setSortOrder(it) },
                            onToggleSelect = { localViewModel.toggleSelection(it) },
                            onToggleDaySelect = { localViewModel.toggleDaySelection(it) },
                            onSelectAllVisible = { localViewModel.selectAllVisible() },
                            onInvertSelection = { localViewModel.invertVisibleSelection() },
                            onClearSelection = { localViewModel.clearSelection() },
                            onOpenViewer = { id -> localViewModel.openViewer(id) },
                            onShareSelected = {
                                val chosen = localState.allItems.filter { it.id in localState.selectedIds }
                                shareMediaItems(
                                    context = context,
                                    items = chosen,
                                    chooserTitle = context.getString(R.string.local_share_title)
                                )
                            },
                            onRequestDeleteSelected = { localViewModel.requestDeleteSelected() },
                            onRefresh = { localViewModel.refreshCurrentScope(settings, isPullToRefresh = true) },
                            onGoToTransfer = { activeTab = MainTab.TRANSFER },
                            onRequestStoragePermission = {
                                localStoragePermLauncher.launch(PermissionHelper.storagePermissions())
                            }
                        )

                        MainTab.SETTINGS -> SettingsScreen(
                            settings = settings,
                            savedCameras = savedCameras,
                            cacheSizeBytes = state.cacheSizeBytes,
                            installedPacksCount = codecState.installedCount,
                            installedPacksBytes = codecState.totalInstalledBytes,
                            listState = settingsListState,
                            bottomBarPadding = bottomBarPadding,
                            onSetAutoConnect = { viewModel.setAutoConnectCamera(it) },
                            onOpenQrScanner = {
                                qrReturnTab = MainTab.SETTINGS
                                viewModel.openQrScanner()
                            },
                            onDeleteCamera = { id ->
                                cameraPendingDelete = savedCameras.firstOrNull { it.id == id }
                            },
                            onSelectMediaStorePath = { viewModel.setMediaStorePath(it) },
                            onSelectSafFolder = { uri, name -> viewModel.setSafFolder(uri, name) },
                            onSetOrganizeByDate = { viewModel.setOrganizeByDate(it) },
                            onClearCache = {
                                viewModel.clearCaches()
                                localViewModel.clearLocalCaches()
                            },
                            onOpenExtensionManager = {
                                codecViewModel.refreshPackStates()
                                showExtensionManager = true
                            },
                            onSetThemeMode = { viewModel.setThemeMode(it) },
                            onSetDynamicColor = { viewModel.setUseDynamicColor(it) },
                            onSetLanguage = { viewModel.setLanguage(it) }
                        )
                    }
                }

                // Full-screen QR scanner overlay (keeps underlying tab scroll state intact)
                AnimatedVisibility(
                    visible = isQrOpen,
                    enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.96f, animationSpec = tween(200)),
                    exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.96f, animationSpec = tween(150))
                ) {
                    QrScannerScreen(
                        onBack = {
                            viewModel.navigateBack()
                            activeTab = qrReturnTab
                        },
                        onCredentialsReady = { ssid, password, model, mac ->
                            activeTab = MainTab.TRANSFER
                            viewModel.saveCameraAndConnect(ssid, password, model, mac)
                        }
                    )
                }

                // Full-screen Camera Photo Viewer overlay
                AnimatedVisibility(
                    visible = isCameraViewerOpen,
                    enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.96f, animationSpec = tween(200)),
                    exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.96f, animationSpec = tween(150))
                ) {
                    PhotoViewerScreen(
                        items = viewModel.filteredContents(state),
                        initialIndex = state.viewerIndex,
                        selectedFingerprints = state.selectedFingerprints,
                        downloadedFingerprints = state.downloadedFingerprints,
                        localUriByFingerprint = state.localUriByFingerprint,
                        loadThumbnail = { item -> viewModel.loadThumbnailBitmap(item) },
                        loadFullPreview = { item -> viewModel.loadFullPreviewAndExif(item) },
                        onPageChanged = { idx -> viewModel.updateViewerIndex(idx) },
                        onToggleSelect = { viewModel.toggleSelection(it) },
                        onDownloadSingle = { viewModel.startTransferSingle(it) },
                        onBack = { viewModel.navigateBack() }
                    )
                }

                // Full-screen Local Photo & RAW Viewer overlay
                AnimatedVisibility(
                    visible = isLocalViewerOpen,
                    enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.96f, animationSpec = tween(200)),
                    exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.96f, animationSpec = tween(150))
                ) {
                    val viewerItems = localState.visibleItems
                    val currentId = localState.viewerItemId.orEmpty()
                    if (viewerItems.isNotEmpty() && currentId.isNotEmpty()) {
                        LocalPhotoViewerScreen(
                            items = viewerItems,
                            viewerItemId = currentId,
                            isVideoPackInstalled = codecState.isInstalled(CodecPackId.VIDEO_MPV),
                            preferExtensionVideoPlayer = codecSettings.preferExtensionPlayer,
                            isRawPackInstalled = codecState.isInstalled(CodecPackId.RAW_LIBRAW),
                            rawDecodeQuality = codecSettings.rawDecodeQuality,
                            loadThumbnail = { item -> localViewModel.loadGridThumbnail(item) },
                            loadFullPreview = { item -> localViewModel.loadFullPreviewAndExif(item) },
                            onPlayWithExtension = { item -> activeVideoPlayerItem = item },
                            onOpenExtensionManager = {
                                localViewModel.closeViewer()
                                activeTab = MainTab.SETTINGS
                                codecViewModel.refreshPackStates()
                                showExtensionManager = true
                            },
                            onCurrentItemChanged = { itemId -> localViewModel.syncViewerItem(itemId) },
                            onRequestDelete = { item -> localViewModel.requestDelete(listOf(item)) },
                            onShare = { item ->
                                shareMediaItems(
                                    context = context,
                                    items = listOf(item),
                                    chooserTitle = context.getString(R.string.local_share_title)
                                )
                            },
                            onShowMessage = { msg ->
                                coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                            },
                            onBack = { localViewModel.closeViewer() }
                        )
                    }
                }

                // Extension Pack Manager overlay
                AnimatedVisibility(
                    visible = showExtensionManager,
                    enter = fadeIn(tween(200)) + slideInVertically(initialOffsetY = { it / 12 }),
                    exit = fadeOut(tween(150)) + slideOutVertically(targetOffsetY = { it / 12 })
                ) {
                    ExtensionManagerScreen(
                        settings = codecSettings,
                        uiState = codecState,
                        onBack = { showExtensionManager = false },
                        onSelectSourceMode = { codecViewModel.setSourceMode(it) },
                        onSelectMirrorPreset = { codecViewModel.setMirrorPreset(it) },
                        onSaveCustomUrl = { codecViewModel.setCustomBaseUrl(it) },
                        onProbeSource = { codecViewModel.probeCurrentSource() },
                        onDownloadPack = { codecViewModel.startDownload(it) },
                        onCancelDownload = { codecViewModel.cancelDownload(it) },
                        onRequestDeletePack = { codecViewModel.requestDeletePack(it) },
                        onConfirmDeletePack = { codecViewModel.confirmDeletePack() },
                        onDismissDeleteDialog = { codecViewModel.dismissDeleteDialog() },
                        onSetPreferExtensionPlayer = { codecViewModel.setPreferExtensionPlayer(it) },
                        onSetRawDecodeQuality = { codecViewModel.setRawDecodeQuality(it) }
                    )
                }

                // Optional in-app video player overlay (only launched when video_mpv pack installed)
                AnimatedVisibility(
                    visible = isVideoPlayerOpen,
                    enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.96f, animationSpec = tween(200)),
                    exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.96f, animationSpec = tween(150))
                ) {
                    val videoItem = activeVideoPlayerItem
                    if (videoItem != null) {
                        VideoPlayerScreen(
                            item = videoItem,
                            onOpenExternal = {
                                val ok = openMediaExternally(
                                    context = context,
                                    uriString = videoItem.uriString,
                                    mimeType = videoItem.mimeType,
                                    forceChooser = true,
                                    chooserTitle = context.getString(R.string.local_open_with_chooser)
                                )
                                if (!ok) {
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.local_no_external_app)
                                        )
                                    }
                                }
                            },
                            onBack = { activeVideoPlayerItem = null }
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

                // Local delete confirmation dialog (shared cleanly by grid batch delete & viewer delete)
                if (localState.confirmDeleteItems.isNotEmpty()) {
                    val count = localState.confirmDeleteItems.size
                    val freeSize = formatFileSize(
                        localState.confirmDeleteItems.sumOf { it.fileSize.coerceAtLeast(0L) }
                    )
                    AlertDialog(
                        onDismissRequest = { localViewModel.dismissDeleteDialog() },
                        title = { Text(stringResource(R.string.local_delete_confirm_title, count)) },
                        text = { Text(stringResource(R.string.local_delete_confirm_msg, count, freeSize)) },
                        dismissButton = {
                            TextButton(onClick = { localViewModel.dismissDeleteDialog() }) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    localViewModel.confirmDelete { deletedPairs ->
                                        viewModel.onLocalFilesDeleted(deletedPairs)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                )
                            ) {
                                Text(stringResource(R.string.local_action_delete))
                            }
                        }
                    )
                }

                // Saved camera delete confirmation dialog (guards both Connect & Settings screens)
                val targetCamera = cameraPendingDelete
                if (targetCamera != null) {
                    AlertDialog(
                        onDismissRequest = { cameraPendingDelete = null },
                        title = { Text(stringResource(R.string.connect_delete_camera_title)) },
                        text = {
                            Text(
                                stringResource(
                                    R.string.connect_delete_camera_msg,
                                    targetCamera.displayTitle,
                                    targetCamera.ssid
                                )
                            )
                        },
                        dismissButton = {
                            TextButton(onClick = { cameraPendingDelete = null }) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    viewModel.deleteSavedCamera(targetCamera.id)
                                    cameraPendingDelete = null
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                )
                            ) {
                                Text(stringResource(R.string.action_delete))
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun MainBottomNavigationBar(
    activeTab: MainTab,
    activeTransferCount: Int,
    onSelectTab: (MainTab) -> Unit
) {
    NavigationBar {
        NavigationBarItem(
            selected = activeTab == MainTab.TRANSFER,
            onClick = { onSelectTab(MainTab.TRANSFER) },
            icon = {
                val icon = if (activeTab == MainTab.TRANSFER) {
                    Icons.Filled.CameraAlt
                } else {
                    Icons.Outlined.CameraAlt
                }
                if (activeTransferCount > 0) {
                    BadgedBox(badge = { Badge { Text(activeTransferCount.toString()) } }) {
                        Icon(icon, contentDescription = null)
                    }
                } else {
                    Icon(icon, contentDescription = null)
                }
            },
            label = { Text(stringResource(R.string.nav_tab_transfer)) }
        )
        NavigationBarItem(
            selected = activeTab == MainTab.PHOTOS,
            onClick = { onSelectTab(MainTab.PHOTOS) },
            icon = {
                Icon(
                    imageVector = if (activeTab == MainTab.PHOTOS) {
                        Icons.Filled.PhotoLibrary
                    } else {
                        Icons.Outlined.PhotoLibrary
                    },
                    contentDescription = null
                )
            },
            label = { Text(stringResource(R.string.nav_tab_photos)) }
        )
        NavigationBarItem(
            selected = activeTab == MainTab.SETTINGS,
            onClick = { onSelectTab(MainTab.SETTINGS) },
            icon = {
                Icon(
                    imageVector = if (activeTab == MainTab.SETTINGS) {
                        Icons.Filled.Settings
                    } else {
                        Icons.Outlined.Settings
                    },
                    contentDescription = null
                )
            },
            label = { Text(stringResource(R.string.nav_tab_settings)) }
        )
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
