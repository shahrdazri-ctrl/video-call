package com.aether.feature.calls.ptt

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.wallpaper.AetherMeshGradient
import com.aether.feature.calls.R
import com.aether.feature.calls.active.CallMeshColors
import com.aether.feature.calls.ui.CallColors
import com.aether.feature.calls.ui.CallGlyph
import com.aether.feature.calls.ui.CallGlyphIcon

object PttTestTags {
    const val BUTTON = "ptt-button"
    const val STATUS = "ptt-status"
}

@Composable
fun PushToTalkRoute(chatId: String, onBack: () -> Unit, viewModel: PushToTalkViewModel = hiltViewModel()) {
    LaunchedEffect(chatId) { viewModel.join(chatId) }
    val model by viewModel.state.collectAsStateWithLifecycle()
    PushToTalkScreen(
        model = model,
        onPress = viewModel::press,
        onRelease = viewModel::release,
        onBack = {
            viewModel.leave()
            onBack()
        },
    )
}

/**
 * Walkie-talkie screen (Phase 158): a tactile glass button that broadcasts while held. Accessibility services get a
 * click action that toggles talking, because press-and-hold is not available to every user.
 */
@Composable
fun PushToTalkScreen(model: PttScreenModel, onPress: () -> Unit, onRelease: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color.Black)) {
        AetherMeshGradient(Modifier.fillMaxSize(), colors = CallMeshColors)
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.ptt_leave),
                        tint = CallColors.OnMedia,
                    )
                }
                Text(
                    stringResource(R.string.ptt_title),
                    style = AetherTheme.typography.title,
                    color = CallColors.OnMedia,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = statusText(model),
                style = AetherTheme.typography.headline,
                color = CallColors.OnMedia,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(horizontal = 32.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(PttTestTags.STATUS),
            )
            if (model.busy) {
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.ptt_busy), style = AetherTheme.typography.bodySmall, color = Color(0xFFF5B83D))
            }
            Spacer(Modifier.height(48.dp))
            TalkButton(model, onPress, onRelease)
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun statusText(model: PttScreenModel): String = when (model.phase) {
    PttPhase.JOINING -> stringResource(R.string.ptt_connecting)
    PttPhase.UNAVAILABLE -> stringResource(R.string.ptt_unavailable)
    PttPhase.IDLE -> stringResource(R.string.ptt_free)
    PttPhase.LOCAL_TALKING -> stringResource(R.string.ptt_talking)
    PttPhase.REMOTE_TALKING -> stringResource(R.string.ptt_listening, model.talkerName ?: stringResource(R.string.ptt_someone))
}

@Composable
private fun TalkButton(model: PttScreenModel, onPress: () -> Unit, onRelease: () -> Unit) {
    val enabled = model.phase == PttPhase.IDLE || model.phase == PttPhase.LOCAL_TALKING
    val talking = model.phase == PttPhase.LOCAL_TALKING
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val haptics = LocalHapticFeedback.current
    val scale by animateFloatAsState(if (talking) PRESSED_SCALE else 1f, label = "ptt-scale")
    val container by animateColorAsState(
        when {
            talking -> CallColors.Emerald
            enabled -> CallColors.GlassTint
            else -> Color(0x1AFFFFFF)
        },
        label = "ptt-container",
    )
    val description = stringResource(R.string.ptt_button_description)
    val stateLabel = statusText(model)
    val holdLabel = stringResource(R.string.ptt_hold)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(
            Modifier
                .size(176.dp)
                .scale(scale)
                .clip(CircleShape)
                .background(container)
                .border(2.dp, Color(0x40FFFFFF), CircleShape)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onPress = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            press()
                            tryAwaitRelease()
                            release()
                        },
                    )
                }
                .semantics {
                    role = Role.Button
                    contentDescription = description
                    stateDescription = stateLabel
                    onClick(holdLabel) {
                        if (!enabled) return@onClick false
                        if (talking) release() else press()
                        true
                    }
                }
                .testTag(PttTestTags.BUTTON),
            contentAlignment = Alignment.Center,
        ) {
            CallGlyphIcon(CallGlyph.Aether(AetherIcon.Mic), tint = if (talking) Color.White else CallColors.OnMedia, size = 64.dp)
        }
        Text(holdLabel, style = AetherTheme.typography.label, color = CallColors.OnMediaSecondary)
    }
}

private const val PRESSED_SCALE = 1.08f
