package com.aether.core.media.qr

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** Draws [text] as a QR code with softly rounded modules; [contentDescription] says what scanning it does. */
@Composable
fun QrCodeImage(text: String, dark: Color, light: Color, contentDescription: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { QrCodes.encode(text) }
    Canvas(modifier.semantics { this.contentDescription = contentDescription }) {
        drawRect(light)
        val quiet = QUIET_ZONE_MODULES
        val cell = size.minDimension / (matrix.size + 2 * quiet)
        val radius = CornerRadius(cell * MODULE_ROUNDING)
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix[x, y]) {
                    drawRoundRect(dark, Offset((x + quiet) * cell, (y + quiet) * cell), Size(cell, cell), radius)
                }
            }
        }
    }
}

private const val QUIET_ZONE_MODULES = 2
private const val MODULE_ROUNDING = 0.3f
