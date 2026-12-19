package com.aether.app.screenshots

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/**
 * Phase 197 — saves Play Store screenshots captured on a real device or emulator.
 *
 * Capture the Compose root after its frame is drawn. Reading the app window excludes launcher dialogs,
 * the status bar and notifications from the screenshot. Files land in the app's private
 * `files/store-screenshots/` directory as `NN_name.png`. `scripts/capture_store_screenshots.sh` clears the app's data
 * before the run (so stale captures never mix in) and pulls them with `run-as` into
 * `fastlane/metadata/android/fa/images/phoneScreenshots/`.
 */
object StoreScreenshots {
    const val DIRECTORY = "store-screenshots"
    private const val PNG_QUALITY = 100

    fun capture(rule: ComposeTestRule, name: String): File {
        // Compose gives the window two seconds to draw. A busy software renderer can miss that deadline.
        val bitmap = try {
            rule.onRoot().captureToImage().asAndroidBitmap()
        } catch (timeout: ComposeTimeoutException) {
            android.util.Log.w("StoreScreenshots", "Retrying window capture for $name", timeout)
            rule.waitForIdle()
            rule.onRoot().captureToImage().asAndroidBitmap()
        }
        val file = File(directory(), "$name.png")
        try {
            check(hasScene(bitmap)) { "Empty or flat app window while capturing $name" }
            file.outputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)) { "PNG encoding failed" } }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    // A blank window also produces a valid PNG. Sample just the interior of these illustrated scenes.
    private fun hasScene(bitmap: Bitmap): Boolean {
        val colors = mutableSetOf<Int>()
        for (row in 1 until 40) {
            for (column in 1 until 24) {
                colors += bitmap.getPixel(bitmap.width * column / 24, bitmap.height * row / 40)
                if (colors.size >= 16) return true
            }
        }
        return false
    }

    private fun directory(): File {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return File(context.filesDir, DIRECTORY).apply { mkdirs() }
    }
}
