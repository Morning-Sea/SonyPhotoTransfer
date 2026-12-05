package com.morningsea.sonytransfer.local

import com.morningsea.sonytransfer.ptp.PhotoType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class LocalGalleryOrganizerTest {

    private fun sampleItem(
        id: String,
        name: String,
        size: Long,
        captureMs: Long,
        type: PhotoType,
        width: Int = 6000,
        height: Int = 4000,
        durationMs: Long = 0L
    ) = LocalMediaItem(
        id = id,
        uriString = "content://media/external/$id",
        displayName = name,
        relativePath = "DCIM/SonyTransfer/",
        bucketId = "1",
        bucketName = "SonyTransfer",
        mimeType = if (type == PhotoType.VIDEO) "video/mp4" else "image/jpeg",
        fileSize = size,
        width = width,
        height = height,
        durationMs = durationMs,
        captureDateMs = captureMs,
        photoType = type,
        isMediaStore = true
    )

    @Test
    fun filtersAndSortsByDateDescDateAscAndSizeDesc() {
        val jpg = sampleItem("1", "DSC0001.JPG", 5_000_000L, 1_700_000_000_000L, PhotoType.JPEG)
        val raw = sampleItem("2", "DSC0002.ARW", 25_000_000L, 1_700_100_000_000L, PhotoType.RAW)
        val vid = sampleItem("3", "C0950.MP4", 1_895_876_450L, 1_699_900_000_000L, PhotoType.VIDEO, 3840, 2160, 151_155L)
        val noDate = sampleItem("4", "NODATE.JPG", 2_000_000L, 0L, PhotoType.JPEG)
        val all = listOf(jpg, raw, vid, noDate)

        assertEquals(4, LocalGalleryOrganizer.filterItems(all, LocalMediaFilter.ALL).size)
        assertEquals(listOf(jpg, noDate), LocalGalleryOrganizer.filterItems(all, LocalMediaFilter.JPEG))
        assertEquals(listOf(raw), LocalGalleryOrganizer.filterItems(all, LocalMediaFilter.RAW))
        assertEquals(listOf(vid), LocalGalleryOrganizer.filterItems(all, LocalMediaFilter.VIDEO))

        assertEquals(listOf(raw, jpg, vid, noDate), LocalGalleryOrganizer.sortItems(all, LocalSortOrder.DATE_DESC))
        assertEquals(listOf(vid, jpg, raw, noDate), LocalGalleryOrganizer.sortItems(all, LocalSortOrder.DATE_ASC))
        assertEquals(listOf(vid, raw, jpg, noDate), LocalGalleryOrganizer.sortItems(all, LocalSortOrder.SIZE_DESC))
    }

    @Test
    fun groupsByDateForChronologicalOrdersAndFlattensForSizeSort() {
        val tz = TimeZone.getTimeZone("UTC")
        val day1a = sampleItem("1", "A.JPG", 100L, 1_700_000_000_000L, PhotoType.JPEG) // 2023-11-14 22:13:20 UTC
        val day1b = sampleItem("2", "B.ARW", 200L, 1_700_003_600_000L, PhotoType.RAW)  // 2023-11-14 23:13:20 UTC
        val day2 = sampleItem("3", "C.MP4", 5000L, 1_700_050_000_000L, PhotoType.VIDEO) // 2023-11-15 12:06:40 UTC
        val unknown = sampleItem("4", "U.JPG", 50L, 0L, PhotoType.JPEG)

        val descSorted = LocalGalleryOrganizer.sortItems(listOf(day1a, day1b, day2, unknown), LocalSortOrder.DATE_DESC)
        val descGroups = LocalGalleryOrganizer.groupItems(descSorted, LocalSortOrder.DATE_DESC, tz)
        assertEquals(listOf("2023-11-15", "2023-11-14", ""), descGroups.map { it.dateKey })
        assertEquals(2, descGroups[1].items.size)

        val ascSorted = LocalGalleryOrganizer.sortItems(listOf(day1a, day1b, day2, unknown), LocalSortOrder.DATE_ASC)
        val ascGroups = LocalGalleryOrganizer.groupItems(ascSorted, LocalSortOrder.DATE_ASC, tz)
        assertEquals(listOf("2023-11-14", "2023-11-15", ""), ascGroups.map { it.dateKey })

        val sizeSorted = LocalGalleryOrganizer.sortItems(listOf(day1a, day1b, day2, unknown), LocalSortOrder.SIZE_DESC)
        val sizeGroups = LocalGalleryOrganizer.groupItems(sizeSorted, LocalSortOrder.SIZE_DESC, tz)
        assertEquals(1, sizeGroups.size)
        assertEquals("", sizeGroups.first().dateKey)
        assertEquals(listOf(day2, day1b, day1a, unknown), sizeGroups.first().items)
    }

    @Test
    fun togglesDaySelectionAndInvertsVisibleSelectionAndFormatsDuration() {
        val a = sampleItem("1", "A.JPG", 10L, 100L, PhotoType.JPEG)
        val b = sampleItem("2", "B.JPG", 20L, 200L, PhotoType.JPEG)
        val c = sampleItem("3", "C.JPG", 30L, 300L, PhotoType.JPEG)

        // Toggle partial day -> selects whole day while keeping other selections
        val s1 = LocalGalleryOrganizer.toggleDaySelection(setOf("1", "3"), listOf(a, b))
        assertEquals(setOf("1", "2", "3"), s1)

        // Toggle full day -> deselects day while keeping "3"
        val s2 = LocalGalleryOrganizer.toggleDaySelection(s1, listOf(a, b))
        assertEquals(setOf("3"), s2)

        // Invert visible selection over [a, b] preserves "3"
        val s3 = LocalGalleryOrganizer.invertSelection(setOf("1", "3"), listOf(a, b))
        assertEquals(setOf("2", "3"), s3)

        assertEquals("0:00", LocalGalleryOrganizer.formatVideoDuration(0L))
        assertEquals("2:31", LocalGalleryOrganizer.formatVideoDuration(151_155L))
        assertEquals("1:05:03", LocalGalleryOrganizer.formatVideoDuration(3_903_000L))
    }
}
