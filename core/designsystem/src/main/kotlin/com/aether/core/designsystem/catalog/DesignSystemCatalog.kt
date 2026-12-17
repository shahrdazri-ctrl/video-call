package com.aether.core.designsystem.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.adaptive.AetherEmptyDetail
import com.aether.core.designsystem.audio.AetherAudioScrubber
import com.aether.core.designsystem.audio.AetherVoiceRecorderWaveform
import com.aether.core.designsystem.audio.PlaybackSpeed
import com.aether.core.designsystem.avatar.AetherAvatar
import com.aether.core.designsystem.avatar.AetherGroupAvatar
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.core.designsystem.avatar.StoryRingState
import com.aether.core.designsystem.bubble.AetherMessageBubble
import com.aether.core.designsystem.bubble.ClusterPosition
import com.aether.core.designsystem.bubble.MessageBubbleUiModel
import com.aether.core.designsystem.bubble.ReplyQuote
import com.aether.core.designsystem.glass.AetherGlassSurface
import com.aether.core.designsystem.glass.LocalAetherHazeState
import com.aether.core.designsystem.glass.aetherGlassSource
import com.aether.core.designsystem.glass.rememberAetherGlassState
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIcons
import com.aether.core.designsystem.icon.AnimatedMessageTick
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.core.designsystem.navigation.AetherBadge
import com.aether.core.designsystem.navigation.AetherBottomNavPill
import com.aether.core.designsystem.navigation.AetherNavDestination
import com.aether.core.designsystem.navigation.AetherNavItem
import com.aether.core.designsystem.placeholder.ChatListItemSkeleton
import com.aether.core.designsystem.placeholder.ConversationSkeleton
import com.aether.core.designsystem.placeholder.ShimmerHost
import com.aether.core.designsystem.placeholder.ThumbHashBytes
import com.aether.core.designsystem.placeholder.ThumbHashImage
import com.aether.core.designsystem.sheet.AetherBottomSheet
import com.aether.core.designsystem.sheet.AetherMessageActionOverlay
import com.aether.core.designsystem.sheet.MessageAction
import com.aether.core.designsystem.sheet.SheetDetent
import com.aether.core.designsystem.sheet.rememberAetherSheetState
import com.aether.core.designsystem.status.AetherNetworkStatusPill
import com.aether.core.designsystem.status.NetworkPillStatus
import com.aether.core.designsystem.status.NetworkPillUiState
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.wallpaper.AetherMeshGradient
import java.util.Base64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Every core component showcased by [DesignSystemCatalog] and covered by the screenshot suite. */
enum class CatalogComponent(val title: String) {
    Palette("Colour roles"),
    Typography("Typography"),
    Icons("Iconography"),
    MessageTicks("Delivery ticks"),
    MessageBubbles("Message bubbles"),
    Avatars("Avatars & story rings"),
    NavigationPill("Floating navigation pill"),
    NetworkStatus("Network status pill"),
    AudioScrubber("Voice note scrubber"),
    VoiceRecorder("Live recorder waveform"),
    Skeletons("Shimmer skeletons"),
    ThumbHashPlaceholder("ThumbHash placeholder"),
    GlassSurface("Glass surface"),
    MeshGradient("Mesh wallpaper"),
    BottomSheet("Bottom sheet"),
    ActionOverlay("Message action overlay"),
    EmptyDetail("Empty detail pane"),
}

