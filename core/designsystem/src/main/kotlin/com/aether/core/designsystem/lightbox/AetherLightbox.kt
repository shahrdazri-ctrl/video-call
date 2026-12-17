package com.aether.core.designsystem.lightbox

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.aether.core.designsystem.R
import com.aether.core.designsystem.motion.AetherMotion
import com.aether.core.designsystem.placeholder.ThumbHashBytes
import com.aether.core.designsystem.placeholder.ThumbHashImage
import com.aether.core.designsystem.theme.AetherTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** A media item that can expand into the lightbox. */
@Immutable
data class LightboxMedia(
    val key: String,
    val imageUrl: String?,
    val aspectRatio: Float,
    val thumbHash: ThumbHashBytes? = null,
    val contentDescription: String? = null,
)

/** Scope for content hosted by [AetherLightboxHost]: thumbnails registered here hero-animate into the lightbox. */
@Stable
interface AetherLightboxScope {
    @Composable
    fun LightboxThumbnail(media: LightboxMedia, modifier: Modifier, shape: Shape, onClick: () -> Unit)
}

private const val SCRIM_ALPHA = 0.96f
private val DismissVelocity = 1200.dp

/**
 * Hosts content plus a full-screen media lightbox. Opening a [LightboxMedia] whose thumbnail is on screen performs
 * a shared-element hero transition (spring, [AetherMotion.HeroTransitionSpring]); inside the lightbox the image
 * supports pinch zoom, pan, double-tap zoom and velocity-driven vertical swipe-to-dismiss with a fading scrim.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AetherLightboxHost(
    opened: LightboxMedia?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable AetherLightboxScope.() -> Unit,
) {
    var lastOpened by remember { mutableStateOf(opened) }
    if (opened != null) lastOpened = opened
    val boundsTransform = remember { BoundsTransform { _, _ -> AetherMotion.HeroTransitionSpring(Rect.VisibilityThreshold) } }
    SharedTransitionLayout(modifier) {
        val scope = remember(this) { LightboxScopeImpl(this, boundsTransform) }
        scope.openedKey = opened?.key
        Box(Modifier.fillMaxSize()) {
            scope.content()
            AnimatedVisibility(visible = opened != null, enter = fadeIn(), exit = fadeOut()) {
                lastOpened?.let { media -> LightboxViewer(media, onDismiss, this@SharedTransitionLayout, this, boundsTransform) }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Stable
private class LightboxScopeImpl(
    private val transition: SharedTransitionScope,
    private val boundsTransform: BoundsTransform,
) : AetherLightboxScope {
    var openedKey by mutableStateOf<String?>(null)

    @Composable
    override fun LightboxThumbnail(media: LightboxMedia, modifier: Modifier, shape: Shape, onClick: () -> Unit) {
        with(transition) {
            Box(
                modifier
                    .sharedElementWithCallerManagedVisibility(
                        sharedContentState = rememberSharedContentState(media.key),
                        visible = openedKey != media.key,
                        boundsTransform = boundsTransform,
                    )
                    .clip(shape)
                    .clickable(onClick = onClick),
            ) {
                MediaImage(media, ContentScale.Crop, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun MediaImage(media: LightboxMedia, scale: ContentScale, modifier: Modifier) {
    Box(modifier) {
        media.thumbHash?.let { ThumbHashImage(it, Modifier.fillMaxSize(), contentScale = scale) }
        if (media.imageUrl != null) {
            AsyncImage(media.imageUrl, media.contentDescription, Modifier.fillMaxSize(), contentScale = scale)
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun LightboxViewer(
    media: LightboxMedia,
    onDismiss: () -> Unit,
    transition: SharedTransitionScope,
    visibility: AnimatedVisibilityScope,
    boundsTransform: BoundsTransform,
) {
    val motion = AetherTheme.motion
    val scope = rememberCoroutineScope()
    val dismissOffset = remember { Animatable(0f) }
    var zoom by remember { mutableStateOf(ZoomState.Identity) }
    val currentDismiss by rememberUpdatedState(onDismiss)
    val velocityThreshold = with(LocalDensity.current) { DismissVelocity.toPx() }
    val closeLabel = stringResource(R.string.aether_lightbox_close)
    BackHandler(onBack = onDismiss)
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .semantics { onClick(closeLabel) { currentDismiss(); true } },
    ) {
        val container = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val content = ZoomMath.fit(media.aspectRatio, container)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = DismissMath.scrimAlpha(dismissOffset.value, container.height, SCRIM_ALPHA) }
                .background(Color.Black),
        )
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    // Observes (without consuming) to measure release velocity for swipe-to-dismiss.
                    val tracker = VelocityTracker()
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { tracker.addPointerInputChange(it) }
                            if (event.changes.all { !it.pressed }) {
                                val velocityY = tracker.calculateVelocity().y
                                tracker.resetTracking()
                                if (!zoom.isZoomed && dismissOffset.value != 0f) {
                                    val offset = dismissOffset.value
                                    if (DismissMath.shouldDismiss(offset, velocityY, container.height, velocityThreshold)) {
                                        currentDismiss()
                                    } else {
                                        scope.launch { dismissOffset.animateTo(0f, motion.swipeSnap(), velocityY) }
                                    }
                                }
                            }
                        }
                    }
                }
                .pointerInput(container, content) {
                    detectTransformGestures { centroid, pan, gestureZoom, _ ->
                        if (zoom.isZoomed || gestureZoom != 1f) {
                            val relative = centroid - Offset(container.width / 2, container.height / 2)
                            zoom = ZoomMath.transform(zoom, relative, pan, gestureZoom, container, content)
                        } else {
                            scope.launch { dismissOffset.snapTo(dismissOffset.value + pan.y) }
                        }
                    }
                }
                .pointerInput(container, content) {
                    detectTapGestures(
                        onDoubleTap = { tap ->
                            val from = zoom
                            val center = Offset(container.width / 2, container.height / 2)
                            val to = ZoomMath.doubleTap(from, tap - center, container, content)
                            scope.launch {
                                animate(0f, 1f, animationSpec = motion.heroTransition()) { t, _ -> zoom = ZoomMath.lerp(from, to, t) }
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            with(transition) {
                Box(
                    Modifier
                        .offset { IntOffset(0, dismissOffset.value.roundToInt()) }
                        .sharedElement(
                            sharedContentState = rememberSharedContentState(media.key),
                            animatedVisibilityScope = visibility,
                            boundsTransform = boundsTransform,
                        )
                        .aspectRatio(media.aspectRatio.coerceAtLeast(MIN_ASPECT))
                        .graphicsLayer {
                            val drag = DismissMath.dragScale(dismissOffset.value, container.height)
                            scaleX = zoom.scale * drag
                            scaleY = zoom.scale * drag
                            translationX = zoom.offset.x
                            translationY = zoom.offset.y
                        },
                ) {
                    MediaImage(
                        media = media,
                        scale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().semantics { media.contentDescription?.let { contentDescription = it } },
                    )
                }
            }
        }
    }
}

private const val MIN_ASPECT = 0.05f
