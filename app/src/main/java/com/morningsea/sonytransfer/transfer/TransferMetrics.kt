package com.morningsea.sonytransfer.transfer

import com.morningsea.sonytransfer.ptp.ContentItem
import com.morningsea.sonytransfer.ptp.PhotoType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Smoothed transfer speed & ETA calculator using exponential moving average (EWMA)
 * over discrete time samples so UI speed and remaining-time readouts stay readable
 * rather than flickering wildly on every TCP packet.
 */
class SpeedEtaTracker(
    private val ewmaAlpha: Double = 0.30,
    private val minSampleIntervalMs: Long = 200L
) {
    private var startTimeMs: Long = 0L
    private var lastSampleTimeMs: Long = 0L
    private var lastSampleBytes: Long = 0L
    private var smoothedBytesPerSec: Double = 0.0

    fun reset(nowMs: Long = System.currentTimeMillis()) {
        startTimeMs = nowMs
        lastSampleTimeMs = nowMs
        lastSampleBytes = 0L
        smoothedBytesPerSec = 0.0
    }

    /**
     * Records cumulative [bytesTransferred] at [nowMs] and returns `(speedBytesPerSec, etaSeconds)`.
     * Returns `null` if the sample falls inside [minSampleIntervalMs] to throttle UI updates,
     * unless [force] is true.
     */
    fun update(
        bytesTransferred: Long,
        totalBytes: Long,
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false
    ): Pair<Long, Long?>? {
        if (startTimeMs == 0L) reset(nowMs)
        val dt = nowMs - lastSampleTimeMs
        if (!force && dt < minSampleIntervalMs) return null

        val deltaBytes = (bytesTransferred - lastSampleBytes).coerceAtLeast(0L)
        if (dt > 0L) {
            val instantRate = (deltaBytes * 1000.0) / dt.toDouble()
            smoothedBytesPerSec = if (smoothedBytesPerSec <= 0.0) {
                instantRate
            } else {
                ewmaAlpha * instantRate + (1.0 - ewmaAlpha) * smoothedBytesPerSec
            }
            lastSampleTimeMs = nowMs
            lastSampleBytes = bytesTransferred
        }

        val speed = smoothedBytesPerSec.toLong().coerceAtLeast(0L)
        val eta = estimateEtaSeconds((totalBytes - bytesTransferred).coerceAtLeast(0L), speed)
        return speed to eta
    }

    companion object {
        fun estimateEtaSeconds(remainingBytes: Long, speedBytesPerSec: Long): Long? {
            if (remainingBytes <= 0L) return 0L
            if (speedBytesPerSec <= 0L) return null
            return ((remainingBytes + speedBytesPerSec - 1L) / speedBytesPerSec).coerceAtLeast(1L)
        }
    }
}

// ── Gallery Filtering, Date Grouping & Smart Selection ───────────────────

enum class GalleryFilter { ALL, UNDOWNLOADED, JPEG, RAW, VIDEO }

/**
 * A chronological group of camera media captured on the same calendar day (`YYYY-MM-DD`).
 */
data class DateSection(
    /** Calendar key `YYYY-MM-DD`, or empty string for items missing captureDate */
    val dateKey: String,
    /** Representative capture date for localized formatting */
    val representativeDate: Date?,
    val items: List<ContentItem>
)

object GalleryOrganizer {

    fun filterItems(
        items: List<ContentItem>,
        filter: GalleryFilter,
        downloadedFingerprints: Set<String>
    ): List<ContentItem> = when (filter) {
        GalleryFilter.ALL -> items
        GalleryFilter.UNDOWNLOADED -> items.filterNot { it.fingerprint in downloadedFingerprints }
        GalleryFilter.JPEG -> items.filter { it.photoType == PhotoType.JPEG }
        GalleryFilter.RAW -> items.filter { it.photoType == PhotoType.RAW }
        GalleryFilter.VIDEO -> items.filter { it.photoType == PhotoType.VIDEO }
    }

    /**
     * Groups [items] by local calendar day (`YYYY-MM-DD`) sorted newest day first,
     * with items lacking a capture date placed cleanly at the end.
     */
    fun groupByDate(
        items: List<ContentItem>,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<DateSection> {
        if (items.isEmpty()) return emptyList()
        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }
        val grouped = LinkedHashMap<String, MutableList<ContentItem>>()

        for (item in items) {
            val key = item.captureDate?.let { keyFmt.format(it) }.orEmpty()
            grouped.getOrPut(key) { mutableListOf() }.add(item)
        }

        return grouped.entries
            .sortedWith(compareByDescending<Map.Entry<String, MutableList<ContentItem>>> { it.key.isNotEmpty() }
                .thenByDescending { it.key })
            .map { (key, list) ->
                DateSection(
                    dateKey = key,
                    representativeDate = list.firstOrNull()?.captureDate,
                    items = list
                )
            }
    }

    /**
     * Toggles selection for a single date group:
     * - If all items in the day are already selected -> deselects the whole day.
     * - If the day has undownloaded items that aren't all selected -> selects undownloaded first
     *   (or if all undownloaded are already selected, selects the full day including saved items).
     */
    fun toggleDaySelection(
        currentSelection: Set<String>,
        dayItems: List<ContentItem>,
        downloadedFingerprints: Set<String>
    ): Set<String> {
        val dayKeys = dayItems.map { it.fingerprint }
        if (dayKeys.isEmpty()) return currentSelection

        val allSelected = dayKeys.all { it in currentSelection }
        if (allSelected) {
            return currentSelection - dayKeys.toSet()
        }

        val undownloadedKeys = dayItems
            .filterNot { it.fingerprint in downloadedFingerprints }
            .map { it.fingerprint }

        return if (undownloadedKeys.isNotEmpty() && !undownloadedKeys.all { it in currentSelection }) {
            currentSelection + undownloadedKeys
        } else {
            currentSelection + dayKeys
        }
    }

    fun selectUndownloaded(
        items: List<ContentItem>,
        downloadedFingerprints: Set<String>
    ): Set<String> = items
        .filterNot { it.fingerprint in downloadedFingerprints }
        .map { it.fingerprint }
        .toSet()

    fun selectByType(items: List<ContentItem>, type: PhotoType): Set<String> =
        items.filter { it.photoType == type }.map { it.fingerprint }.toSet()

    fun invertSelection(
        currentSelection: Set<String>,
        visibleItems: List<ContentItem>
    ): Set<String> {
        val visibleKeys = visibleItems.map { it.fingerprint }.toSet()
        val keepOther = currentSelection - visibleKeys
        val invertedVisible = visibleKeys - currentSelection
        return keepOther + invertedVisible
    }
}

// ── Human-Readable Formatting Helpers ────────────────────────────────────

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 10.0 -> String.format(Locale.US, "%.1f MB", mb)
        mb >= 1.0 -> String.format(Locale.US, "%.2f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}

fun formatTransferSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 KB/s"
    val kb = bytesPerSec / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB/s", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB/s", kb)
        else -> "$bytesPerSec B/s"
    }
}
