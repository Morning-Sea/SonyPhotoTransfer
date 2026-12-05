package com.morningsea.sonytransfer

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.morningsea.sonytransfer.codec.CodecPreferences
import com.morningsea.sonytransfer.codec.RawDecoderEngine
import com.morningsea.sonytransfer.ptp.ContentItem
import com.morningsea.sonytransfer.ptp.ExifHelper
import com.morningsea.sonytransfer.ptp.PhotoExifInfo
import com.morningsea.sonytransfer.ptp.PhotoType
import com.morningsea.sonytransfer.ptp.SonyCameraClient
import com.morningsea.sonytransfer.service.DownloadForegroundService
import com.morningsea.sonytransfer.storage.AppPreferences
import com.morningsea.sonytransfer.storage.AppSettings
import com.morningsea.sonytransfer.storage.DownloadHistoryStore
import com.morningsea.sonytransfer.storage.MediaSaver
import com.morningsea.sonytransfer.storage.PendingQueueStore
import com.morningsea.sonytransfer.storage.SavedCamera
import com.morningsea.sonytransfer.storage.SavedCameraStore
import com.morningsea.sonytransfer.storage.ThemeMode
import com.morningsea.sonytransfer.transfer.GalleryFilter
import com.morningsea.sonytransfer.transfer.GalleryOrganizer
import com.morningsea.sonytransfer.transfer.SpeedEtaTracker
import com.morningsea.sonytransfer.transfer.formatTransferSpeed
import com.morningsea.sonytransfer.wifi.CameraWifiManager
import com.morningsea.sonytransfer.wifi.NearbyWifiStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "CameraVM"

/** Stalled stream timeout: triggers automatic recovery if 0 bytes arrive for 12 seconds */
private const val STALL_WATCHDOG_MS = 12_000L
private const val MAX_AUTO_RETRIES = 3
private const val MAX_PREVIEW_CACHE_BYTES = 250L * 1024L * 1024L

enum class AppRoute { CONNECT, QR_SCANNER, GALLERY, PHOTO_VIEWER }

enum class ConnectionState { DISCONNECTED, CONNECTING_WIFI, CONNECTING_PTP, READY, ERROR }

enum class TransferStatus {
    QUEUED,
    DOWNLOADING,
    RECONNECTING,
    COMPLETED,
    FAILED,
    PAUSED,
    SKIPPED
}

