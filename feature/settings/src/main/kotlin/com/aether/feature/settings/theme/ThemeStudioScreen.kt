package com.aether.feature.settings.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.core.designsystem.theme.AetherColorSchemes
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.prefs.ThemeMode
import com.aether.core.designsystem.theme.prefs.ThemePreferences
import com.aether.core.designsystem.wallpaper.AetherMeshGradient
import com.aether.core.designsystem.wallpaper.MeshWallpaperPreset
import com.aether.feature.settings.R
import com.aether.feature.settings.ui.LocalSettingsVisuals
import com.aether.feature.settings.ui.MinTouchTarget
import com.aether.feature.settings.ui.SettingsRadioRow
import com.aether.feature.settings.ui.SettingsScreenScaffold
import com.aether.feature.settings.ui.SettingsSecondaryButton
import com.aether.feature.settings.ui.SettingsSection
import com.aether.feature.settings.ui.SettingsSliderRow
import com.aether.feature.settings.ui.SettingsSwitchRow
import kotlin.math.roundToInt

@Composable
fun ThemeStudioRoute(onBack: () -> Unit, viewModel: ThemeStudioViewModel = hiltViewModel()) {
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    ThemeStudioScreen(
        preferences = preferences,
        onBack = onBack,
        actions = ThemeStudioActions(
            onMode = viewModel::setMode,
            onPalette = viewModel::setPalette,
            onDynamicColor = viewModel::setDynamicColor,
            onAccentHue = viewModel::setAccentHue,
            onBubbleRadius = viewModel::setBubbleCornerRadius,
            onTextScale = viewModel::setChatTextScale,
            onHighContrastBubbles = viewModel::setHighContrastBubbles,
            onWallpaper = viewModel::setMeshWallpaper,
            onWallpaperBlur = viewModel::setWallpaperBlur,
            onWallpaperDim = viewModel::setWallpaperDim,
            onLowPowerWallpaper = viewModel::setLowPowerWallpaper,
            onReset = viewModel::reset,
        ),
    )
}

@androidx.compose.runtime.Stable
class ThemeStudioActions(
    val onMode: (ThemeMode) -> Unit,
    val onPalette: (AetherPalette) -> Unit,
    val onDynamicColor: (Boolean) -> Unit,
    val onAccentHue: (Float?) -> Unit,
    val onBubbleRadius: (Float) -> Unit,
    val onTextScale: (Float) -> Unit,
    val onHighContrastBubbles: (Boolean) -> Unit,
    val onWallpaper: (MeshWallpaperPreset) -> Unit,
    val onWallpaperBlur: (Float) -> Unit,
    val onWallpaperDim: (Float) -> Unit,
    val onLowPowerWallpaper: (Boolean) -> Unit,
    val onReset: () -> Unit,
)

/**
 * Sliders and the hue wheel edit a local draft that drives the live preview every frame; the draft is persisted
 * when the gesture ends, so DataStore sees one write per adjustment instead of one per frame.
 */