/** Localised sample copy so RTL/Arabic renders exercise real shaping and mirroring. */
@Immutable
data class CatalogSamples(
    val incomingName: String,
    val incomingTop: String,
    val incomingBottom: String,
    val outgoingTop: String,
    val outgoingLong: String,
    val outgoingShort: String,
    val typeSample: String,
    val glassTitle: String,
    val glassBody: String,
    val sheetTitle: String,
    val sheetBody: String,
    val people: ImmutableList<String>,
) {
    companion object {
        val English = CatalogSamples(
            incomingName = "Maya",
            incomingTop = "Are we still on for tonight?",
            incomingBottom = "Bring the tickets 🎟️",
            outgoingTop = "Yes!",
            outgoingLong = "I'll be there at eight — taking the long way around because the bridge is closed",
            outgoingShort = "ok",
            typeSample = "Quiet luxury, loud clarity 0123456789",
            glassTitle = "Frosted glass",
            glassBody = "Backdrop blur with grain and a specular edge",
            sheetTitle = "Share to",
            sheetBody = "Drag between peek, half and expanded detents",
            people = persistentListOf("Maya Lin", "Omar Haddad", "Priya Natarajan", "Jonas Berg", "Lea Moreau"),
        )

        val Arabic = CatalogSamples(
            incomingName = "مايا",
            incomingTop = "هل ما زلنا على موعد الليلة؟",
            incomingBottom = "أحضر التذاكر 🎟️",
            outgoingTop = "نعم!",
            outgoingLong = "سأكون هناك في الثامنة — سآخذ الطريق الطويل لأن الجسر مغلق",
            outgoingShort = "حسنًا",
            typeSample = "فخامة هادئة ووضوح تام ٠١٢٣٤٥٦٧٨٩",
            glassTitle = "زجاج مصنفر",
            glassBody = "ضبابية الخلفية مع حبيبات وحافة لامعة",
            sheetTitle = "مشاركة إلى",
            sheetBody = "اسحب بين المستويات المختلفة",
            people = persistentListOf("مايا لين", "عمر حداد", "بريا ناتاراجان", "يوناس بيرغ", "ليا مورو"),
        )

        fun forLanguage(language: String): CatalogSamples = if (language == "ar") Arabic else English
    }
}

/** Sample copy matching the current configuration locale. */
@Composable
fun rememberCatalogSamples(): CatalogSamples {
    val language = LocalConfiguration.current.locales[0].language
    return remember(language) { CatalogSamples.forLanguage(language) }
}

/**
 * Developer catalog of every Aether component, rendered with the ambient theme. Host it inside `AetherTheme` (e.g.
 * from a debug settings entry) to eyeball palettes, RTL and font scaling on a real device.
 */
@Composable
fun DesignSystemCatalog(
    modifier: Modifier = Modifier,
    components: ImmutableList<CatalogComponent> = CatalogComponent.entries.toImmutableList(),
    contentPadding: PaddingValues = PaddingValues(16.dp),
) {
    val colors = AetherTheme.colors
    LazyColumn(
        modifier = modifier.fillMaxSize().background(colors.canvas),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        items(components, key = { it.name }) { component ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(component.title, style = AetherTheme.typography.title, color = colors.ink)
                CatalogComponentSample(component)
            }
        }
    }
}

/** Renders the canonical sample for one [component]; also the unit rendered by each screenshot test. */
@Composable
fun CatalogComponentSample(component: CatalogComponent, modifier: Modifier = Modifier) {
    val samples = rememberCatalogSamples()
    Box(modifier.fillMaxWidth()) {
        when (component) {
            CatalogComponent.Palette -> PaletteSample()
            CatalogComponent.Typography -> TypographySample(samples)
            CatalogComponent.Icons -> IconsSample()
            CatalogComponent.MessageTicks -> TicksSample()
            CatalogComponent.MessageBubbles -> BubblesSample(samples)
            CatalogComponent.Avatars -> AvatarsSample(samples)
            CatalogComponent.NavigationPill -> NavPillSample()
            CatalogComponent.NetworkStatus -> NetworkSample()
            CatalogComponent.AudioScrubber -> AudioSample()
            CatalogComponent.VoiceRecorder -> RecorderSample()
            CatalogComponent.Skeletons -> SkeletonSample()
            CatalogComponent.ThumbHashPlaceholder -> ThumbHashSample()
            CatalogComponent.GlassSurface -> GlassSample(samples)
            CatalogComponent.MeshGradient -> MeshSample()
            CatalogComponent.BottomSheet -> SheetSample(samples)
            CatalogComponent.ActionOverlay -> OverlaySample(samples)
            CatalogComponent.EmptyDetail -> Box(Modifier.fillMaxWidth().height(160.dp)) { AetherEmptyDetail() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaletteSample() {
    val c = AetherTheme.colors
    val roles = listOf(
        "canvas" to c.canvas, "surface" to c.surface, "elevated" to c.surfaceElevated, "ink" to c.ink,
        "accent" to c.accent, "out start" to c.outgoingBubbleStart, "out end" to c.outgoingBubbleEnd,
        "incoming" to c.incomingBubble, "read" to c.tickRead, "alert" to c.alert, "error" to c.error,
        "online" to c.online,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        roles.forEach { (name, color) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(c.hairline).padding(1.dp)) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(11.dp)).background(color))
                }
                Text(name, style = AetherTheme.typography.caption, color = c.inkSecondary)
            }
        }
    }
}

