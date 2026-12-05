package com.morningsea.sonytransfer.local

import android.app.Application
import android.content.IntentSender
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.morningsea.sonytransfer.PreviewState
import com.morningsea.sonytransfer.R
import com.morningsea.sonytransfer.storage.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LocalGalleryUiState(
    val scope: LocalBrowseScope = LocalBrowseScope.DownloadFolder,
    val allItems: List<LocalMediaItem> = emptyList(),
    val albums: List<LocalAlbumSummary> = emptyList(),
    val activeFilter: LocalMediaFilter = LocalMediaFilter.ALL,
    val sortOrder: LocalSortOrder = LocalSortOrder.DATE_DESC,
    val selectedIds: Set<String> = emptySet(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val hasStoragePermission: Boolean = true,
    val isSafUnavailable: Boolean = false,
    val viewerItemId: String? = null,
    val confirmDeleteItems: List<LocalMediaItem> = emptyList(),
    val pendingSystemDeleteIntent: IntentSender? = null,
    val pendingSystemDeleteItems: List<LocalMediaItem> = emptyList(),
    val pendingAlreadyDeletedItems: List<LocalMediaItem> = emptyList(),
    val snackbarMessage: String? = null
) {
    val visibleItems: List<LocalMediaItem>
        get() = LocalGalleryOrganizer.sortItems(
            LocalGalleryOrganizer.filterItems(allItems, activeFilter),
            sortOrder
        )

    val sections: List<LocalDateSection>
        get() = LocalGalleryOrganizer.groupItems(visibleItems, sortOrder)
}

/**
 * Independent state holder for the offline Local Photo Management tab.
 * Isolated from CameraViewModel to keep camera PTP/transfer concerns cleanly decoupled.
 */
class LocalGalleryViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext get() = getApplication<Application>()

    private val _uiState = MutableStateFlow(LocalGalleryUiState())
    val uiState: StateFlow<LocalGalleryUiState> = _uiState.asStateFlow()

    private var scanJob: Job? = null
    private var hasLoadedOnce = false

    /**
     * Ensures the Photos tab has performed its initial scan without resetting an active
     * viewer, selection, or browse scope.
     */
    fun ensureInitialLoad(settings: AppSettings) {
        if (!hasLoadedOnce) {
            scanScope(_uiState.value.scope, settings, isPullToRefresh = false)
        }
    }

    /**
     * Called when the user explicitly switches to the Photos tab from another tab.
     * Always resets browse scope back to the configured DownloadFolder per user design.
     */
    fun onEnterPhotosTab(settings: AppSettings) {
        _uiState.update {
            it.copy(
                scope = LocalBrowseScope.DownloadFolder,
                selectedIds = emptySet(),
                viewerItemId = null
            )
        }
        scanScope(LocalBrowseScope.DownloadFolder, settings, isPullToRefresh = false)
    }

    /**
     * Rescans the currently active scope (DownloadFolder, AllDeviceMedia, or DeviceAlbum)
     * without resetting the user's selected scope (e.g., on pull-to-refresh or app resume).
     */
    fun refreshCurrentScope(settings: AppSettings, isPullToRefresh: Boolean = false) {
        scanScope(_uiState.value.scope, settings, isPullToRefresh = isPullToRefresh)
    }

    fun selectScope(scope: LocalBrowseScope, settings: AppSettings) {
        _uiState.update {
            it.copy(
                scope = scope,
                selectedIds = emptySet(),
                viewerItemId = null
            )
        }
        scanScope(scope, settings, isPullToRefresh = false)
    }

    private fun scanScope(scope: LocalBrowseScope, settings: AppSettings, isPullToRefresh: Boolean) {
        hasLoadedOnce = true
        scanJob?.cancel()
        _uiState.update {
            it.copy(
                isLoading = !isPullToRefresh && it.allItems.isEmpty(),
                isRefreshing = isPullToRefresh
            )
        }
        scanJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                LocalMediaRepository.queryMedia(appContext, settings, scope)
            }
            val validIds = result.items.map { it.id }.toSet()
            _uiState.update { state ->
                val retainedViewer = state.viewerItemId?.takeIf { it in validIds }
                state.copy(
                    allItems = result.items,
                    albums = result.albums,
                    selectedIds = state.selectedIds.intersect(validIds),
                    viewerItemId = retainedViewer,
                    isLoading = false,
                    isRefreshing = false,
                    hasStoragePermission = result.hasPermission,
                    isSafUnavailable = result.isSafUnavailable
                )
            }
        }
    }

    fun setFilter(filter: LocalMediaFilter) {
        _uiState.update { it.copy(activeFilter = filter) }
    }

    fun setSortOrder(order: LocalSortOrder) {
        _uiState.update { it.copy(sortOrder = order) }
    }

    fun toggleSelection(id: String) {
        _uiState.update { state ->
            val next = if (id in state.selectedIds) state.selectedIds - id else state.selectedIds + id
            state.copy(selectedIds = next)
        }
    }

    fun toggleDaySelection(dayItems: List<LocalMediaItem>) {
        _uiState.update { state ->
            state.copy(
                selectedIds = LocalGalleryOrganizer.toggleDaySelection(state.selectedIds, dayItems)
            )
        }
    }

    fun selectAllVisible() {
        _uiState.update { state ->
            state.copy(selectedIds = state.visibleItems.map { it.id }.toSet())
        }
    }

    fun invertVisibleSelection() {
        _uiState.update { state ->
            state.copy(
                selectedIds = LocalGalleryOrganizer.invertSelection(state.selectedIds, state.visibleItems)
            )
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedIds = emptySet()) }
    }

    fun openViewer(itemId: String) {
        _uiState.update { it.copy(viewerItemId = itemId) }
    }

    fun syncViewerItem(itemId: String) {
        _uiState.update { state ->
            if (state.viewerItemId != null && state.viewerItemId != itemId) {
                state.copy(viewerItemId = itemId)
            } else {
                state
            }
        }
    }

    fun closeViewer() {
        _uiState.update { it.copy(viewerItemId = null) }
    }

    fun requestDelete(items: List<LocalMediaItem>) {
        if (items.isEmpty()) return
        _uiState.update { it.copy(confirmDeleteItems = items) }
    }

    fun requestDeleteSelected() {
        val state = _uiState.value
        val targets = state.allItems.filter { it.id in state.selectedIds }
        requestDelete(targets)
    }

    fun dismissDeleteDialog() {
        _uiState.update { it.copy(confirmDeleteItems = emptyList()) }
    }

    fun confirmDelete(onDeletedSync: (List<Pair<String, Long>>) -> Unit) {
        val targets = _uiState.value.confirmDeleteItems
        if (targets.isEmpty()) return
        _uiState.update { it.copy(confirmDeleteItems = emptyList()) }

        viewModelScope.launch {
            when (val outcome = LocalMediaRepository.deleteItems(appContext, targets)) {
                is LocalMediaRepository.DeleteOutcome.Completed -> {
                    applyDeletedItems(
                        deleted = outcome.deletedItems,
                        failedCount = outcome.failedCount,
                        onDeletedSync = onDeletedSync
                    )
                }
                is LocalMediaRepository.DeleteOutcome.NeedsSystemApproval -> {
                    _uiState.update {
                        it.copy(
                            pendingSystemDeleteIntent = outcome.intentSender,
                            pendingSystemDeleteItems = outcome.pendingItems,
                            pendingAlreadyDeletedItems = outcome.alreadyDeleted
                        )
                    }
                }
            }
        }
    }

    fun onSystemDeleteResult(
        approved: Boolean,
        onDeletedSync: (List<Pair<String, Long>>) -> Unit
    ) {
        val state = _uiState.value
        val already = state.pendingAlreadyDeletedItems
        val pending = state.pendingSystemDeleteItems
        _uiState.update {
            it.copy(
                pendingSystemDeleteIntent = null,
                pendingSystemDeleteItems = emptyList(),
                pendingAlreadyDeletedItems = emptyList()
            )
        }
        val combinedDeleted = if (approved) already + pending else already
        val failed = if (approved) 0 else pending.size
        if (combinedDeleted.isNotEmpty() || failed > 0) {
            applyDeletedItems(combinedDeleted, failed, onDeletedSync)
        }
    }

    private fun applyDeletedItems(
        deleted: List<LocalMediaItem>,
        failedCount: Int,
        onDeletedSync: (List<Pair<String, Long>>) -> Unit
    ) {
        val deletedIds = deleted.map { it.id }.toSet()
        if (deleted.isNotEmpty()) {
            onDeletedSync(deleted.map { it.displayName to it.fileSize })
        }

        val freedBytes = deleted.sumOf { it.fileSize.coerceAtLeast(0L) }
        val message = when {
            deleted.isNotEmpty() && failedCount == 0 -> appContext.getString(
                R.string.local_deleted_summary,
                deleted.size,
                com.morningsea.sonytransfer.transfer.formatFileSize(freedBytes)
            )
            deleted.isNotEmpty() && failedCount > 0 -> appContext.getString(
                R.string.local_deleted_partial,
                deleted.size,
                failedCount
            )
            failedCount > 0 -> appContext.getString(R.string.local_delete_failed)
            else -> null
        }

        _uiState.update { state ->
            val oldVisible = state.visibleItems
            val remaining = state.allItems.filterNot { it.id in deletedIds }
            val nextViewerId = resolveNextViewerId(
                oldVisible = oldVisible,
                deletedIds = deletedIds,
                currentViewerId = state.viewerItemId
            )
            state.copy(
                allItems = remaining,
                selectedIds = state.selectedIds - deletedIds,
                viewerItemId = nextViewerId,
                snackbarMessage = message
            )
        }
    }

    private fun resolveNextViewerId(
        oldVisible: List<LocalMediaItem>,
        deletedIds: Set<String>,
        currentViewerId: String?
    ): String? {
        if (currentViewerId == null) return null
        if (currentViewerId !in deletedIds) return currentViewerId
        val oldIdx = oldVisible.indexOfFirst { it.id == currentViewerId }
        val surviving = oldVisible.filterNot { it.id in deletedIds }
        if (surviving.isEmpty()) return null
        if (oldIdx < 0) return surviving.first().id
        val clampedIdx = oldIdx.coerceIn(0, surviving.lastIndex)
        return surviving[clampedIdx].id
    }

    fun clearLocalCaches() {
        viewModelScope.launch(Dispatchers.IO) {
            LocalMediaRepository.clearThumbnailCaches(appContext)
        }
    }

    fun dismissSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    suspend fun loadGridThumbnail(item: LocalMediaItem): Bitmap? =
        LocalMediaRepository.loadGridThumbnail(appContext, item)

    suspend fun loadFullPreviewAndExif(item: LocalMediaItem): PreviewState =
        LocalMediaRepository.loadFullPreviewAndExif(appContext, item)
}
