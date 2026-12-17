package com.aether.feature.auth.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.auth.R
import com.aether.feature.auth.phone.PrimaryButton
import kotlin.math.roundToInt

/**
 * The avatar studio: the photo fills a square viewport with a circular mask; drag to move, pinch or slide to zoom.
 * The small circles beside the zoom slider are a live preview of exactly the pixels that will be saved, at the sizes
 * the avatar appears in profiles and chat lists.
 */
@Composable
internal fun AvatarStudio(studio: StudioState, busy: Boolean, actions: ProfileSetupActions, modifier: Modifier = Modifier) {
    val colors = AetherTheme.colors
    val onGesture by rememberUpdatedState(actions.onCropGesture)
    Column(
        modifier.fillMaxSize().background(colors.canvas).safeDrawingPadding().padding(24.dp).testTag(ProfileSetupTestTags.STUDIO),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.studio_title),
            style = AetherTheme.typography.headline,
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        val viewportLabel = stringResource(R.string.studio_viewport)
        Box(
            Modifier
                .weight(1f, fill = false)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(24.dp))
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        onGesture(pan.x / size.width, pan.y / size.height, zoom)
                    }
                }
                .semantics { contentDescription = viewportLabel }
                .testTag(ProfileSetupTestTags.STUDIO_VIEWPORT),
        ) {
            CropViewport(studio, colors.canvas.copy(alpha = SCRIM_ALPHA), colors.accent)
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val zoomLabel = stringResource(R.string.studio_zoom)
            Slider(
                value = studio.crop.zoom,
                onValueChange = actions.onZoomChanged,
                valueRange = 1f..AvatarCrop.MAX_ZOOM,
                colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent),
                modifier = Modifier.weight(1f).semantics { contentDescription = zoomLabel }.testTag(ProfileSetupTestTags.STUDIO_ZOOM),
            )
            val previewLabel = stringResource(R.string.studio_preview)
            Row(
                Modifier
                    .semantics(mergeDescendants = true) { contentDescription = previewLabel }
                    .testTag(ProfileSetupTestTags.STUDIO_PREVIEW),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CroppedPreview(studio.image, studio.rect, Modifier.size(56.dp))
                CroppedPreview(studio.image, studio.rect, Modifier.size(32.dp))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(actions.onStudioCancelled, Modifier.testTag(ProfileSetupTestTags.STUDIO_CANCEL)) {
                Text(stringResource(R.string.studio_cancel), color = colors.inkSecondary)
            }
            Box(Modifier.weight(1f)) {
                PrimaryButton(stringResource(R.string.studio_use), !busy, ProfileSetupTestTags.STUDIO_USE, actions.onCropConfirmed)
            }
        }
    }
}

/** The whole photo, cover-scaled and moved by the crop, under a scrim with a circular window and accent ring. */
@Composable
private fun CropViewport(studio: StudioState, scrim: Color, ring: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val viewport = size.minDimension
        val crop = studio.crop
        val scale = AvatarCrop.baseScale(crop, viewport) * crop.zoom
        val width = crop.imageWidth * scale
        val height = crop.imageHeight * scale
        val left = viewport / 2f + crop.offsetX * viewport - width / 2f
        val top = viewport / 2f + crop.offsetY * viewport - height / 2f
        drawImage(
            image = studio.image,
            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize(width.roundToInt(), height.roundToInt()),
            filterQuality = FilterQuality.High,
        )
        val window = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addOval(Rect(Offset.Zero, size))
        }
        drawPath(window, scrim)
        drawCircle(ring, radius = viewport / 2f - RING_WIDTH_PX / 2f, style = Stroke(RING_WIDTH_PX))
    }
}

/** Draws the crop's source square of [image] into a circle: the same pixels the saved avatar will contain. */
@Composable
internal fun CroppedPreview(image: ImageBitmap, rect: CropRect, modifier: Modifier = Modifier) {
    Canvas(modifier.clip(CircleShape)) {
        val side = rect.size.roundToInt().coerceIn(1, minOf(image.width, image.height))
        val x = rect.left.roundToInt().coerceIn(0, image.width - side)
        val y = rect.top.roundToInt().coerceIn(0, image.height - side)
        drawImage(
            image = image,
            srcOffset = IntOffset(x, y),
            srcSize = IntSize(side, side),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = FilterQuality.High,
        )
    }
}

private const val SCRIM_ALPHA = 0.62f
private const val RING_WIDTH_PX = 4f
