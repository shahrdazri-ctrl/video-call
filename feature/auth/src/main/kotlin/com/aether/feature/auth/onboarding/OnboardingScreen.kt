package com.aether.feature.auth.onboarding

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.theme.AetherColorScheme
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.FlightMark
import com.aether.core.designsystem.theme.GardenScene
import com.aether.core.designsystem.theme.enamel
import com.aether.core.designsystem.theme.porcelain
import com.aether.core.designsystem.theme.touchLight
import com.aether.feature.auth.R
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The three value propositions of the onboarding carousel, in order. */
enum class OnboardingPage(@StringRes val eyebrow: Int, @StringRes val title: Int, @StringRes val body: Int) {
    Privacy(R.string.onboarding_privacy_eyebrow, R.string.onboarding_privacy_title, R.string.onboarding_privacy_body),
    Speed(R.string.onboarding_speed_eyebrow, R.string.onboarding_speed_title, R.string.onboarding_speed_body),
    Craft(R.string.onboarding_craft_eyebrow, R.string.onboarding_craft_title, R.string.onboarding_craft_body),
    ;

    val isLast: Boolean get() = ordinal == entries.lastIndex
}

object OnboardingTestTags {
    const val ROOT = "onboarding"
    const val PAGER = "onboarding-pager"
    const val LINK_DEVICE = "onboarding-link-device"
    const val SKIP = "onboarding-skip"
    const val PRIMARY = "onboarding-primary"
    const val INDICATOR = "onboarding-indicator"
    fun title(page: OnboardingPage) = "onboarding-title-${page.name}"
}

/**
 * Procedural mesh palettes per page, derived from the active theme so every palette (and a custom accent hue) gets a
 * matching backdrop: deep canvas plus the accent family of the page's story.
 */
object OnboardingMesh {
    fun colorsFor(page: OnboardingPage, colors: AetherColorScheme): ImmutableList<Color> = when (page) {
        OnboardingPage.Privacy -> persistentListOf(
            colors.canvas,
            colors.meshColors[1],
            colors.accent.copy(alpha = ACCENT_ALPHA),
            colors.canvas,
        )
        OnboardingPage.Speed -> persistentListOf(
            colors.canvas,
            colors.outgoingBubbleStart.copy(alpha = ACCENT_ALPHA),
            colors.meshColors[2],
            colors.outgoingBubbleEnd.copy(alpha = ACCENT_ALPHA),
        )
        OnboardingPage.Craft -> persistentListOf(
            colors.storyRingStart.copy(alpha = ACCENT_ALPHA),
            colors.canvas,
            colors.storyRingEnd.copy(alpha = ACCENT_ALPHA),
            colors.meshColors[3],
        )
    }

    private const val ACCENT_ALPHA = 0.55f
}

/**
 * Phase 081 — cinematic onboarding. Three pages over a procedural mesh gradient whose palette follows the page; the
 * page copy rises in with staggered design-system springs once a page settles (instant under reduced motion).
 * "Skip" is always one tap away and goes straight to sign-up, as does "Get started" on the last page.
 */
