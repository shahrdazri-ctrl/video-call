package com.aether.feature.auth.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import com.aether.feature.auth.link.LinkDeviceScreen
import com.aether.feature.auth.link.LinkDeviceUiState
import com.aether.feature.auth.link.LinkSamples
import com.aether.feature.auth.testing.SnapshotVariant
import com.aether.feature.auth.testing.captureVariant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

enum class LinkDeviceSample(val state: LinkDeviceUiState) {
    Scanning(LinkSamples.scanning),
    Approved(LinkSamples.approved),
    ShowQr(LinkSamples.showQr),
    Confirm(LinkSamples.confirm),
    Failed(LinkSamples.failed),
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class LinkDeviceScreenshotTest(private val sample: LinkDeviceSample, private val variant: SnapshotVariant) {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun snapshot() = rule.captureVariant(variant, "src/test/snapshots/${variant.name}/LinkDevice_${sample.name}.png") {
        // The camera preview cannot run under Robolectric; a dark frame stands in for it.
        LinkDeviceScreen(sample.state, LinkSamples.actions()) { Box(it.fillMaxSize().background(Color(CAMERA))) }
    }

    companion object {
        private const val CAMERA = 0xFF20242C

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{1}")
        fun parameters(): List<Array<Any>> = LinkDeviceSample.entries.flatMap { s -> SnapshotVariant.entries.map { arrayOf(s, it) } }
    }
}