@Composable
private fun TypographySample(samples: CatalogSamples) {
    val t = AetherTheme.typography
    val styles: List<Pair<String, TextStyle>> = listOf(
        "Display" to t.display, "Headline" to t.headline, "Title" to t.title, "Body" to t.body,
        "Label" to t.label, "Caption" to t.caption, "Timestamp 12:45" to t.timestamp, "Call 01:23:45" to t.callTimer,
        "Safety 31245 78012" to t.safetyNumber,
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        styles.forEach { (name, style) ->
            Text("$name · ${samples.typeSample}", style = style, color = AetherTheme.colors.ink, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconsSample() {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AetherIcon.entries.forEach { icon ->
            Icon(AetherIcons.vector(icon), contentDescription = icon.name, tint = AetherTheme.colors.ink)
        }
    }
}

@Composable
private fun TicksSample() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        MessageTickStatus.entries.forEach { status ->
            Box(Modifier.clip(CircleShape).background(AetherTheme.colors.outgoingBubbleStart).padding(8.dp)) {
                AnimatedMessageTick(status, contentDescription = status.name)
            }
        }
    }
}

@Composable
private fun BubblesSample(s: CatalogSamples) {
    Column {
        AetherMessageBubble(MessageBubbleUiModel("1", s.incomingTop, false, "21:04", ClusterPosition.Top))
        AetherMessageBubble(MessageBubbleUiModel("2", s.incomingBottom, false, "21:04", ClusterPosition.Bottom))
        AetherMessageBubble(
            MessageBubbleUiModel(
                id = "3",
                text = s.outgoingTop,
                isOutgoing = true,
                timestamp = "21:05",
                position = ClusterPosition.Top,
                tickStatus = MessageTickStatus.Read,
                replyQuote = ReplyQuote(s.incomingName, s.incomingTop),
            ),
        )
        AetherMessageBubble(MessageBubbleUiModel("4", s.outgoingLong, true, "21:05", ClusterPosition.Middle, MessageTickStatus.Delivered))
        AetherMessageBubble(MessageBubbleUiModel("5", s.outgoingShort, true, "21:06", ClusterPosition.Bottom, MessageTickStatus.Sent))
    }
}

@Composable
private fun AvatarsSample(s: CatalogSamples) {
    val people = s.people.mapIndexed { index, name ->
        AvatarUiModel(
            id = "user-$index",
            displayName = name,
            imageUrl = null,
            isOnline = index % 2 == 0,
            story = StoryRingState.entries[index % StoryRingState.entries.size],
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        people.take(4).forEach { AetherAvatar(it, size = 56.dp) }
        AetherGroupAvatar(people.toImmutableList(), size = 56.dp)
    }
}

@Composable
private fun NavPillSample() {
    val items = persistentListOf(
        AetherNavItem(AetherNavDestination.Chats, unreadCount = 3),
        AetherNavItem(AetherNavDestination.Stories),
        AetherNavItem(AetherNavDestination.Calls, unreadCount = 120),
        AetherNavItem(AetherNavDestination.Communities),
    )
    var selected by remember { mutableStateOf(AetherNavDestination.Chats) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        AetherBottomNavPill(items = items, selected = selected, onSelect = { selected = it })
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AetherBadge(count = 1)
            AetherBadge(count = 42)
            AetherBadge(count = 1_000)
        }
    }
}

@Composable
private fun NetworkSample() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        NetworkPillStatus.entries.filter { it.isVisible }.forEach { status ->
            AetherNetworkStatusPill(NetworkPillUiState(status, queuedCount = if (status == NetworkPillStatus.Offline) 3 else 0))
        }
    }
}

private val SampleWaveform: ImmutableList<Float> = List(96) { i ->
    val t = i / 96f
    (0.25f + 0.65f * abs(sin(t * PI * 5).toFloat()) * (0.55f + 0.45f * sin(t * PI * 13).toFloat().let(::abs))).coerceIn(0f, 1f)
}.toImmutableList()

@Composable
private fun AudioSample() {
    val colors = AetherTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.clip(RoundedCornerShape(20.dp)).background(colors.incomingBubble).padding(10.dp)) {
            AetherAudioScrubber(
                samples = SampleWaveform,
                progress = 0.35f,
                isPlaying = false,
                speed = PlaybackSpeed.Normal,
                durationLabel = "0:42",
                onPlayPause = {},
                onSeek = {},
                onSpeedChange = {},
            )
        }
        Box(Modifier.clip(RoundedCornerShape(20.dp)).background(colors.outgoingBubbleStart).padding(10.dp)) {
            AetherAudioScrubber(
                samples = SampleWaveform,
                progress = 0.7f,
                isPlaying = true,
                speed = PlaybackSpeed.Fast,
                durationLabel = "1:05",
                onPlayPause = {},
                onSeek = {},
                onSpeedChange = {},
                isOutgoing = true,
            )
        }
    }
}

