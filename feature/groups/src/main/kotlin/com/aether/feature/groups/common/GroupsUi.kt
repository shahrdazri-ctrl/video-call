package com.aether.feature.groups.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aether.core.database.model.GroupRole
import com.aether.core.designsystem.avatar.AetherAvatar
import com.aether.core.designsystem.avatar.AetherGroupAvatar
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.core.designsystem.glass.AetherGlassSurface
import com.aether.core.designsystem.sheet.AetherSheetState
import com.aether.core.designsystem.sheet.SheetDetent
import com.aether.core.designsystem.sheet.rememberAetherSheetState
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.groups.R
import kotlinx.collections.immutable.ImmutableList

/** Frosted top bar with a back affordance, a title/subtitle stack and trailing actions. */
@Composable
fun GroupsTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = AetherTheme.colors
    AetherGlassSurface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(24.dp),
        border = colors.hairline,
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.groups_back), tint = colors.ink)
            }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    title,
                    style = AetherTheme.typography.title,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = AetherTheme.typography.caption,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            actions()
        }
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = AetherTheme.typography.labelSmall,
        color = AetherTheme.colors.inkTertiary,
        modifier = modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** Elevated porcelain/obsidian card with a hairline border. */
@Composable
fun GroupsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = AetherTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(colors.surfaceElevated)
            .padding(vertical = 4.dp),
        content = content,
    )
}

/** A tappable settings-style row: leading icon tile, title/subtitle, optional trailing content. */
@Composable
fun GroupsRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
    tint: Color = AetherTheme.colors.accent,
    destructive: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = AetherTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            val iconTint = if (destructive) colors.error else tint
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = AetherTheme.typography.bodyEmphasis, color = if (destructive) colors.error else colors.ink)
            if (subtitle != null) Text(subtitle, style = AetherTheme.typography.bodySmall, color = colors.inkSecondary)
        }
        trailing()
    }
}

/** Gradient pill used for the primary action of a screen. */
@Composable
fun PrimaryPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val colors = AetherTheme.colors
    val background = if (enabled) colors.outgoingBubbleBrush else Brush.linearGradient(listOf(colors.hairline, colors.hairline))
    Box(
        modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(background)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), color = colors.onOutgoingBubble, strokeWidth = 2.dp)
        } else {
            Text(text, style = AetherTheme.typography.label, color = if (enabled) colors.onOutgoingBubble else colors.inkTertiary)
        }
    }
}

/** Compact role chip shown next to staff members. */
@Composable
fun RoleBadge(role: GroupRole, modifier: Modifier = Modifier) {
    val colors = AetherTheme.colors
    val (label, tint) = when (role) {
        GroupRole.OWNER -> stringResource(R.string.groups_role_owner) to colors.alert
        GroupRole.ADMIN -> stringResource(R.string.groups_role_admin) to colors.accent
        GroupRole.MODERATOR -> stringResource(R.string.groups_role_moderator) to colors.tickRead
        else -> return
    }
    Text(
        label,
        style = AetherTheme.typography.labelSmall,
        color = tint,
        modifier = modifier.clip(CircleShape).background(tint.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

@Immutable
data class GroupAvatarUi(
    val id: String,
    val name: String,
    val imagePath: String?,
    val members: ImmutableList<AvatarUiModel>,
)

/** Group icon when set, otherwise the 2×2 member collage, otherwise a monogram. */
@Composable
fun GroupAvatar(model: GroupAvatarUi, modifier: Modifier = Modifier, size: Dp = 48.dp) {
    when {
        model.imagePath != null || model.members.isEmpty() -> AetherAvatar(
            model = AvatarUiModel(id = model.id, displayName = model.name, imageUrl = model.imagePath),
            modifier = modifier,
            size = size,
        )
        else -> AetherGroupAvatar(members = model.members, modifier = modifier, size = size, contentDescription = model.name)
    }
}

/** Empty / error state with a headline and a hint. */
@Composable
fun GroupsEmptyState(title: String, hint: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = AetherTheme.typography.title, color = AetherTheme.colors.ink)
        Text(hint, style = AetherTheme.typography.body, color = AetherTheme.colors.inkSecondary)
    }
}

/** Sheet state that animates to [detent] while [visible] and hides otherwise. */
@Composable
fun rememberGroupsSheet(visible: Boolean, detent: SheetDetent = SheetDetent.Half): AetherSheetState {
    val sheet = rememberAetherSheetState()
    val motion = AetherTheme.motion
    LaunchedEffect(visible) { sheet.animateTo(if (visible) detent else SheetDetent.Hidden, motion.sheetDetent()) }
    return sheet
}

@Composable
fun groupsFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AetherTheme.colors.accent,
    unfocusedBorderColor = AetherTheme.colors.hairline,
    focusedContainerColor = AetherTheme.colors.surfaceElevated,
    unfocusedContainerColor = AetherTheme.colors.surfaceElevated,
    cursorColor = AetherTheme.colors.accent,
)

/**
 * Outlined field with the Aether type scale. The label sits above the field instead of floating inside it: Material's
 * floating label animates between Material type styles whose letter spacing units differ from Aether's, which fails
 * text-style interpolation.
 */
@Composable
fun GroupsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    fieldTag: String = "",
) {
    val colors = AetherTheme.colors
    Column(modifier) {
        Text(
            label,
            style = AetherTheme.typography.caption,
            color = colors.inkSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            textStyle = AetherTheme.typography.body.copy(color = colors.ink),
            shape = RoundedCornerShape(18.dp),
            colors = groupsFieldColors(),
            modifier = Modifier.fillMaxWidth().testTag(fieldTag).semantics { contentDescription = label },
        )
        supporting?.let {
            Text(
                it,
                style = AetherTheme.typography.caption,
                color = colors.inkTertiary,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
        }
    }
}
