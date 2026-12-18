package com.aether.app.screenshots

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/**
 * Phase 197 — saves Play Store screenshots captured on a real device or emulator.
 *
 * Each capture is the whole display as the system composes it (status bar included), taken with
 * `UiAutomation.takeScreenshot()`, like fastlane Screengrab. Files land in the app's private
 * `files/store-screenshots/` directory as `NN_name.png`. `scripts/capture_store_screenshots.sh` clears the app's data
 * before the run (so stale captures never mix in) and pulls them with `run-as` into
 * `fastlane/metadata/android/en-US/images/phoneScreenshots/`.
 */
object StoreScreenshots {
    const val DIRECTORY = "store-screenshots"
    private const val PNG_QUALITY = 100

    fun capture(name: String): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val bitmap: Bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot()) { "takeScreenshot returned null for $name" }
        val file = File(directory(), "$name.png")
        try {
            file.outputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)) { "PNG encoding failed" } }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    private fun directory(): File {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return File(context.filesDir, DIRECTORY).apply { mkdirs() }
    }
}