@Composable
fun ThemeStudioScreen(preferences: ThemePreferences, onBack: () -> Unit, actions: ThemeStudioActions) {
    var draft by remember(preferences) { mutableStateOf(preferences) }
    SettingsScreenScaffold(title = stringResource(R.string.settings_theme_title), onBack = onBack) {
        item(key = "preview") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AetherTheme(preferences = draft.copy(mode = ThemeMode.Light)) {
                    ChatPreviewPane(stringResource(R.string.settings_theme_preview_light), Modifier.weight(1f))
                }
                AetherTheme(preferences = draft.copy(mode = ThemeMode.Dark)) {
                    ChatPreviewPane(stringResource(R.string.settings_theme_preview_dark), Modifier.weight(1f))
                }
            }
        }
        item(key = "mode") {
            SettingsSection(title = stringResource(R.string.settings_theme_mode)) {
                Column(Modifier.selectableGroup()) {
                    ThemeMode.entries.forEach { mode ->
                        SettingsRadioRow(
                            label = stringResource(mode.labelRes()),
                            selected = preferences.mode == mode,
                            onSelect = { actions.onMode(mode) },
                        )
                    }
                }
            }
        }
        item(key = "palettes") {
            SettingsSection(
                title = stringResource(R.string.settings_theme_palettes),
                footer = stringResource(R.string.settings_theme_palettes_footer),
            ) {
                LazyRow(
                    Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                ) {
                    items(AetherPalette.entries, key = { it.name }) { palette ->
                        PaletteSwatch(
                            palette = palette,
                            selected = palette == preferences.lightPalette || palette == preferences.darkPalette,
                            onSelect = { actions.onPalette(palette) },
                        )
                    }
                }
                val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                SettingsSwitchRow(
                    title = stringResource(R.string.settings_theme_material_you),
                    summary = stringResource(
                        if (dynamicSupported) {
                            R.string.settings_theme_material_you_summary
                        } else {
                            R.string.settings_theme_material_you_unsupported
                        },
                    ),
                    checked = preferences.useDynamicColor && dynamicSupported,
                    enabled = dynamicSupported,
                    onCheckedChange = actions.onDynamicColor,
                )
            }
        }
        item(key = "accent") {
            val hue = draft.accentHue
            val hueLabel = stringResource(R.string.settings_theme_accent_hue)
            val hueValue = hue?.let { stringResource(R.string.settings_theme_hue_degrees, it.roundToInt()) }
                ?: stringResource(R.string.settings_theme_accent_palette)
            SettingsSection(title = hueLabel, footer = stringResource(R.string.settings_theme_accent_footer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    HueWheel(
                        hue = hue,
                        onHueChange = { draft = draft.copy(accentHue = it) },
                        onHueChangeFinished = { actions.onAccentHue(draft.accentHue) },
                        label = hueLabel,
                        valueDescription = hueValue,
                        modifier = Modifier.testTag(ThemeStudioTestTags.HUE_WHEEL),
                    )
                    Text(
                        hueValue,
                        style = AetherTheme.typography.telemetry,
                        color = AetherTheme.colors.inkSecondary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    SettingsSecondaryButton(
                        text = stringResource(R.string.settings_theme_accent_reset),
                        onClick = { actions.onAccentHue(null) },
                        enabled = preferences.accentHue != null,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        item(key = "bubbles") { BubbleSection(draft, { draft = it }, preferences, actions) }
        item(key = "wallpapers") { WallpaperSection(draft, { draft = it }, preferences, actions) }
        item(key = "reset") {
            SettingsSecondaryButton(
                text = stringResource(R.string.settings_theme_reset),
                onClick = actions.onReset,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private const val PERCENT = 100f

internal fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.System -> R.string.settings_theme_mode_system
    ThemeMode.Light -> R.string.settings_theme_mode_light
    ThemeMode.Dark -> R.string.settings_theme_mode_dark
}

internal fun AetherPalette.labelRes(): Int = when (this) {
    AetherPalette.ObsidianVelvet -> R.string.settings_palette_obsidian_velvet
    AetherPalette.AmoledPitch -> R.string.settings_palette_amoled_pitch
    AetherPalette.PorcelainStudio -> R.string.settings_palette_porcelain_studio
    AetherPalette.BotanicalDusk -> R.string.settings_palette_botanical_dusk
    AetherPalette.SolarWarmth -> R.string.settings_palette_solar_warmth
}

internal fun MeshWallpaperPreset.labelRes(): Int = when (this) {
    MeshWallpaperPreset.PaletteDefault -> R.string.settings_wallpaper_palette_default
    MeshWallpaperPreset.Aurora -> R.string.settings_wallpaper_aurora
    MeshWallpaperPreset.Lagoon -> R.string.settings_wallpaper_lagoon
    MeshWallpaperPreset.Ember -> R.string.settings_wallpaper_ember
    MeshWallpaperPreset.Orchid -> R.string.settings_wallpaper_orchid
    MeshWallpaperPreset.Nocturne -> R.string.settings_wallpaper_nocturne
}

@Composable
private fun PaletteSwatch(palette: AetherPalette, selected: Boolean, onSelect: () -> Unit) {
    val scheme = remember(palette) { AetherColorSchemes.forPalette(palette) }
    val colors = AetherTheme.colors
    val ring = if (selected) colors.accent else colors.hairline
    val ringWidth = if (selected || LocalSettingsVisuals.current.highContrastOutlines) 3.dp else 1.dp
    Column(
        Modifier
            .width(SwatchWidth)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .testTag(ThemeStudioTestTags.palette(palette)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(SwatchSize)
                .clip(CircleShape)
                .background(scheme.canvas)
                .border(ringWidth, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(SwatchSize / 2).clip(CircleShape).background(scheme.outgoingBubbleBrush))
        }
        Text(
            stringResource(palette.labelRes()),
            style = AetherTheme.typography.labelSmall,
            color = colors.ink,
            maxLines = 2,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** Animated thumbnails of every mesh preset; animation pauses (static snapshot) in low-power mode. */
@Composable
internal fun WallpaperGallery(
    selected: MeshWallpaperPreset?,
    onSelect: (MeshWallpaperPreset?) -> Unit,
    lowPower: Boolean,
    appDefaultLabel: String? = null,
) {
    val colors = AetherTheme.colors
    LazyRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
    ) {
        val options: List<MeshWallpaperPreset?> =
            if (appDefaultLabel != null) listOf(null) + MeshWallpaperPreset.entries else MeshWallpaperPreset.entries
        items(options, key = { it?.name ?: APP_DEFAULT_KEY }) { preset ->
            val isSelected = preset == selected
            val shape = RoundedCornerShape(18.dp)
            Column(
                Modifier
                    .width(TileWidth)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(preset) })
                    .testTag(ThemeStudioTestTags.wallpaper(preset)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .size(width = TileWidth, height = TileHeight)
                        .clip(shape)
                        .border(if (isSelected) 3.dp else 1.dp, if (isSelected) colors.accent else colors.hairline, shape),
                ) {
                    AetherMeshGradient(
                        modifier = Modifier.fillMaxSize(),
                        colors = preset?.colors(colors.isDark) ?: colors.meshColors,
                        lowPower = lowPower,
                    )
                }
                Text(
                    preset?.let { stringResource(it.labelRes()) } ?: appDefaultLabel.orEmpty(),
                    style = AetherTheme.typography.labelSmall,
                    color = colors.ink,
                    modifier = Modifier.padding(top = 6.dp).size(width = TileWidth, height = MinTouchTarget / 2),
                )
            }
        }
    }
}

private const val APP_DEFAULT_KEY = "app-default"
private val SwatchSize = 56.dp
private val SwatchWidth = 76.dp
private val TileWidth = 84.dp
private val TileHeight = 120.dp

object ThemeStudioTestTags {
    const val HUE_WHEEL = "theme-hue-wheel"
    fun palette(palette: AetherPalette) = "theme-palette-${palette.name}"
    fun wallpaper(preset: MeshWallpaperPreset?) = "theme-wallpaper-${preset?.name ?: APP_DEFAULT_KEY}"
}

@Composable
private fun BubbleSection(
    draft: ThemePreferences,
    onDraft: (ThemePreferences) -> Unit,
    preferences: ThemePreferences,
    actions: ThemeStudioActions,
) {
    SettingsSection(title = stringResource(R.string.settings_theme_bubbles)) {
        SettingsSliderRow(
            title = stringResource(R.string.settings_theme_corner_radius),
            value = draft.bubbleCornerRadiusDp,
            onValueChange = { onDraft(draft.copy(bubbleCornerRadiusDp = it)) },
            onValueChangeFinished = { actions.onBubbleRadius(draft.bubbleCornerRadiusDp) },
            valueRange = ThemePreferences.MIN_BUBBLE_RADIUS..ThemePreferences.MAX_BUBBLE_RADIUS,
            steps = (ThemePreferences.MAX_BUBBLE_RADIUS - ThemePreferences.MIN_BUBBLE_RADIUS).toInt() - 1,
            valueLabel = stringResource(R.string.settings_value_dp, draft.bubbleCornerRadiusDp.roundToInt()),
        )
        SettingsSliderRow(
            title = stringResource(R.string.settings_theme_text_size),
            value = draft.chatTextScale,
            onValueChange = { onDraft(draft.copy(chatTextScale = it)) },
            onValueChangeFinished = { actions.onTextScale(draft.chatTextScale) },
            valueRange = ThemePreferences.MIN_CHAT_TEXT_SCALE..ThemePreferences.MAX_CHAT_TEXT_SCALE,
            valueLabel = stringResource(R.string.settings_value_percent, (draft.chatTextScale * PERCENT).roundToInt()),
        )
        SettingsSwitchRow(
            title = stringResource(R.string.settings_theme_high_contrast_bubbles),
            summary = stringResource(R.string.settings_theme_high_contrast_bubbles_summary),
            checked = preferences.highContrastBubbles,
            onCheckedChange = actions.onHighContrastBubbles,
        )
    }
}

@Composable
private fun WallpaperSection(
    draft: ThemePreferences,
    onDraft: (ThemePreferences) -> Unit,
    preferences: ThemePreferences,
    actions: ThemeStudioActions,
) {
    SettingsSection(title = stringResource(R.string.settings_theme_wallpapers)) {
        WallpaperGallery(
            selected = preferences.meshWallpaper,
            onSelect = { preset -> preset?.let(actions.onWallpaper) },
            lowPower = preferences.lowPowerWallpaper,
        )
        SettingsSliderRow(
            title = stringResource(R.string.settings_theme_wallpaper_blur),
            value = draft.wallpaperBlur,
            onValueChange = { onDraft(draft.copy(wallpaperBlur = it)) },
            onValueChangeFinished = { actions.onWallpaperBlur(draft.wallpaperBlur) },
            valueRange = 0f..1f,
            valueLabel = stringResource(R.string.settings_value_percent, (draft.wallpaperBlur * PERCENT).roundToInt()),
        )
        SettingsSliderRow(
            title = stringResource(R.string.settings_theme_wallpaper_dim),
            value = draft.wallpaperDim,
            onValueChange = { onDraft(draft.copy(wallpaperDim = it)) },
            onValueChangeFinished = { actions.onWallpaperDim(draft.wallpaperDim) },
            valueRange = 0f..ThemePreferences.MAX_WALLPAPER_DIM,
            valueLabel = stringResource(R.string.settings_value_percent, (draft.wallpaperDim * PERCENT).roundToInt()),
        )
        SettingsSwitchRow(
            title = stringResource(R.string.settings_theme_low_power_wallpaper),
            summary = stringResource(R.string.settings_theme_low_power_wallpaper_summary),
            checked = preferences.lowPowerWallpaper,
            onCheckedChange = actions.onLowPowerWallpaper,
        )
    }
}
