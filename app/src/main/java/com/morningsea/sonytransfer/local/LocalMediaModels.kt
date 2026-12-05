package com.morningsea.sonytransfer.local

import com.morningsea.sonytransfer.ptp.PhotoType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Represents a locally stored photo, Sony `.ARW` RAW file, or video discovered
 * in either the configured download folder or a device MediaStore album.
 */
data class LocalMediaItem(
    val id: String,
    val uriString: String,
    val displayName: String,
    val relativePath: String?,
    val bucketId: String?,
    val bucketName: String?,
    val mimeType: String,
    val fileSize: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val captureDateMs: Long,
    val photoType: PhotoType,
    val isMediaStore: Boolean
) {
    val captureDate: Date?
        get() = captureDateMs.takeIf { it > 0L }?.let { Date(it) }

    val isVideo: Boolean
        get() = photoType == PhotoType.VIDEO

    val is4K: Boolean
        get() = isVideo && maxOf(width, height) >= 3840
}

/**
 * Active browse target inside the offline Local Photo Manager.
 * Always resets to [DownloadFolder] when re-entering the Photos tab.
 */
sealed interface LocalBrowseScope {
    data object DownloadFolder : LocalBrowseScope
    data object AllDeviceMedia : LocalBrowseScope
    data class DeviceAlbum(val bucketId: String, val bucketName: String) : LocalBrowseScope
}

data class LocalAlbumSummary(
    val bucketId: String,
    val bucketName: String,
    val count: Int
)

enum class LocalMediaFilter { ALL, JPEG, RAW, VIDEO }

enum class LocalSortOrder { DATE_DESC, DATE_ASC, SIZE_DESC }

data class LocalDateSection(
    val dateKey: String,
    val representativeDate: Date?,
    val items: List<LocalMediaItem>
)

/**
 * Pure JVM organizer for filtering, sorting, grouping, and multi-selecting local media.
 */
object LocalGalleryOrganizer {

    fun filterItems(
        items: List<LocalMediaItem>,
        filter: LocalMediaFilter
    ): List<LocalMediaItem> = when (filter) {
        LocalMediaFilter.ALL -> items
        LocalMediaFilter.JPEG -> items.filter { it.photoType == PhotoType.JPEG }
        LocalMediaFilter.RAW -> items.filter { it.photoType == PhotoType.RAW }
        LocalMediaFilter.VIDEO -> items.filter { it.photoType == PhotoType.VIDEO }
    }

    fun sortItems(
        items: List<LocalMediaItem>,
        sortOrder: LocalSortOrder
    ): List<LocalMediaItem> = when (sortOrder) {
        LocalSortOrder.DATE_DESC -> items.sortedWith(
            compareByDescending<LocalMediaItem> { it.captureDateMs }
                .thenByDescending { it.displayName.lowercase() }
        )
        LocalSortOrder.DATE_ASC -> items.sortedWith(
            compareBy<LocalMediaItem> { if (it.captureDateMs > 0L) 0 else 1 }
                .thenBy { it.captureDateMs }
                .thenBy { it.displayName.lowercase() }
        )
        LocalSortOrder.SIZE_DESC -> items.sortedWith(
            compareByDescending<LocalMediaItem> { it.fileSize }
                .thenByDescending { it.captureDateMs }
        )
    }

    /**
     * Groups already-sorted [items] into calendar sections (`YYYY-MM-DD`) when sorting by date,
     * or returns a single flat section when sorting by file size so largest files stay on top.
     */
    fun groupItems(
        items: List<LocalMediaItem>,
        sortOrder: LocalSortOrder,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<LocalDateSection> {
        if (items.isEmpty()) return emptyList()
        if (sortOrder == LocalSortOrder.SIZE_DESC) {
            return listOf(LocalDateSection(dateKey = "", representativeDate = null, items = items))
        }

        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }
        val grouped = LinkedHashMap<String, MutableList<LocalMediaItem>>()

        for (item in items) {
            val key = item.captureDate?.let { keyFmt.format(it) }.orEmpty()
            grouped.getOrPut(key) { mutableListOf() }.add(item)
        }

        val sortedEntries = when (sortOrder) {
            LocalSortOrder.DATE_DESC -> grouped.entries.sortedWith(
                compareByDescending<Map.Entry<String, MutableList<LocalMediaItem>>> { it.key.isNotEmpty() }
                    .thenByDescending { it.key }
            )
            LocalSortOrder.DATE_ASC -> grouped.entries.sortedWith(
                compareBy<Map.Entry<String, MutableList<LocalMediaItem>>> { if (it.key.isNotEmpty()) 0 else 1 }
                    .thenBy { it.key }
            )
            LocalSortOrder.SIZE_DESC -> grouped.entries.toList()
        }

        return sortedEntries.map { (key, list) ->
            LocalDateSection(
                dateKey = key,
                representativeDate = list.firstOrNull()?.captureDate,
                items = list
            )
        }
    }

    fun toggleDaySelection(
        currentSelection: Set<String>,
        dayItems: List<LocalMediaItem>
    ): Set<String> {
        val keys = dayItems.map { it.id }
        if (keys.isEmpty()) return currentSelection
        val keySet = keys.toSet()
        return if (keys.all { it in currentSelection }) {
            currentSelection - keySet
        } else {
            currentSelection + keySet
        }
    }

    fun invertSelection(
        currentSelection: Set<String>,
        visibleItems: List<LocalMediaItem>
    ): Set<String> {
        val visibleKeys = visibleItems.map { it.id }.toSet()
        val keepOther = currentSelection - visibleKeys
        val invertedVisible = visibleKeys - currentSelection
        return keepOther + invertedVisible
    }

    fun formatVideoDuration(durationMs: Long): String {
        if (durationMs <= 0L) return "0:00"
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(1L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }
}
