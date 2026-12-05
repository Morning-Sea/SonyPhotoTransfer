package com.morningsea.sonytransfer.storage

import com.morningsea.sonytransfer.ptp.ContentItem
import com.morningsea.sonytransfer.ptp.PhotoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Date

class DownloadDedupTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detectsPreexistingLocalFilesAndUnmarksDeletedOnes() {
        val historyFile = File(tempFolder.root, "history.json")
        val store = DownloadHistoryStore(historyFile)

        val photoA = ContentItem(10, "DSC0010.JPG", 4_200_000L, 6000, 4000, 0, 0x3801, Date(1700000000000L), PhotoType.JPEG)
        val photoB = ContentItem(11, "DSC0011.JPG", 5_100_000L, 6000, 4000, 0, 0x3801, Date(1700000060000L), PhotoType.JPEG)
        val legacyPhotoC = ContentItem(12, "DSC0012.JPG", 3_900_000L, 6000, 4000, 0, 0x3801, Date(1700000120000L), PhotoType.JPEG)

        // Record A & B in history
        store.recordDownload(photoA, "content://media/10")
        store.recordDownload(photoB, "content://media/11")

        // Local folder currently has A (still present) and C (downloaded by old app version),
        // while B was deleted by user from phone gallery!
        val scanned = listOf(
            LocalFileEntry("dsc0010.jpg", 4_200_000L, "content://media/10"),
            LocalFileEntry("dsc0012.jpg", 3_900_000L, "content://media/12")
        )

        val result = store.matchDownloaded(listOf(photoA, photoB, legacyPhotoC), scanned, scanSucceeded = true)
        assertTrue(photoA.fingerprint in result.downloadedFingerprints)
        assertTrue(legacyPhotoC.fingerprint in result.downloadedFingerprints)
        assertFalse(photoB.fingerprint in result.downloadedFingerprints)
        assertEquals("content://media/12", result.localUriByFingerprint[legacyPhotoC.fingerprint])

        // If scan could not run (permission denied), fall back to history so A & B stay marked
        val fallback = store.matchDownloaded(listOf(photoA, photoB, legacyPhotoC), emptyList(), scanSucceeded = false)
        assertTrue(photoA.fingerprint in fallback.downloadedFingerprints)
        assertTrue(photoB.fingerprint in fallback.downloadedFingerprints)
        assertFalse(legacyPhotoC.fingerprint in fallback.downloadedFingerprints)
    }

    @Test
    fun removeByFilesClearsHistoryEntriesAndPersistsToDisk() {
        val historyFile = File(tempFolder.root, "history_delete.json")
        val store = DownloadHistoryStore(historyFile)

        val photoA = ContentItem(10, "DSC0010.JPG", 4_200_000L, 6000, 4000, 0, 0x3801, Date(1700000000000L), PhotoType.JPEG)
        val rawB = ContentItem(11, "DSC0010.ARW", 24_800_000L, 6000, 4000, 0, 0xB101, Date(1700000000000L), PhotoType.RAW)

        store.recordDownload(photoA, "content://media/10")
        store.recordDownload(rawB, "content://media/11")

        // Deleting JPG unmarks only the JPG, keeping RAW untouched
        store.removeByFiles(listOf("dsc0010.jpg" to 4_200_000L))

        val reloaded = DownloadHistoryStore(historyFile)
        val res = reloaded.matchDownloaded(listOf(photoA, rawB), emptyList(), scanSucceeded = false)
        assertFalse(photoA.fingerprint in res.downloadedFingerprints)
        assertTrue(rawB.fingerprint in res.downloadedFingerprints)
    }
}
