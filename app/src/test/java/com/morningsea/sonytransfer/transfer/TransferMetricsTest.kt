package com.morningsea.sonytransfer.transfer

import com.morningsea.sonytransfer.ptp.ContentItem
import com.morningsea.sonytransfer.ptp.PhotoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import java.util.TimeZone

class TransferMetricsTest {

    @Test
    fun speedEtaTrackerSmoothsAndComputesEta() {
        val tracker = SpeedEtaTracker(ewmaAlpha = 0.5, minSampleIntervalMs = 200L)
        tracker.reset(nowMs = 1_000L)

        // Ignored inside throttle window
        assertNull(tracker.update(bytesTransferred = 500_000L, totalBytes = 10_000_000L, nowMs = 1_100L))

        // 1MB in 500ms -> 2MB/s, 9MB left -> 5s
        val sample1 = tracker.update(bytesTransferred = 1_000_000L, totalBytes = 10_000_000L, nowMs = 1_500L)!!
        assertEquals(2_000_000L, sample1.first)
        assertEquals(5L, sample1.second)

        // 0 speed returns null ETA
        assertNull(SpeedEtaTracker.estimateEtaSeconds(remainingBytes = 1000L, speedBytesPerSec = 0L))
        // 0 remaining returns 0s ETA
        assertEquals(0L, SpeedEtaTracker.estimateEtaSeconds(remainingBytes = 0L, speedBytesPerSec = 1000L))
    }

    @Test
    fun groupsByDateAndSupportsSmartDayAndUndownloadedSelection() {
        val utc = TimeZone.getTimeZone("UTC")
        val day1 = Date(1700000000000L) // 2023-11-14
        val day2 = Date(1700086400000L) // 2023-11-15

        val item1 = sampleItem(1, "DSC0001.JPG", 5_000_000L, day2, PhotoType.JPEG)
        val item2 = sampleItem(2, "DSC0001.ARW", 24_000_000L, day2, PhotoType.RAW)
        val item3 = sampleItem(3, "C0001.MP4", 500_000_000L, day1, PhotoType.VIDEO)
        val item4 = sampleItem(4, "NO_DATE.JPG", 1_000_000L, null, PhotoType.JPEG)

        val sections = GalleryOrganizer.groupByDate(listOf(item1, item2, item3, item4), timeZone = utc)
        assertEquals(3, sections.size)
        assertEquals("2023-11-15", sections[0].dateKey)
        assertEquals(2, sections[0].items.size)
        assertEquals("2023-11-14", sections[1].dateKey)
        assertEquals("", sections[2].dateKey)

        // Assume item1 is already downloaded
        val downloaded = setOf(item1.fingerprint)

        // First day-toggle selects undownloaded item2 first
        val firstToggle = GalleryOrganizer.toggleDaySelection(emptySet(), sections[0].items, downloaded)
        assertEquals(setOf(item2.fingerprint), firstToggle)

        // Second day-toggle selects full day (item1 + item2)
        val secondToggle = GalleryOrganizer.toggleDaySelection(firstToggle, sections[0].items, downloaded)
        assertEquals(setOf(item1.fingerprint, item2.fingerprint), secondToggle)

        // Third day-toggle clears the day
        val thirdToggle = GalleryOrganizer.toggleDaySelection(secondToggle, sections[0].items, downloaded)
        assertTrue(thirdToggle.isEmpty())

        // Select all undownloaded skips item1
        val undownloaded = GalleryOrganizer.selectUndownloaded(listOf(item1, item2, item3), downloaded)
        assertEquals(setOf(item2.fingerprint, item3.fingerprint), undownloaded)

        // Filter RAW only
        val raws = GalleryOrganizer.filterItems(listOf(item1, item2, item3), GalleryFilter.RAW, downloaded)
        assertEquals(listOf(item2), raws)
    }

    private fun sampleItem(
        handle: Long,
        name: String,
        size: Long,
        date: Date?,
        type: PhotoType
    ) = ContentItem(
        handle = handle,
        filename = name,
        fileSize = size,
        imageWidth = 6000,
        imageHeight = 4000,
        thumbFormat = 0,
        formatCode = 0,
        captureDate = date,
        photoType = type
    )
}
