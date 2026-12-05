package com.morningsea.sonytransfer.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class TargetDecisionTest {

    @Test
    fun writesOriginalFilenameWhenNoExistingFile() {
        val decision = MediaSaver.decideTarget(
            filename = "DSC02121.JPG",
            expectedSize = 13_000_877L,
            existing = null,
            exists = { false }
        )
        assertEquals(MediaSaver.TargetDecision.WriteAs("DSC02121.JPG"), decision)
    }

    @Test
    fun skipsWhenExistingFileHasSameSize() {
        val uri = "content://media/external/images/media/42"
        val decision = MediaSaver.decideTarget(
            filename = "DSC02121.JPG",
            expectedSize = 13_000_877L,
            existing = MediaSaver.ExistingFile(uri = uri, size = 13_000_877L),
            exists = { it == "DSC02121.JPG" }
        )
        assertEquals(MediaSaver.TargetDecision.AlreadySaved(uri), decision)
    }

    @Test
    fun renamesWithParenthesizedSuffixWhenSizeDiffers() {
        val existingSet = setOf("DSC02121.JPG")
        val decision = MediaSaver.decideTarget(
            filename = "DSC02121.JPG",
            expectedSize = 13_000_999L,
            existing = MediaSaver.ExistingFile("content://media/42", size = 13_000_877L),
            exists = { it in existingSet }
        )
        assertEquals(MediaSaver.TargetDecision.WriteAs("DSC02121 (1).JPG"), decision)
    }

    @Test
    fun incrementsSuffixWhenFirstFallbackAlreadyExists() {
        val existingSet = setOf("DSC02121.JPG", "DSC02121 (1).JPG")
        val decision = MediaSaver.decideTarget(
            filename = "DSC02121.JPG",
            expectedSize = 13_000_999L,
            existing = MediaSaver.ExistingFile("content://media/42", size = 13_000_877L),
            exists = { it in existingSet }
        )
        assertEquals(MediaSaver.TargetDecision.WriteAs("DSC02121 (2).JPG"), decision)
    }

    @Test
    fun usesUniqueFallbackWhenExpectedSizeUnknownAndHandlesNoExtension() {
        val decisionUnknown = MediaSaver.decideTarget(
            filename = "DSC02121.JPG",
            expectedSize = 0L,
            existing = MediaSaver.ExistingFile("content://media/42", size = 13_000_877L),
            exists = { it == "DSC02121.JPG" }
        )
        assertEquals(MediaSaver.TargetDecision.WriteAs("DSC02121 (1).JPG"), decisionUnknown)

        val uniqueNoExt = MediaSaver.uniqueFilename("README") { it == "README" }
        assertEquals("README (1)", uniqueNoExt)
    }
}