@Composable
private fun RecorderSample() {
    AetherVoiceRecorderWaveform(amplitudes = SampleWaveform.take(60).toImmutableList(), modifier = Modifier.fillMaxWidth())
}

@Composable
private fun SkeletonSample() {
    Column {
        ShimmerHost {
            ChatListItemSkeleton()
            ChatListItemSkeleton()
        }
        ConversationSkeleton(rows = 3)
    }
}

private val SampleThumbHash = ThumbHashBytes(Base64.getDecoder().decode("4PcFnJqIiIiAiIeHeHeAhweoiA=="))

@Composable
private fun ThumbHashSample() {
    ThumbHashImage(
        hash = SampleThumbHash,
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(18.dp)),
        contentDescription = null,
    )
}

@Composable
private fun GlassSample(s: CatalogSamples) {
    val haze = rememberAetherGlassState()
    Box(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(24.dp))) {
        AetherMeshGradient(modifier = Modifier.fillMaxSize().aetherGlassSource(haze), animate = false)
        AetherGlassSurface(modifier = Modifier.align(Alignment.Center).padding(20.dp).fillMaxWidth(), hazeState = haze) {
            Column(Modifier.padding(18.dp)) {
                Text(s.glassTitle, style = AetherTheme.typography.title, color = AetherTheme.colors.ink)
                Text(s.glassBody, style = AetherTheme.typography.bodySmall, color = AetherTheme.colors.inkSecondary)
            }
        }
    }
}

@Composable
private fun MeshSample() {
    AetherMeshGradient(modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(24.dp)), animate = false)
}

@Composable
private fun SheetSample(s: CatalogSamples) {
    val state = rememberAetherSheetState(initial = SheetDetent.Half)
    val haze = rememberAetherGlassState()
    Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(24.dp))) {
        AetherMeshGradient(modifier = Modifier.fillMaxSize().aetherGlassSource(haze), animate = false)
        CompositionLocalProvider(LocalAetherHazeState provides haze) {
            AetherBottomSheet(state = state, onDismissRequest = {}) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(s.sheetTitle, style = AetherTheme.typography.title, color = AetherTheme.colors.ink)
                    Text(s.sheetBody, style = AetherTheme.typography.body, color = AetherTheme.colors.inkSecondary)
                }
            }
        }
    }
}

private val SampleReactions = persistentListOf("❤️", "😂", "😮", "😢", "🙏", "👍")

@Composable
private fun OverlaySample(s: CatalogSamples) {
    val actions = persistentListOf(
        MessageAction("reply", "Reply", AetherIcon.Reply),
        MessageAction("forward", "Forward", AetherIcon.Forward),
        MessageAction("copy", "Copy", AetherIcon.Copy),
        MessageAction("pin", "Pin", AetherIcon.Pin),
        MessageAction("delete", "Delete", AetherIcon.Delete, destructive = true),
    )
    val model = MessageBubbleUiModel("o", s.outgoingTop, true, "21:05", ClusterPosition.Single, MessageTickStatus.Read)
    var anchor by remember { mutableStateOf<Rect?>(null) }
    Box(Modifier.fillMaxWidth().height(400.dp).clip(RoundedCornerShape(24.dp)).background(AetherTheme.colors.canvas)) {
        Box(
            Modifier.align(Alignment.Center).width(220.dp).padding(horizontal = 8.dp)
                .onGloballyPositioned { anchor = it.boundsInWindow() },
        ) { AetherMessageBubble(model.copy(id = "anchor")) }
        anchor?.let { bounds ->
            AetherMessageActionOverlay(
                visible = true,
                anchorBounds = bounds,
                isOutgoing = true,
                reactions = SampleReactions,
                actions = actions,
                onReaction = {},
                onAction = {},
                onDismiss = {},
                selectedReaction = SampleReactions.first(),
            ) { Box(Modifier.width(bounds.width.toDp())) { AetherMessageBubble(model) } }
        }
    }
}

@Composable
private fun Float.toDp() = with(LocalDensity.current) { this@toDp.toDp() }