@Composable
fun OnboardingScreen(
    onGetStarted: () -> Unit,
    modifier: Modifier = Modifier,
    animateBackground: Boolean = true,
    onLinkDevice: (() -> Unit)? = null,
) {
    val pages = OnboardingPage.entries
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val motion = AetherTheme.motion
    val colors = AetherTheme.colors
    val page = pages[pager.currentPage]
    val shape = RoundedCornerShape(22.dp)
    Box(modifier.fillMaxSize().background(colors.canvas).testTag(OnboardingTestTags.ROOT)) {
        val focus = if (animateBackground) (pager.currentPage + pager.currentPageOffsetFraction) / 2f else 0f
        GardenScene(
            Modifier.fillMaxWidth().fillMaxHeight(0.7f),
            alignment = BiasAlignment(focus - 0.5f, 0f),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to colors.canvas.copy(alpha = 0.18f),
                    0.36f to Color.Transparent,
                    0.52f to colors.canvas.copy(alpha = 0.45f),
                    0.67f to colors.canvas,
                ),
            ),
        )
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                TextButton(onClick = onGetStarted, modifier = Modifier.heightIn(min = 48.dp).touchLight()
                    .porcelain().testTag(OnboardingTestTags.SKIP)) {
                    Text(stringResource(R.string.onboarding_skip), color = colors.ink, style = AetherTheme.typography.label)
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f).testTag(OnboardingTestTags.PAGER)) { index ->
                OnboardingPageContent(pages[index], revealed = pager.settledPage == index)
            }
            PageIndicator(pager, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 20.dp))
            Button(
                onClick = {
                    if (page.isLast) {
                        onGetStarted()
                    } else {
                        scope.launch { pager.animateScrollToPage(pager.currentPage + 1, animationSpec = motion.swipeSnap()) }
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp).touchLight(shape, depth = 0.045f)
                    .enamel(shape).testTag(OnboardingTestTags.PRIMARY),
                shape = shape,
                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = colors.onAccent),
            ) {
                Text(
                    stringResource(if (page.isLast) R.string.onboarding_get_started else R.string.onboarding_next),
                    style = AetherTheme.typography.bodyEmphasis,
                )
            }
            if (onLinkDevice != null) {
                TextButton(
                    onClick = onLinkDevice,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(OnboardingTestTags.LINK_DEVICE),
                ) {
                    Text(stringResource(R.string.onboarding_link_device), color = colors.ink, style = AetherTheme.typography.label)
                }
            }
        }
    }
}

@Composable
private fun OnboardingPageContent(page: OnboardingPage, revealed: Boolean) {
    val typography = AetherTheme.typography
    val colors = AetherTheme.colors
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        val symbol = when (page) {
            OnboardingPage.Privacy -> null
            OnboardingPage.Speed -> AetherIcon.CallAccept
            OnboardingPage.Craft -> AetherIcon.LockShield
        }
        FlightMark(Modifier.size(136.dp).porcelain(), symbol)
        Spacer(Modifier.height(20.dp))
        RevealText(stringResource(page.eyebrow), typography.label.copy(color = colors.accent), revealed, order = 0)
        Spacer(Modifier.height(12.dp))
        RevealText(
            stringResource(page.title),
            typography.display.copy(color = colors.ink),
            revealed,
            order = 1,
            modifier = Modifier.testTag(OnboardingTestTags.title(page)).semantics { heading() },
        )
        Spacer(Modifier.height(16.dp))
        RevealText(stringResource(page.body), typography.body.copy(color = colors.inkSecondary), revealed, order = 2)
    }
}

/**
 * Spring typography reveal: the line fades in while rising [RISE] onto its baseline, staggered by [order]. Under
 * reduced motion the motion scheme hands back a snap, so the text simply appears.
 */
@Composable
private fun RevealText(text: String, style: TextStyle, revealed: Boolean, order: Int, modifier: Modifier = Modifier) {
    val motion = AetherTheme.motion
    val progress = remember { Animatable(if (motion.reducedMotion) 1f else 0f) }
    LaunchedEffect(revealed, motion.reducedMotion) {
        if (!revealed) return@LaunchedEffect
        if (!motion.reducedMotion) delay(order * STAGGER_MILLIS)
        progress.animateTo(1f, motion.heroTransition())
    }
    val rise = with(LocalDensity.current) { RISE.toPx() }
    Text(
        text = text,
        style = style,
        textAlign = TextAlign.Center,
        modifier = modifier.graphicsLayer {
            alpha = progress.value
            translationY = (1f - progress.value) * rise
        },
    )
}

@Composable
private fun PageIndicator(pager: PagerState, modifier: Modifier = Modifier) {
    val colors = AetherTheme.colors
    val description = stringResource(R.string.onboarding_page_indicator, pager.currentPage + 1, pager.pageCount)
    Row(
        modifier.testTag(OnboardingTestTags.INDICATOR).semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(pager.pageCount) { index ->
            val selected = index == pager.currentPage
            val width by animateDpAsState(if (selected) 22.dp else 6.dp, AetherTheme.motion.swipeSnap(), label = "dot-width")
            val tint by animateColorAsState(
                if (selected) colors.accent else colors.inkTertiary,
                AetherTheme.motion.fade(),
                label = "dot-color",
            )
            Box(Modifier.height(6.dp).width(width).clip(CircleShape).background(tint))
        }
    }
}

private val RISE = 24.dp
private const val STAGGER_MILLIS = 90L
