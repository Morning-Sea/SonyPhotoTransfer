package com.morningsea.sonytransfer.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SavedCameraMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun migratesCompactV200SsidAndPersistsValidBssidOnly() {
        val file = File(tempFolder.root, "saved_cameras.json")
        file.writeText(
            """[{"id":"10e1","ssid":"10E1","password":"secret","modelName":"ZV-E10","macAddress":"7A:F5:05:7D:AB:DB","lastConnectedAt":100}]"""
        )

        val store = SavedCameraStore(file)
        val migrated = store.cameras.value.single()
        assertEquals("DIRECT-10E1:ZV-E10", migrated.ssid)
        assertEquals("ZV-E10", migrated.modelName)
        assertEquals("7A:F5:05:7D:AB:DB", migrated.preferredBssid)

        // Rejects Android's redacted placeholder MAC
        store.updateLearnedBssid(migrated.ssid, "02:00:00:00:00:00")
        assertNull(store.cameras.value.single().learnedBssid)

        // Accepts and prefers a real observed BSSID
        store.markConnected(migrated.ssid, "ZV-E10", "7a:f5:05:7d:ab:db")
        val updated = store.cameras.value.single()
        assertEquals("7a:f5:05:7d:ab:db", updated.learnedBssid)
        assertEquals("7a:f5:05:7d:ab:db", updated.preferredBssid)
    }
}
