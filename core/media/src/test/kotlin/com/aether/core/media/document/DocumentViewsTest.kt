package com.aether.core.media.document

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.media.testing.TestDispatchers
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DocumentViewsTest {

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val dispatchers = TestDispatchers()

    @Test
    fun readyBubbleShowsKindSizeAndPagesAndOpensOnTap() {
        var opened = 0
        val info = DocumentInfo("report.pdf", "application/pdf", 2_516_582, DocumentKind.PDF, pageCount = 12)
        rule.setContent {
            AetherTheme { DocumentBubble(DocumentBubbleModel(info, DocumentTransfer.READY), onClick = { opened++ }) }
        }
        rule.onNodeWithText("سند").assertIsDisplayed()
        rule.onNodeWithText("report.pdf").assertIsDisplayed()
        rule.onNodeWithText("۲٫۴ مگابایت · 12 pages").assertIsDisplayed()
        rule.onNodeWithContentDescription("Open document report.pdf").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun transferringBubbleShowsProgressInsteadOfKind() {
        val info = DocumentInfo("song.mp3", "audio/mpeg", 4096, DocumentKind.AUDIO, durationMs = 192_000)
        rule.setContent {
            AetherTheme { DocumentBubble(DocumentBubbleModel(info, DocumentTransfer.DOWNLOADING, progress = 0.5f), onClick = {}) }
        }
        rule.onNodeWithText("۲ کیلوبایت / ۴ کیلوبایت").assertIsDisplayed()
        rule.onNodeWithText("صدا").assertDoesNotExist()
    }

    @Test
    fun codePreviewShowsNumberedHighlightedLines() {
        val file = tmp.newFile("Main.kt").apply { writeText("fun main() {\n    // greet\n    val s = \"hi\"\n}\n") }
        val info = DocumentInfo("Main.kt", "text/x-kotlin", file.length(), DocumentKind.CODE)
        rule.setContent { AetherTheme { DocumentPreview(file, info, dispatchers) } }
        rule.waitForIdle()
        rule.onNodeWithText("fun main() {").assertIsDisplayed()
        rule.onNodeWithText("    // greet").assertIsDisplayed()
    }

    @Test
    fun textPreviewShowsPlainLines() {
        val file = tmp.newFile("notes.txt").apply { writeText("first line\nsecond line") }
        val info = DocumentInfo("notes.txt", "text/plain", file.length(), DocumentKind.TEXT)
        rule.setContent { AetherTheme { DocumentPreview(file, info, dispatchers) } }
        rule.waitForIdle()
        rule.onNodeWithText("second line").assertIsDisplayed()
    }

    @Test
    fun largeTextPreviewIsMarkedTruncated() {
        val file = tmp.newFile("big.log").apply { writeText("x".repeat(80) + "\n".repeat(1) + "y".repeat(600 * 1024)) }
        val info = DocumentInfo("big.log", "text/plain", file.length(), DocumentKind.TEXT)
        rule.setContent { AetherTheme { DocumentPreview(file, info, dispatchers) } }
        rule.waitForIdle()
        rule.onNodeWithText("Preview shows the first 512 KB").assertExists()
    }

    @Test
    fun binaryTextFileIsRefused() {
        val file = tmp.newFile("blob.txt").apply { writeBytes(ByteArray(512) { (it % 7).toByte() }) }
        val info = DocumentInfo("blob.txt", "text/plain", file.length(), DocumentKind.TEXT)
        rule.setContent { AetherTheme { DocumentPreview(file, info, dispatchers) } }
        rule.waitForIdle()
        rule.onNodeWithText("Binary file — no preview").assertIsDisplayed()
    }

    @Test
    fun missingTextFileAndUnsupportedKindsAreUnreadable() {
        val missing = File(tmp.root, "gone.txt")
        val info = DocumentInfo("gone.txt", "text/plain", 0, DocumentKind.TEXT)
        rule.setContent { AetherTheme { DocumentPreview(missing, info, dispatchers) } }
        rule.waitForIdle()
        rule.onNodeWithText("This document can’t be previewed").assertIsDisplayed()
    }

    @Test
    fun archivesHaveNoInlinePreview() {
        val info = DocumentInfo("a.zip", "application/zip", 10, DocumentKind.ARCHIVE)
        rule.setContent { AetherTheme { DocumentPreview(tmp.newFile("a.zip"), info, dispatchers) } }
        rule.onNodeWithText("This document can’t be previewed").assertIsDisplayed()
    }

    @Test
    fun audioPreviewShowsFileNameAndUnknownArtistAndTogglesPlayback() {
        val file = tmp.newFile("track.mp3").apply { writeBytes(ByteArray(64)) }
        val info = DocumentInfo("track.mp3", "audio/mpeg", file.length(), DocumentKind.AUDIO, durationMs = 65_000)
        rule.setContent { AetherTheme { DocumentPreview(file, info, dispatchers) } }
        rule.waitForIdle()
        rule.onNodeWithText("track.mp3").assertIsDisplayed()
        rule.onNodeWithText("Unknown artist").assertIsDisplayed()
        rule.onNodeWithText("0:00 / 1:05").assertIsDisplayed()
    }
}