data class TransferTask(
    val item: ContentItem,
    val status: TransferStatus = TransferStatus.QUEUED,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = item.fileSize,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val errorMessage: String? = null,
    val savedUri: String? = null
) {
    val progress: Float
        get() = when {
            status == TransferStatus.COMPLETED || status == TransferStatus.SKIPPED -> 1f
            totalBytes <= 0L -> 0f
            else -> (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }
}

data class PreviewState(
    val isLoading: Boolean = false,
    val bitmap: Bitmap? = null,
    val exif: PhotoExifInfo? = null,
    val error: String? = null
)

data class UiState(
    val route: AppRoute = AppRoute.CONNECT,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val activeCamera: SavedCamera? = null,
    val cameraModelName: String = "",
    val cameraIp: String = "",
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val nearbyWifi: NearbyWifiStatus = NearbyWifiStatus(),
    val manualDisconnectPausedAuto: Boolean = false,
    val showSystemWifiHint: Boolean = false,

    // Gallery & selection
    val contents: List<ContentItem> = emptyList(),
    val activeFilter: GalleryFilter = GalleryFilter.ALL,
    val selectedFingerprints: Set<String> = emptySet(),
    val downloadedFingerprints: Set<String> = emptySet(),
    val localUriByFingerprint: Map<String, String> = emptyMap(),
    val pendingResumeItems: List<ContentItem> = emptyList(),

    // Full-screen photo viewer
    val viewerIndex: Int = 0,

    // Per-file transfer queue
    val transferTasks: List<TransferTask> = emptyList(),
    val isTransferring: Boolean = false,
    val isTransferSheetVisible: Boolean = false,
    val stopAfterCurrentRequested: Boolean = false,
    val reconnectAttempt: Int = 0,
    val showCancelConfirmDialog: Boolean = false,
    val overallSpeedBytesPerSec: Long = 0L,
    val overallEtaSeconds: Long? = null,

    // Settings & cache
    val cacheSizeBytes: Long = 0L,
    val snackbarMessage: String? = null
)

/**
 * Central state holder orchestrating camera Wi-Fi discovery/connection, PTP/IP browsing,
 * dual-layer deduplication, full-res preview + EXIF loading, and resilient foreground transfers.
 */
class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext get() = getApplication<Application>()

    val preferences = AppPreferences(application)
    val savedCameraStore = SavedCameraStore(application)
    private val historyStore = DownloadHistoryStore(application)
    private val pendingQueueStore = PendingQueueStore(application)
    private val wifiManager = CameraWifiManager(application)
    val cameraClient = SonyCameraClient()

    val settings: StateFlow<AppSettings> = preferences.settings
    val savedCameras: StateFlow<List<SavedCamera>> = savedCameraStore.cameras

    private val _uiState = MutableStateFlow(
        UiState(statusMessage = application.getString(R.string.status_ready))
    )
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    // ── Caches & Concurrency Controls ────────────────────────────────────

    private val thumbCacheDir = File(application.cacheDir, "thumbnails").apply { mkdirs() }
    private val previewCacheDir = File(application.cacheDir, "previews").apply { mkdirs() }
    private val localArwThumbCacheDir = File(application.cacheDir, "local_arw_thumbs")
    private val thumbSemaphore = Semaphore(2)
    private val memoryThumbCache = LruCache<String, Bitmap>(120)
    private val memoryPreviewCache = LruCache<String, PreviewState>(6)
    private val orientationByFingerprint = ConcurrentHashMap<String, Int>()
    private val ioCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeStreamHandle = AtomicReference<MediaSaver.StreamHandle?>(null)

    private var nearbyScanJob: Job? = null
    private var connectJob: Job? = null
    private var transferJob: Job? = null

    private val _localLibraryVersion = MutableStateFlow(0L)
    val localLibraryVersion: StateFlow<Long> = _localLibraryVersion.asStateFlow()

    @Volatile private var transferTabActive = true
    private val userCancelledImmediately = AtomicBoolean(false)
    private val stopAfterCurrentFlag = AtomicBoolean(false)
    private val autoConnectTriggeredThisVisit = AtomicBoolean(false)

    init {
        refreshCacheSize()
        ioCleanupScope.launch {
            MediaSaver.purgeOrphanPendingEntries(appContext)
            thumbCacheDir.listFiles()
                ?.filter { !it.name.startsWith("v2_") }
                ?.forEach { it.delete() }
        }
    }

    // ── Navigation ───────────────────────────────────────────────────────

    fun setTransferTabActive(active: Boolean) {
        transferTabActive = active
    }

    fun onLocalFilesDeleted(
        deleted: List<Pair<String, Long>>,
        deletedUris: Set<String> = emptySet()
    ) {
        if (deleted.isEmpty() && deletedUris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            historyStore.removeByFiles(deleted, deletedUris)
            refreshDeduplicationSync()
        }
    }

    fun openQrScanner() {
        stopNearbyCameraScan()
        _uiState.update { it.copy(route = AppRoute.QR_SCANNER) }
    }

    fun navigateBack(): Boolean {
        val state = _uiState.value
        return when (state.route) {
            AppRoute.PHOTO_VIEWER -> {
                _uiState.update { it.copy(route = AppRoute.GALLERY) }
                true
            }
            AppRoute.QR_SCANNER -> {
                val target = if (state.connectionState == ConnectionState.READY) {
                    AppRoute.GALLERY
                } else {
                    AppRoute.CONNECT
                }
                _uiState.update { it.copy(route = target) }
                if (target == AppRoute.CONNECT && transferTabActive) startNearbyCameraScan()
                true
            }
            AppRoute.GALLERY -> {
                if (state.selectedFingerprints.isNotEmpty()) {
                    clearSelection()
                    true
                } else if (state.isTransferring) {
                    // Minimize instead of accidentally disconnecting during transfer
                    _uiState.update { it.copy(isTransferSheetVisible = false) }
                    true
                } else {
                    false
                }
            }
            AppRoute.CONNECT -> false
        }
    }

    fun openPhotoViewer(indexInFilteredList: Int) {
        _uiState.update {
            it.copy(
                route = AppRoute.PHOTO_VIEWER,
                viewerIndex = indexInFilteredList.coerceAtLeast(0)
            )
        }
    }

    fun updateViewerIndex(indexInFilteredList: Int) {
        _uiState.update { state ->
            val safeIdx = indexInFilteredList.coerceAtLeast(0)
            if (state.route == AppRoute.PHOTO_VIEWER && state.viewerIndex != safeIdx) {
                state.copy(viewerIndex = safeIdx)
            } else {
                state
            }
        }
    }

    fun dismissSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    // ── Foreground Nearby Camera Detection & Auto-Connect ────────────────

    fun startNearbyCameraScan() {
        if (nearbyScanJob?.isActive == true) return
        nearbyScanJob = viewModelScope.launch {
            var tick = 0
            while (isActive) {
                val state = _uiState.value
                if (!transferTabActive ||
                    state.route != AppRoute.CONNECT ||
                    state.connectionState == ConnectionState.CONNECTING_WIFI ||
                    state.connectionState == ConnectionState.CONNECTING_PTP ||
                    state.connectionState == ConnectionState.READY
                ) {
                    delay(1500)
                    continue
                }

                val cameras = savedCameras.value
                val status = withContext(Dispatchers.IO) {
                    // Actively trigger Wi-Fi scan every ~24s to stay well within Android scan limits
                    wifiManager.scanNearbySavedCameras(cameras, triggerActiveScan = (tick % 4 == 0))
                }
                tick++

                // Persist any live-discovered AP BSSIDs so future reconnects skip the system dialog
                status.detectedBssidBySsid.forEach { (ssid, bssid) ->
                    savedCameraStore.updateLearnedBssid(ssid, bssid)
                }

                // Clear manual-disconnect pause once the camera hotspot disappears
                val shouldResetManualPause = state.manualDisconnectPausedAuto &&
                    status.detectedCameraSsids.isEmpty() &&
                    !status.isCameraGatewayActive

                _uiState.update {
                    it.copy(
                        nearbyWifi = status,
                        manualDisconnectPausedAuto = if (shouldResetManualPause) false else it.manualDisconnectPausedAuto,
                        showSystemWifiHint = status.isCurrentWifiSonyCamera &&
                            it.connectionState == ConnectionState.DISCONNECTED
                    )
                }

                // Auto-connect if enabled, not manually disconnected, and a saved camera or camera gateway is active
                val latestPaused = if (shouldResetManualPause) false else state.manualDisconnectPausedAuto
                if (settings.value.autoConnectCamera &&
                    !latestPaused &&
                    !autoConnectTriggeredThisVisit.get() &&
                    cameras.isNotEmpty()
                ) {
                    val target = cameras.firstOrNull { it.ssid == status.connectedCameraSsid }
                        ?: cameras.firstOrNull { it.ssid in status.detectedCameraSsids }
                    if (target != null) {
                        autoConnectTriggeredThisVisit.set(true)
                        connectToSavedCamera(target)
                    } else if (status.isCameraGatewayActive) {
                        autoConnectTriggeredThisVisit.set(true)
                        connectCurrentWifi()
                    }
                }

                delay(6_000L)
            }
        }
    }

    fun stopNearbyCameraScan() {
        nearbyScanJob?.cancel()
        nearbyScanJob = null
    }

    // ── Saved Camera Management ──────────────────────────────────────────

    fun saveCameraAndConnect(
        ssid: String,
        password: String,
        modelName: String? = null,
        macAddress: String? = null
    ) {
        val saved = savedCameraStore.saveOrUpdate(ssid, password, modelName, macAddress)
        _uiState.update {
            it.copy(
                route = AppRoute.CONNECT,
                manualDisconnectPausedAuto = false,
                snackbarMessage = appContext.getString(R.string.qr_parsed_success, saved.displayTitle)
            )
        }
        connectToSavedCamera(saved)
    }

    fun deleteSavedCamera(cameraId: String) {
        savedCameraStore.delete(cameraId)
    }

    // ── Connection Flow (In-App Direct Wi-Fi + PTP/IP) ───────────────────

    fun connectToSavedCamera(camera: SavedCamera) {
        connectJob?.cancel()
        stopNearbyCameraScan()
        connectJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    route = AppRoute.CONNECT,
                    activeCamera = camera,
                    connectionState = ConnectionState.CONNECTING_WIFI,
                    statusMessage = appContext.getString(R.string.status_connecting_wifi, camera.ssid),
                    errorMessage = null,
                    manualDisconnectPausedAuto = false,
                    showSystemWifiHint = false
                )
            }

            val liveBssid = _uiState.value.nearbyWifi.detectedBssidBySsid[camera.ssid]
            val leaseResult = wifiManager.connectToSavedCamera(
                camera = camera,
                liveScannedBssid = liveBssid,
                onNetworkLost = { handleUnexpectedWifiLost() }
            )

            if (leaseResult.isFailure) {
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionState.ERROR,
                        errorMessage = appContext.getString(R.string.error_wifi_connect_failed, camera.ssid),
                        statusMessage = appContext.getString(R.string.status_wifi_disconnected)
                    )
                }
                return@launch
            }

            val lease = leaseResult.getOrThrow()
            val observedBssid = wifiManager.currentLease?.observedBssid ?: lease.observedBssid ?: liveBssid
            if (observedBssid != null) {
                savedCameraStore.updateLearnedBssid(camera.ssid, observedBssid)
            }
            // Brief settle delay so camera DHCP / TCP stack finishes initializing after association
            delay(500)
            establishPtpAndLoadGallery(
                network = lease.network,
                savedCamera = camera,
                observedBssid = observedBssid,
                viaNetworkSpecifier = lease.isAppManaged
            )
        }
    }

    /** Fallback flow when the user already joined camera Wi-Fi in Android system settings */
    fun connectCurrentWifi() {
        connectJob?.cancel()
        stopNearbyCameraScan()
        connectJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    route = AppRoute.CONNECT,
                    connectionState = ConnectionState.CONNECTING_WIFI,
                    statusMessage = appContext.getString(R.string.status_binding_wifi),
                    errorMessage = null,
                    manualDisconnectPausedAuto = false
                )
            }

            val lease = wifiManager.bindCurrentWifi(
                onNetworkLost = { handleUnexpectedWifiLost() }
            )
            val matchedCamera = savedCameras.value.firstOrNull { it.ssid == lease.ssid }
            establishPtpAndLoadGallery(lease.network, matchedCamera, lease.observedBssid)
        }
    }

    private suspend fun establishPtpAndLoadGallery(
        network: android.net.Network?,
        savedCamera: SavedCamera?,
        observedBssid: String? = null,
        viaNetworkSpecifier: Boolean = false
    ) {
        val cameraIp = cameraClient.getGatewayIp(appContext, network) ?: "192.168.122.1"
        _uiState.update {
            it.copy(
                cameraIp = cameraIp,
                connectionState = ConnectionState.CONNECTING_PTP,
                statusMessage = appContext.getString(R.string.status_connecting_ptp, cameraIp)
            )
        }

        // Retry PTP handshake once after short delay (some Sony bodies open port 15740 ~1s after Wi-Fi join)
        var connectResult = cameraClient.connectToCamera(cameraIp)
        if (connectResult.isFailure) {
            delay(1200)
            connectResult = cameraClient.connectToCamera(cameraIp)
        }

        if (connectResult.isFailure) {
            val detail = connectResult.exceptionOrNull()?.let {
                "${it.javaClass.simpleName}: ${it.message}"
            } ?: "Unknown error"
            wifiManager.releaseWifi()
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.ERROR,
                    errorMessage = appContext.getString(R.string.error_ptp_connect_failed, cameraIp, detail),
                    statusMessage = appContext.getString(R.string.status_ready)
                )
            }
            return
        }

        val modelName = connectResult.getOrDefault("Sony Camera")
        val finalBssid = wifiManager.currentLease?.observedBssid
            ?: observedBssid
            ?: wifiManager.getCurrentWifiBssid(network)
        if (savedCamera != null) {
            savedCameraStore.markConnected(
                ssid = savedCamera.ssid,
                detectedModelName = modelName,
                observedBssid = finalBssid,
                viaNetworkSpecifier = viaNetworkSpecifier
            )
        }

        _uiState.update {
            it.copy(
                cameraModelName = modelName,
                statusMessage = appContext.getString(R.string.status_listing_photos, modelName)
            )
        }

        val listResult = cameraClient.getPhotoList()
        if (listResult.isFailure) {
            cameraClient.disconnect()
            wifiManager.releaseWifi()
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.ERROR,
                    errorMessage = appContext.getString(
                        R.string.error_list_failed,
                        listResult.exceptionOrNull()?.message.orEmpty()
                    )
                )
            }
            return
        }

        val items = listResult.getOrDefault(emptyList())
        if (items.isEmpty()) {
            cameraClient.disconnect()
            wifiManager.releaseWifi()
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.ERROR,
                    errorMessage = appContext.getString(R.string.error_no_photos)
                )
            }
            return
        }

        // Dual-layer deduplication scan
        _uiState.update {
            it.copy(statusMessage = appContext.getString(R.string.status_scanning_local))
        }
        val dedup = withContext(Dispatchers.IO) {
            val scan = MediaSaver.scanExistingFiles(appContext, settings.value)
            historyStore.matchDownloaded(items, scan.entries, scan.succeeded)
        }

        // Check if previous session left unfinished transfers
        val savedPendingFps = withContext(Dispatchers.IO) {
            pendingQueueStore.loadPendingFingerprints()
        }.toSet()
        val resumable = items.filter {
            it.fingerprint in savedPendingFps && it.fingerprint !in dedup.downloadedFingerprints
        }

        _uiState.update {
            it.copy(
                route = AppRoute.GALLERY,
                connectionState = ConnectionState.READY,
                activeCamera = savedCamera,
                cameraModelName = modelName,
                contents = items,
                selectedFingerprints = emptySet(),
                downloadedFingerprints = dedup.downloadedFingerprints,
                localUriByFingerprint = dedup.localUriByFingerprint,
                pendingResumeItems = resumable,
                statusMessage = appContext.getString(R.string.status_connected_summary, items.size, modelName)
            )
        }
    }

    fun refreshGallery() {
        if (_uiState.value.connectionState != ConnectionState.READY || _uiState.value.isTransferring) return
        viewModelScope.launch {
            val listResult = cameraClient.getPhotoList()
            if (listResult.isSuccess) {
                val items = listResult.getOrDefault(emptyList())
                val dedup = withContext(Dispatchers.IO) {
                    val scan = MediaSaver.scanExistingFiles(appContext, settings.value)
                    historyStore.matchDownloaded(items, scan.entries, scan.succeeded)
                }
                _uiState.update { state ->
                    val validFps = items.map { it.fingerprint }.toSet()
                    state.copy(
                        contents = items,
                        selectedFingerprints = state.selectedFingerprints.intersect(validFps),
                        downloadedFingerprints = dedup.downloadedFingerprints,
                        localUriByFingerprint = dedup.localUriByFingerprint,
                        statusMessage = appContext.getString(
                            R.string.status_connected_summary,
                            items.size,
                            state.cameraModelName
                        )
                    )
                }
            }
        }
    }

    private fun handleUnexpectedWifiLost() {
        // If actively transferring, let the transfer loop's auto-reconnect recover gracefully!
        if (_uiState.value.isTransferring) {
            Log.w(TAG, "Wi-Fi lost during transfer — letting transfer auto-recovery handle it")
            return
        }
        cameraClient.forceAbort()
        _uiState.update {
            it.copy(
                route = AppRoute.CONNECT,
                connectionState = ConnectionState.DISCONNECTED,
                statusMessage = appContext.getString(R.string.status_wifi_disconnected)
            )
        }
        startNearbyCameraScan()
    }

    /**
     * Cleanly disconnects PTP/IP and releases camera Wi-Fi without ever blocking the UI thread.
     */
    fun disconnect(manualByUser: Boolean = true) {
        connectJob?.cancel()
        if (_uiState.value.isTransferring) {
            userCancelledImmediately.set(true)
            stopAfterCurrentFlag.set(true)
            transferJob?.cancel()
            DownloadForegroundService.stop(appContext, showCompletionNotice = false)
        }

        val wasAppManaged = wifiManager.currentLease?.isAppManaged == true
        autoConnectTriggeredThisVisit.set(false)

        // Update UI immediately (< 1ms) so Main Thread can never ANR
        _uiState.update { state ->
            UiState(
                route = AppRoute.CONNECT,
                connectionState = ConnectionState.DISCONNECTED,
                statusMessage = if (wasAppManaged) {
                    appContext.getString(R.string.status_wifi_released)
                } else {
                    appContext.getString(R.string.status_ready)
                },
                manualDisconnectPausedAuto = manualByUser,
                showSystemWifiHint = false,
                cacheSizeBytes = state.cacheSizeBytes,
                snackbarMessage = if (wasAppManaged) {
                    appContext.getString(R.string.status_wifi_released)
                } else null
            )
        }

        // Perform all socket & network teardown strictly off the Main Thread
        ioCleanupScope.launch {
            cameraClient.forceAbort()
            activeStreamHandle.getAndSet(null)?.let {
                MediaSaver.cleanupFailedStream(appContext, it)
            }
            val releasedAppWifi = wifiManager.releaseWifi()
            val stillOnSystemCameraWifi = !releasedAppWifi &&
                (wifiManager.isSonyCameraGatewayActive() ||
                    wifiManager.getCurrentWifiSsid()?.startsWith("DIRECT-", ignoreCase = true) == true)
            if (stillOnSystemCameraWifi) {
                _uiState.update { it.copy(showSystemWifiHint = true) }
            }
        }
        startNearbyCameraScan()
    }

    // ── Filtering & Rich Selection Modes ─────────────────────────────────

    fun setFilter(filter: GalleryFilter) {
        _uiState.update { it.copy(activeFilter = filter) }
    }

    fun filteredContents(state: UiState = _uiState.value): List<ContentItem> =
        GalleryOrganizer.filterItems(state.contents, state.activeFilter, state.downloadedFingerprints)

    fun toggleSelection(item: ContentItem) {
        _uiState.update { state ->
            val next = state.selectedFingerprints.toMutableSet()
            if (item.fingerprint in next) next.remove(item.fingerprint) else next.add(item.fingerprint)
            state.copy(selectedFingerprints = next)
        }
    }

    fun toggleDaySelection(dayItems: List<ContentItem>) {
        _uiState.update { state ->
            state.copy(
                selectedFingerprints = GalleryOrganizer.toggleDaySelection(
                    state.selectedFingerprints,
                    dayItems,
                    state.downloadedFingerprints
                )
            )
        }
    }

    fun selectAllUndownloaded() {
        _uiState.update { state ->
            state.copy(
                selectedFingerprints = GalleryOrganizer.selectUndownloaded(
                    state.contents,
                    state.downloadedFingerprints
                )
            )
        }
    }

    fun selectAllVisible() {
        _uiState.update { state ->
            val visible = filteredContents(state)
            state.copy(selectedFingerprints = visible.map { it.fingerprint }.toSet())
        }
    }

    fun selectByType(type: PhotoType) {
        _uiState.update { state ->
            state.copy(selectedFingerprints = GalleryOrganizer.selectByType(state.contents, type))
        }
    }

    fun invertVisibleSelection() {
        _uiState.update { state ->
            val visible = filteredContents(state)
            state.copy(
                selectedFingerprints = GalleryOrganizer.invertSelection(
                    state.selectedFingerprints,
                    visible
                )
            )
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedFingerprints = emptySet()) }
    }

    fun dismissPendingResumeBanner() {
        pendingQueueStore.clear()
        _uiState.update { it.copy(pendingResumeItems = emptyList()) }
    }

    fun resumeLastSessionQueue() {
        val items = _uiState.value.pendingResumeItems
        if (items.isEmpty()) return
        _uiState.update { it.copy(pendingResumeItems = emptyList()) }
        enqueueAndStartTransfer(items)
    }

    // ── Thumbnails (Disk + Memory Cache, Bounded Concurrency) ────────────

    suspend fun loadThumbnailBitmap(item: ContentItem): Bitmap? {
        val cacheKey = hashKey(item.fingerprint)
        memoryThumbCache.get(cacheKey)?.let { return it }

        return withContext(Dispatchers.IO) {
            val diskFile = File(thumbCacheDir, "v2_$cacheKey.jpg")
            val orientFile = File(thumbCacheDir, "v2_$cacheKey.orient")

            // Restore persisted EXIF orientation if previously fetched
            if (!orientationByFingerprint.containsKey(item.fingerprint) && orientFile.exists()) {
                orientFile.readText().trim().toIntOrNull()?.let { savedOrient ->
                    orientationByFingerprint[item.fingerprint] = savedOrient
                }
            }

            val fromDiskCache = diskFile.exists() && diskFile.length() > 0L
            val thumbBytes: ByteArray? = if (fromDiskCache) {
                diskFile.readBytes()
            } else {
                thumbSemaphore.withPermit {
                    val res = cameraClient.getThumbnail(item.handle)
                    if (res.isSuccess) {
                        val bytes = res.getOrThrow()
                        try {
                            FileOutputStream(diskFile).use { it.write(bytes) }
                        } catch (_: Exception) {}
                        bytes
                    } else null
                }
            }

            if (thumbBytes == null) return@withContext null

            val resolvedOrient = orientationByFingerprint[item.fingerprint]
            val bmp = ExifHelper.decodeThumbnailBitmap(
                bytes = thumbBytes,
                knownOrientation = resolvedOrient,
                imageWidth = item.imageWidth,
                imageHeight = item.imageHeight,
                maxEdgePx = 420
            )
            if (!fromDiskCache) {
                Log.i(
                    TAG,
                    "Thumbnail ${item.filename}: ${thumbBytes.size}B, thumbExif=${ExifHelper.readOrientationFromBytes(thumbBytes)}, decoded=${bmp?.width}x${bmp?.height}"
                )
            }
            if (bmp != null) memoryThumbCache.put(cacheKey, bmp)
            bmp
        }
    }

    // ── Full-Resolution Photo Preview & EXIF Extraction ──────────────────

    suspend fun loadFullPreviewAndExif(item: ContentItem): PreviewState {
        if (item.photoType == PhotoType.VIDEO) {
            return PreviewState(isLoading = false, bitmap = loadThumbnailBitmap(item), exif = null)
        }

        val cacheKey = hashKey(item.fingerprint)
        memoryPreviewCache.get(cacheKey)?.takeIf { it.bitmap != null }?.let { return it }

        return withContext(Dispatchers.IO) {
            val ext = if (item.photoType == PhotoType.RAW) "arw" else "jpg"
            val diskFile = File(previewCacheDir, "$cacheKey.$ext")

            if (!diskFile.exists() || diskFile.length() == 0L) {
                trimPreviewCacheIfNeeded()
                val dl = cameraClient.downloadPreviewToFile(item.handle, item.fileSize, diskFile)
                if (dl.isFailure) {
                    return@withContext PreviewState(
                        isLoading = false,
                        error = dl.exceptionOrNull()?.message
                    )
                }
            }

            val exif = ExifHelper.readExif(diskFile)
            val orientation = exif?.orientation ?: androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
            if (orientation != androidx.exifinterface.media.ExifInterface.ORIENTATION_UNDEFINED &&
                orientation != androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
            ) {
                orientationByFingerprint[item.fingerprint] = orientation
                // Refresh grid thumbnail next time it composes with the verified EXIF orientation
                memoryThumbCache.remove(cacheKey)
            }
            val bmp = if (item.photoType == PhotoType.RAW && RawDecoderEngine.isAvailable(appContext)) {
                val quality = CodecPreferences(appContext).settings.value.rawDecodeQuality
                RawDecoderEngine.decodeFile(
                    context = appContext,
                    file = diskFile,
                    quality = quality,
                    fallbackExifOrientation = orientation
                ) ?: ExifHelper.decodePreviewBitmap(
                        file = diskFile,
                        photoType = item.photoType,
                        orientation = orientation,
                        maxEdgePx = 2560
                    )
            } else {
                ExifHelper.decodePreviewBitmap(
                    file = diskFile,
                    photoType = item.photoType,
                    orientation = orientation,
                    maxEdgePx = 2560
                )
            }
            val state = PreviewState(
                isLoading = false,
                bitmap = bmp,
                exif = exif,
                error = if (bmp == null) "Unable to decode preview" else null
            )
            if (bmp != null) {
                memoryPreviewCache.put(cacheKey, state)
            }
            refreshCacheSize()
            state
        }
    }

    private fun trimPreviewCacheIfNeeded() {
        try {
            val files = previewCacheDir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() }
                ?: return
            var total = files.sumOf { it.length() }
            for (file in files) {
                if (total <= MAX_PREVIEW_CACHE_BYTES) break
                val len = file.length()
                if (file.delete()) total -= len
            }
        } catch (_: Exception) {}
    }

    // ── Transfer Queue, Foreground Keep-Alive, Anti-Mistouch & Recovery ──

    fun startTransferSelected() {
        val state = _uiState.value
        val selected = state.contents.filter { it.fingerprint in state.selectedFingerprints }
        if (selected.isEmpty()) return
        _uiState.update { it.copy(selectedFingerprints = emptySet()) }
        enqueueAndStartTransfer(selected)
    }

    fun startTransferSingle(item: ContentItem) {
        enqueueAndStartTransfer(listOf(item))
    }

    private fun enqueueAndStartTransfer(items: List<ContentItem>) {
        if (items.isEmpty()) return
        val newTasks = items.map { TransferTask(item = it, status = TransferStatus.QUEUED) }

        _uiState.update { state ->
            val merged = if (state.isTransferring) {
                val existingFps = state.transferTasks.map { it.item.fingerprint }.toSet()
                state.transferTasks + newTasks.filterNot { it.item.fingerprint in existingFps }
            } else {
                newTasks
            }
            state.copy(
                transferTasks = merged,
                isTransferSheetVisible = true,
                stopAfterCurrentRequested = false,
                reconnectAttempt = 0
            )
        }

        if (transferJob?.isActive != true) {
            launchTransferLoop()
        }
    }

    fun showTransferSheet() {
        _uiState.update { it.copy(isTransferSheetVisible = true) }
    }

    fun minimizeTransferSheet() {
        _uiState.update { it.copy(isTransferSheetVisible = false) }
    }

    fun clearFinishedQueue() {
        if (_uiState.value.isTransferring) return
        pendingQueueStore.clear()
        _uiState.update {
            it.copy(
                transferTasks = emptyList(),
                isTransferSheetVisible = false,
                overallSpeedBytesPerSec = 0L,
                overallEtaSeconds = null
            )
        }
    }

    fun removeQueuedTask(fingerprint: String) {
        _uiState.update { state ->
            val updated = state.transferTasks.filterNot {
                it.item.fingerprint == fingerprint &&
                    (it.status == TransferStatus.QUEUED || it.status == TransferStatus.PAUSED || it.status == TransferStatus.FAILED)
            }
            state.copy(transferTasks = updated)
        }
        persistUnfinishedTasks()
    }

    fun resumePausedOrFailedTasks(onlyFailed: Boolean = false) {
        _uiState.update { state ->
            val updated = state.transferTasks.map { task ->
                val shouldReset = if (onlyFailed) {
                    task.status == TransferStatus.FAILED
                } else {
                    task.status == TransferStatus.PAUSED || task.status == TransferStatus.FAILED
                }
                if (shouldReset) {
                    task.copy(
                        status = TransferStatus.QUEUED,
                        bytesTransferred = 0L,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        errorMessage = null
                    )
                } else task
            }
            state.copy(
                transferTasks = updated,
                isTransferSheetVisible = true,
                stopAfterCurrentRequested = false
            )
        }
        if (transferJob?.isActive != true) {
            launchTransferLoop()
        }
    }

    // ── Anti-Mistouch Cancel Flow ────────────────────────────────────────

    fun requestCancelTransfer() {
        if (!_uiState.value.isTransferring) return
        _uiState.update { it.copy(showCancelConfirmDialog = true) }
    }

    fun dismissCancelDialog() {
        _uiState.update { it.copy(showCancelConfirmDialog = false) }
    }

    /** Gentle stop: lets current file finish cleanly without disrupting the PTP session */
    fun stopAfterCurrentFile() {
        stopAfterCurrentFlag.set(true)
        _uiState.update {
            it.copy(
                showCancelConfirmDialog = false,
                stopAfterCurrentRequested = true
            )
        }
    }

    /** Hard stop: aborts current file immediately on IO thread (never blocks Main Thread / zero ANR) */
    fun stopTransferImmediately() {
        userCancelledImmediately.set(true)
        stopAfterCurrentFlag.set(true)
        transferJob?.cancel()

        _uiState.update { state ->
            val pausedTasks = state.transferTasks.map { task ->
                if (task.status == TransferStatus.DOWNLOADING ||
                    task.status == TransferStatus.RECONNECTING ||
                    task.status == TransferStatus.QUEUED
                ) {
                    task.copy(
                        status = TransferStatus.PAUSED,
                        bytesTransferred = 0L,
                        speedBytesPerSec = 0L,
                        etaSeconds = null
                    )
                } else task
            }
            state.copy(
                showCancelConfirmDialog = false,
                stopAfterCurrentRequested = false,
                transferTasks = pausedTasks,
                isTransferring = false,
                reconnectAttempt = 0,
                overallSpeedBytesPerSec = 0L,
                overallEtaSeconds = null
            )
        }
        DownloadForegroundService.stop(appContext, showCompletionNotice = false)

        // Force-close blocked PTP socket & persist queue strictly off the Main Thread,
        // then quietly restore a clean PTP session so user can keep browsing or hit Resume.
        val ip = _uiState.value.cameraIp.ifBlank { "192.168.122.1" }
        ioCleanupScope.launch {
            cameraClient.forceAbort()
            activeStreamHandle.getAndSet(null)?.let {
                MediaSaver.cleanupFailedStream(appContext, it)
            }
            persistUnfinishedTasks()
            delay(400)
            if (_uiState.value.connectionState == ConnectionState.READY) {
                cameraClient.connectToCamera(ip)
            }
        }
    }

    private fun launchTransferLoop() {
        userCancelledImmediately.set(false)
        stopAfterCurrentFlag.set(false)

        transferJob = viewModelScope.launch {
            _uiState.update { it.copy(isTransferring = true, reconnectAttempt = 0) }
            persistUnfinishedTasks()

            try {
                while (isActive) {
                    if (stopAfterCurrentFlag.get()) {
                        markQueuedTasksPaused()
                        break
                    }

                    val nextIndex = _uiState.value.transferTasks.indexOfFirst {
                        it.status == TransferStatus.QUEUED
                    }
                    if (nextIndex == -1) break

                    val task = _uiState.value.transferTasks[nextIndex]
                    val succeeded = transferSingleWithRecovery(nextIndex, task)

                    persistUnfinishedTasks()
                    if (!succeeded && !cameraClient.isConnected && !userCancelledImmediately.get()) {
                        // Camera connection could not be restored after retries -> pause remaining cleanly
                        markQueuedTasksPaused()
                        break
                    }
                }
            } catch (_: CancellationException) {
                markQueuedTasksPaused()
            } finally {
                val finalTasks = _uiState.value.transferTasks
                val completedCount = finalTasks.count { it.status == TransferStatus.COMPLETED }
                val totalCount = finalTasks.size
                val anyPending = finalTasks.any {
                    it.status == TransferStatus.PAUSED ||
                        it.status == TransferStatus.FAILED ||
                        it.status == TransferStatus.QUEUED
                }

                if (!anyPending) {
                    pendingQueueStore.clear()
                } else {
                    persistUnfinishedTasks()
                }

                _uiState.update {
                    it.copy(
                        isTransferring = false,
                        stopAfterCurrentRequested = false,
                        reconnectAttempt = 0,
                        overallSpeedBytesPerSec = 0L,
                        overallEtaSeconds = null
                    )
                }

                DownloadForegroundService.stop(
                    context = appContext,
                    showCompletionNotice = !userCancelledImmediately.get() && completedCount > 0,
                    savedCount = completedCount,
                    totalCount = totalCount
                )
            }
        }
    }

    private suspend fun transferSingleWithRecovery(taskIndex: Int, initialTask: TransferTask): Boolean {
        if (userCancelledImmediately.get()) return false
        var currentItem = initialTask.item
        val currentSettings = settings.value
        val mediaType = if (currentItem.photoType == PhotoType.VIDEO) {
            MediaSaver.MediaType.VIDEO
        } else {
            MediaSaver.MediaType.IMAGE
        }

        // Write-layer duplicate guard: never let MediaStore silently auto-rename DCF files
        val expectedForCheck = currentItem.fileSize.takeIf { it > 0L }
            ?: cameraClient.getObjectSize(currentItem.handle)
        if (expectedForCheck > 0L && currentItem.fileSize <= 0L) {
            currentItem = currentItem.copy(fileSize = expectedForCheck)
        }
        val decision = withContext(Dispatchers.IO) {
            MediaSaver.prepareTarget(
                context = appContext,
                settings = currentSettings,
                filename = currentItem.safeFilename,
                type = mediaType,
                captureDate = currentItem.captureDate,
                expectedSize = expectedForCheck
            )
        }
        Log.i(TAG, "Target decision for ${currentItem.safeFilename} (size=$expectedForCheck): $decision")
        val targetFilename = when (decision) {
            is MediaSaver.TargetDecision.AlreadySaved -> {
                markTaskSkippedExisting(taskIndex, currentItem, decision.uri)
                return true
            }
            is MediaSaver.TargetDecision.WriteAs -> decision.filename
        }

        // Fast path: if this JPEG or RAW was already loaded in full-res preview cache, copy straight to gallery!
        if (currentItem.photoType == PhotoType.JPEG || currentItem.photoType == PhotoType.RAW) {
            val ext = if (currentItem.photoType == PhotoType.RAW) "arw" else "jpg"
            val cachedPreview = File(previewCacheDir, "${hashKey(currentItem.fingerprint)}.$ext")
            if (cachedPreview.exists() && cachedPreview.length() > 0L &&
                (currentItem.fileSize <= 0L || cachedPreview.length() == currentItem.fileSize)
            ) {
                updateTaskAt(taskIndex) {
                    it.copy(status = TransferStatus.DOWNLOADING, totalBytes = cachedPreview.length())
                }
                val copyRes = withContext(Dispatchers.IO) {
                    MediaSaver.copyCachedFileToDestination(
                        context = appContext,
                        settings = currentSettings,
                        cachedFile = cachedPreview,
                        filename = targetFilename,
                        type = MediaSaver.MediaType.IMAGE,
                        captureDate = currentItem.captureDate
                    )
                }
                if (copyRes.isSuccess) {
                    markTaskCompleted(taskIndex, currentItem, copyRes.getOrThrow(), cachedPreview.length())
                    return true
                }
            }
        }

        var attempt = 0
        while (attempt <= MAX_AUTO_RETRIES) {
            if (userCancelledImmediately.get()) return false

            val totalSize = currentItem.fileSize.takeIf { it > 0L }
                ?: cameraClient.getObjectSize(currentItem.handle)

            updateTaskAt(taskIndex) {
                it.copy(
                    item = currentItem,
                    status = TransferStatus.DOWNLOADING,
                    bytesTransferred = 0L,
                    totalBytes = totalSize,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    errorMessage = null
                )
            }

            val streamOpen = withContext(Dispatchers.IO) {
                MediaSaver.openOutputStream(
                    context = appContext,
                    settings = currentSettings,
                    filename = targetFilename,
                    type = mediaType,
                    captureDate = currentItem.captureDate
                )
            }
            if (streamOpen.isFailure) {
                val err = streamOpen.exceptionOrNull()?.message ?: "Storage write error"
                updateTaskAt(taskIndex) {
                    it.copy(status = TransferStatus.FAILED, errorMessage = err)
                }
                return false
            }

            val streamHandle = streamOpen.getOrThrow()
            activeStreamHandle.set(streamHandle)
            val tracker = SpeedEtaTracker().also { it.reset() }
            val lastProgressMs = AtomicLong(System.currentTimeMillis())
            val stalledFlag = AtomicBoolean(false)

            // 12-second stall watchdog: prevents permanent hang if Wi-Fi silently drops
            val watchdogJob = viewModelScope.launch(Dispatchers.Default) {
                while (isActive) {
                    delay(2_000L)
                    if (System.currentTimeMillis() - lastProgressMs.get() > STALL_WATCHDOG_MS) {
                        stalledFlag.set(true)
                        Log.w(TAG, "Transfer stalled > ${STALL_WATCHDOG_MS}ms on ${currentItem.filename}, aborting socket")
                        cameraClient.forceAbort()
                        break
                    }
                }
            }

            var lastNotifMs = 0L
            try {
                val dlResult = try {
                    cameraClient.downloadPhotoToStream(
                        handle = currentItem.handle,
                        totalSize = totalSize,
                        outputStream = streamHandle.stream
                    ) { read, expected ->
                        lastProgressMs.set(System.currentTimeMillis())
                        val now = System.currentTimeMillis()
                        val metrics = tracker.update(read, expected, now)
                        if (metrics != null) {
                            val (speed, fileEta) = metrics
                            updateTaskProgressAndOverall(taskIndex, read, expected, speed, fileEta)

                            if (now - lastNotifMs >= 700L) {
                                lastNotifMs = now
                                pushTransferNotification(taskIndex, currentItem, read, expected, speed, fileEta)
                            }
                        }
                    }
                } finally {
                    watchdogJob.cancel()
                }

                if (dlResult.isSuccess && !userCancelledImmediately.get() && !stalledFlag.get()) {
                    val finalized = withContext(NonCancellable + Dispatchers.IO) {
                        MediaSaver.finalizeStream(appContext, streamHandle)
                    }
                    activeStreamHandle.compareAndSet(streamHandle, null)
                    if (finalized) {
                        markTaskCompleted(taskIndex, currentItem, streamHandle.uri, totalSize)
                        return true
                    } else {
                        return false
                    }
                }

                // Always wipe partial output so corrupted files never remain in the gallery
                withContext(NonCancellable + Dispatchers.IO) {
                    MediaSaver.cleanupFailedStream(appContext, streamHandle)
                }
                activeStreamHandle.compareAndSet(streamHandle, null)

                if (userCancelledImmediately.get()) return false

                // Automatic tiered reconnection on network hiccup / stall
                attempt++
                if (attempt > MAX_AUTO_RETRIES) {
                    val reason = if (stalledFlag.get()) {
                        "Connection stalled"
                    } else {
                        dlResult.exceptionOrNull()?.message ?: "Transfer interrupted"
                    }
                    updateTaskAt(taskIndex) {
                        it.copy(
                            status = TransferStatus.FAILED,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            errorMessage = reason
                        )
                    }
                    return false
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    MediaSaver.cleanupFailedStream(appContext, streamHandle)
                }
                activeStreamHandle.compareAndSet(streamHandle, null)
                throw e
            }

            val recoveredItem = attemptAutoReconnectAndRelocate(taskIndex, currentItem, attempt)
            if (recoveredItem != null) {
                currentItem = recoveredItem
            } else {
                // Keep retrying until MAX_AUTO_RETRIES exhausted
                continue
            }
        }
        return false
    }

    /**
     * Tiered auto-recovery after a Wi-Fi hiccup or stall:
     * 1. Exponential backoff (2s -> 4s -> 6s)
     * 2. Re-binds or re-requests saved camera Wi-Fi if lost
     * 3. Rebuilds clean PTP/IP session
     * 4. Re-matches active & queued objects by stable fingerprint in case handles changed
     */
    private suspend fun attemptAutoReconnectAndRelocate(
        taskIndex: Int,
        targetItem: ContentItem,
        attempt: Int
    ): ContentItem? {
        _uiState.update { it.copy(reconnectAttempt = attempt) }
        updateTaskAt(taskIndex) {
            it.copy(
                status = TransferStatus.RECONNECTING,
                speedBytesPerSec = 0L,
                etaSeconds = null
            )
        }
        DownloadForegroundService.updateProgress(
            context = appContext,
            title = appContext.getString(R.string.notif_transfer_reconnecting, attempt),
            subtitle = targetItem.safeFilename,
            progressPct = -1
        )

        delay(attempt * 2_000L)
        if (userCancelledImmediately.get()) return null

        cameraClient.forceAbort()

        // Ensure Wi-Fi network is still bound (re-request saved camera Wi-Fi if needed)
        val savedCam = _uiState.value.activeCamera
        val network = if (wifiManager.currentLease?.network != null) {
            wifiManager.currentLease?.network
        } else if (savedCam != null) {
            wifiManager.connectToSavedCamera(savedCam, timeoutMs = 15_000L).getOrNull()?.network
        } else {
            wifiManager.bindCurrentWifi().network
        }

        val ip = cameraClient.getGatewayIp(appContext, network)
            ?: _uiState.value.cameraIp.ifBlank { "192.168.122.1" }

        val ptpRes = cameraClient.connectToCamera(ip)
        if (ptpRes.isFailure) return null

        // Refresh object handles and re-map remaining queue items by stable fingerprint
        val freshItems = cameraClient.getPhotoList().getOrNull() ?: return targetItem
        val byFingerprint = freshItems.associateBy { it.fingerprint }
        val byLegacy = freshItems.associateBy { it.legacyFingerprint }

        _uiState.update { state ->
            val remappedTasks = state.transferTasks.map { t ->
                val fresh = byFingerprint[t.item.fingerprint] ?: byLegacy[t.item.legacyFingerprint]
                if (fresh != null) t.copy(item = fresh) else t
            }
            state.copy(
                contents = freshItems,
                transferTasks = remappedTasks,
                reconnectAttempt = 0
            )
        }

        return byFingerprint[targetItem.fingerprint]
            ?: byLegacy[targetItem.legacyFingerprint]
            ?: targetItem
    }

    private fun updateTaskProgressAndOverall(
        taskIndex: Int,
        read: Long,
        expected: Long,
        speed: Long,
        fileEta: Long?
    ) {
        _uiState.update { state ->
            val list = state.transferTasks.toMutableList()
            if (taskIndex !in list.indices) return@update state
            list[taskIndex] = list[taskIndex].copy(
                bytesTransferred = read,
                totalBytes = expected,
                speedBytesPerSec = speed,
                etaSeconds = fileEta
            )

            val remainingAllBytes = list.sumOf { task ->
                when (task.status) {
                    TransferStatus.DOWNLOADING -> (task.totalBytes - task.bytesTransferred).coerceAtLeast(0L)
                    TransferStatus.QUEUED -> task.totalBytes.coerceAtLeast(0L)
                    else -> 0L
                }
            }
            val overallEta = SpeedEtaTracker.estimateEtaSeconds(remainingAllBytes, speed)
            state.copy(
                transferTasks = list,
                overallSpeedBytesPerSec = speed,
                overallEtaSeconds = overallEta
            )
        }
    }

    private fun pushTransferNotification(
        taskIndex: Int,
        item: ContentItem,
        read: Long,
        expected: Long,
        speed: Long,
        eta: Long?
    ) {
        val total = _uiState.value.transferTasks.size
        val pct = if (expected > 0L) ((read * 100L) / expected).toInt().coerceIn(0, 100) else -1
        val etaStr = formatEtaText(eta)
        DownloadForegroundService.updateProgress(
            context = appContext,
            title = appContext.getString(R.string.notif_transfer_title, taskIndex + 1, total, item.safeFilename),
            subtitle = "${formatTransferSpeed(speed)} · $etaStr",
            progressPct = pct
        )
    }

    private fun markTaskCompleted(taskIndex: Int, item: ContentItem, savedUri: String, finalBytes: Long) {
        historyStore.recordDownload(item, savedUri)
        _localLibraryVersion.update { it + 1L }
        _uiState.update { state ->
            val list = state.transferTasks.toMutableList()
            if (taskIndex in list.indices) {
                list[taskIndex] = list[taskIndex].copy(
                    status = TransferStatus.COMPLETED,
                    bytesTransferred = finalBytes,
                    totalBytes = finalBytes,
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L,
                    savedUri = savedUri
                )
            }
            state.copy(
                transferTasks = list,
                downloadedFingerprints = state.downloadedFingerprints + item.fingerprint,
                localUriByFingerprint = state.localUriByFingerprint + (item.fingerprint to savedUri)
            )
        }
    }

    private fun markTaskSkippedExisting(taskIndex: Int, item: ContentItem, savedUri: String) {
        historyStore.recordDownload(item, savedUri)
        _uiState.update { state ->
            val list = state.transferTasks.toMutableList()
            if (taskIndex in list.indices) {
                list[taskIndex] = list[taskIndex].copy(
                    item = item,
                    status = TransferStatus.SKIPPED,
                    bytesTransferred = item.fileSize,
                    totalBytes = item.fileSize,
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L,
                    savedUri = savedUri
                )
            }
            state.copy(
                transferTasks = list,
                downloadedFingerprints = state.downloadedFingerprints + item.fingerprint,
                localUriByFingerprint = state.localUriByFingerprint + (item.fingerprint to savedUri)
            )
        }
    }

    private fun markQueuedTasksPaused() {
        _uiState.update { state ->
            val updated = state.transferTasks.map { task ->
                if (task.status == TransferStatus.QUEUED || task.status == TransferStatus.RECONNECTING) {
                    task.copy(status = TransferStatus.PAUSED, speedBytesPerSec = 0L, etaSeconds = null)
                } else task
            }
            state.copy(transferTasks = updated)
        }
    }

    private fun persistUnfinishedTasks() {
        val unfinished = _uiState.value.transferTasks
            .filter {
                it.status == TransferStatus.QUEUED ||
                    it.status == TransferStatus.DOWNLOADING ||
                    it.status == TransferStatus.RECONNECTING ||
                    it.status == TransferStatus.PAUSED ||
                    it.status == TransferStatus.FAILED
            }
            .map { it.item.fingerprint }
        pendingQueueStore.savePendingFingerprints(unfinished)
    }

    private fun updateTaskAt(index: Int, transform: (TransferTask) -> TransferTask) {
        _uiState.update { state ->
            val list = state.transferTasks.toMutableList()
            if (index !in list.indices) return@update state
            list[index] = transform(list[index])
            state.copy(transferTasks = list)
        }
    }

    // ── Settings Actions ─────────────────────────────────────────────────

    fun setMediaStorePath(path: String) {
        preferences.setMediaStorePath(path)
        rescanDeduplication()
    }

    fun setSafFolder(uriString: String, displayName: String) {
        preferences.setSafFolder(uriString, displayName)
        rescanDeduplication()
    }

    fun setOrganizeByDate(enabled: Boolean) {
        preferences.setOrganizeByDate(enabled)
    }

    fun setAutoConnectCamera(enabled: Boolean) {
        preferences.setAutoConnectCamera(enabled)
        if (enabled) {
            _uiState.update { it.copy(manualDisconnectPausedAuto = false) }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        preferences.setThemeMode(mode)
    }

    fun setUseDynamicColor(enabled: Boolean) {
        preferences.setUseDynamicColor(enabled)
    }

    fun setLanguage(tag: String) {
        preferences.setLanguageTag(tag)
        val locales = if (tag.isBlank()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
        AppCompatDelegate.setApplicationLocales(locales)
    }

    fun clearCaches() {
        viewModelScope.launch(Dispatchers.IO) {
            memoryThumbCache.evictAll()
            memoryPreviewCache.evictAll()
            RawDecoderEngine.clearCache()
            thumbCacheDir.listFiles()?.forEach { it.delete() }
            previewCacheDir.listFiles()?.forEach { it.delete() }
            localArwThumbCacheDir.listFiles()?.forEach { it.delete() }
            refreshCacheSize()
            _uiState.update {
                it.copy(snackbarMessage = appContext.getString(R.string.settings_cache_cleared))
            }
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val size = directorySize(thumbCacheDir) +
                directorySize(previewCacheDir) +
                directorySize(localArwThumbCacheDir)
            _uiState.update { it.copy(cacheSizeBytes = size) }
        }
    }

    private fun rescanDeduplication() {
        if (_uiState.value.contents.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            refreshDeduplicationSync()
        }
    }

    private fun refreshDeduplicationSync() {
        val items = _uiState.value.contents
        if (items.isEmpty()) return
        val scan = MediaSaver.scanExistingFiles(appContext, settings.value)
        val dedup = historyStore.matchDownloaded(items, scan.entries, scan.succeeded)
        _uiState.update {
            it.copy(
                downloadedFingerprints = dedup.downloadedFingerprints,
                localUriByFingerprint = dedup.localUriByFingerprint
            )
        }
    }

    fun formatEtaText(etaSeconds: Long?): String {
        if (etaSeconds == null) return appContext.getString(R.string.transfer_eta_calculating)
        val hours = etaSeconds / 3600
        val mins = (etaSeconds % 3600) / 60
        val secs = etaSeconds % 60
        return when {
            hours > 0 -> appContext.getString(R.string.transfer_eta_hours, hours.toInt(), mins.toInt())
            mins > 0 -> appContext.getString(R.string.transfer_eta_minutes, mins.toInt(), secs.toInt())
            else -> appContext.getString(R.string.transfer_eta_seconds, secs.toInt())
        }
    }

    private fun directorySize(dir: File): Long =
        dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    private fun hashKey(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    override fun onCleared() {
        stopNearbyCameraScan()
        if (_uiState.value.isTransferring) {
            DownloadForegroundService.stop(appContext, showCompletionNotice = false)
        }
        ioCleanupScope.launch {
            cameraClient.forceAbort()
            activeStreamHandle.getAndSet(null)?.let {
                MediaSaver.cleanupFailedStream(appContext, it)
            }
            wifiManager.releaseWifi()
        }
        super.onCleared()
    }
}
