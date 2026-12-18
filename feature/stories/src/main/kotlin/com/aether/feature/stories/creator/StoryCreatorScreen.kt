package com.aether.feature.stories.creator

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.aether.core.database.model.AudienceListType
import com.aether.core.database.model.StoryAudience
import com.aether.core.designsystem.avatar.AetherAvatar
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.stories.R
import com.aether.feature.stories.common.StoryFont
import com.aether.feature.stories.common.StoryGradient
import com.aether.feature.stories.common.textStyle

object StoryCreatorTestTags {
    const val ROOT = "studio"
    const val CLOSE = "studio-close"
    const val TEXT_FIELD = "studio-text"
    const val CAPTION_FIELD = "studio-caption"
    const val PICK_PHOTO = "studio-pick-photo"
    const val TAKE_PHOTO = "studio-take-photo"
    const val EDIT_PHOTO = "studio-edit-photo"
    const val REMOVE_PHOTO = "studio-remove-photo"
    const val PHOTO = "studio-photo"
    const val AUDIENCE = "studio-audience"
    const val AUDIENCE_SHEET = "studio-audience-sheet"
    const val AUDIENCE_DONE = "studio-audience-done"
    const val LIST_EDITOR = "studio-list-editor"
    const val LIST_SAVE = "studio-list-save"
    const val POST = "studio-post"
    const val ERROR = "studio-error"
    const val BUSY = "studio-busy"
    fun mode(mode: CreatorMode) = "studio-mode-${mode.name}"
    fun font(font: StoryFont) = "studio-font-${font.key}"
    fun gradient(gradient: StoryGradient) = "studio-gradient-${gradient.name}"
    fun audience(audience: StoryAudience) = "studio-audience-${audience.name}"
    fun editList(type: AudienceListType) = "studio-edit-list-${type.name}"
    fun member(userId: String) = "studio-member-$userId"
}

/** The creator studio; pickers, the camera and the overlay editor are launched by [StoryCreatorRoute]. */
@Composable
fun StoryCreatorScreen(state: StoryCreatorUiState, actions: StoryCreatorActions, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color.Black).testTag(StoryCreatorTestTags.ROOT)) {
        when (state.mode) {
            CreatorMode.Text -> TextCanvas(state, actions)
            CreatorMode.Photo -> PhotoCanvas(state, actions)
        }
        TopBar(state, actions, Modifier.align(Alignment.TopCenter))
        BottomBar(state, actions, Modifier.align(Alignment.BottomCenter))
        state.error?.let { error ->
            Text(
                stringResource(error),
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 64.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AetherTheme.colors.surfaceElevated)
                    .clickable(onClick = actions.onDismissError)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag(StoryCreatorTestTags.ERROR),
                style = AetherTheme.typography.body,
                color = AetherTheme.colors.ink,
            )
        }
        if (state.preparing || state.posting) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).testTag(StoryCreatorTestTags.BUSY), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    Spacer(Modifier.size(12.dp))
                    Text(
                        stringResource(if (state.posting) R.string.studio_posting else R.string.studio_preparing),
                        color = Color.White,
                        style = AetherTheme.typography.label,
                    )
                }
            }
        }
        if (state.choosingAudience) {
            val editor = state.editingList
            if (editor == null) {
                AudienceSheet(state, actions, Modifier.align(Alignment.BottomCenter))
            } else {
                ListEditor(editor, actions, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun TopBar(state: StoryCreatorUiState, actions: StoryCreatorActions, modifier: Modifier) {
    Row(modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(actions.onClose, Modifier.testTag(StoryCreatorTestTags.CLOSE)) {
            Icon(Icons.Rounded.Close, stringResource(R.string.studio_close), tint = Color.White)
        }
        Spacer(Modifier.weight(1f))
        CreatorMode.entries.forEach { mode ->
            val selected = state.mode == mode
            Text(
                stringResource(if (mode == CreatorMode.Text) R.string.studio_mode_text else R.string.studio_mode_photo),
                Modifier
                    .padding(horizontal = 4.dp)
                    .clip(CircleShape)
                    .background(if (selected) Color.White else Color.White.copy(alpha = 0.16f))
                    .selectable(selected, role = Role.Tab) { actions.onMode(mode) }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag(StoryCreatorTestTags.mode(mode)),
                style = AetherTheme.typography.label,
                color = if (selected) Color.Black else Color.White,
            )
        }
        Spacer(Modifier.weight(1f))
        if (state.mode == CreatorMode.Photo && state.photo != null) {
            IconButton(actions.onEditPhoto, Modifier.testTag(StoryCreatorTestTags.EDIT_PHOTO)) {
                Icon(Icons.Rounded.Draw, stringResource(R.string.studio_edit_photo), tint = Color.White)
            }
            IconButton(actions.onRemovePhoto, Modifier.testTag(StoryCreatorTestTags.REMOVE_PHOTO)) {
                Icon(Icons.Rounded.Close, stringResource(R.string.studio_remove_photo), tint = Color.White)
            }
        } else {
            Spacer(Modifier.size(48.dp))
        }
    }
}

@Composable
private fun TextCanvas(state: StoryCreatorUiState, actions: StoryCreatorActions) {
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(state.gradient.colors)), contentAlignment = Alignment.Center) {
        val hint = stringResource(R.string.studio_text_hint)
        BasicTextField(
            value = state.text,
            onValueChange = actions.onText,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
                .semantics { contentDescription = hint }
                .testTag(StoryCreatorTestTags.TEXT_FIELD),
            textStyle = state.font.textStyle(),
            cursorBrush = SolidColor(Color.White),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.Center) {
                    if (state.text.isEmpty()) {
                        Text(hint, style = state.font.textStyle(), color = Color.White.copy(alpha = 0.6f))
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
private fun PhotoCanvas(state: StoryCreatorUiState, actions: StoryCreatorActions) {
    val photo = state.photo
    if (photo == null) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SourceButton(Icons.Rounded.AddPhotoAlternate, R.string.studio_pick_photo, StoryCreatorTestTags.PICK_PHOTO, actions.onPickPhoto)
            SourceButton(Icons.Rounded.PhotoCamera, R.string.studio_take_photo, StoryCreatorTestTags.TAKE_PHOTO, actions.onTakePhoto)
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = photo.displayUri,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().testTag(StoryCreatorTestTags.PHOTO),
        )
        val hint = stringResource(R.string.studio_caption_hint)
        BasicTextField(
            value = state.text,
            onValueChange = actions.onText,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 140.dp, start = 24.dp, end = 24.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .semantics { contentDescription = hint }
                .testTag(StoryCreatorTestTags.CAPTION_FIELD),
            textStyle = AetherTheme.typography.body.copy(color = Color.White, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(Color.White),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.Center) {
                    if (state.text.isEmpty()) Text(hint, style = AetherTheme.typography.body, color = Color.White.copy(alpha = 0.6f))
                    inner()
                }
            },
        )
    }
}

@Composable
private fun SourceButton(icon: ImageVector, @StringRes label: Int, tag: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Color.White)
        Spacer(Modifier.size(16.dp))
        Text(stringResource(label), style = AetherTheme.typography.bodyEmphasis, color = Color.White)
    }
}

@Composable
private fun BottomBar(state: StoryCreatorUiState, actions: StoryCreatorActions, modifier: Modifier) {
    Column(modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.mode == CreatorMode.Text) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                StoryFont.entries.forEach { font -> FontChip(font, font == state.font) { actions.onFont(font) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StoryGradient.entries.forEach { gradient ->
                    GradientSwatch(gradient, gradient == state.gradient) { actions.onGradient(gradient) }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable(role = Role.Button) { actions.onChooseAudience(true) }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag(StoryCreatorTestTags.AUDIENCE),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Group, null, tint = Color.White)
                Spacer(Modifier.size(8.dp))
                Text(
                    stringResource(R.string.studio_share_with, audienceLabel(state.audience)),
                    style = AetherTheme.typography.label,
                    color = Color.White,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.size(12.dp))
            Button(
                onClick = actions.onPost,
                enabled = state.canPost,
                modifier = Modifier.testTag(StoryCreatorTestTags.POST),
                colors = ButtonDefaults.buttonColors(containerColor = AetherTheme.colors.accent),
            ) { Text(stringResource(R.string.studio_post)) }
        }
    }
}

@Composable
private fun FontChip(font: StoryFont, selected: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.studio_font, font.name)
    Text(
        "Aa",
        Modifier
            .clip(CircleShape)
            .background(if (selected) Color.White else Color.Black.copy(alpha = 0.3f))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics { contentDescription = label }
            .testTag(StoryCreatorTestTags.font(font)),
        style = font.textStyle(size = 16),
        color = if (selected) Color.Black else Color.White,
    )
}

@Composable
private fun GradientSwatch(gradient: StoryGradient, selected: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.studio_gradient, gradient.name)
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Brush.linearGradient(gradient.colors))
            .border(if (selected) 3.dp else 1.dp, Color.White, CircleShape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(StoryCreatorTestTags.gradient(gradient)),
    )
}

@Composable
private fun audienceLabel(audience: StoryAudience): String = stringResource(
    when (audience) {
        StoryAudience.CONTACTS_EXCEPT -> R.string.studio_audience_except
        StoryAudience.CLOSE_FRIENDS -> R.string.studio_audience_close
        StoryAudience.ONLY_SHARE_WITH -> R.string.studio_audience_only
        else -> R.string.studio_audience_all
    },
)

@Composable
private fun AudienceSheet(state: StoryCreatorUiState, actions: StoryCreatorActions, modifier: Modifier) {
    val colors = AetherTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(colors.surfaceElevated)
            .navigationBarsPadding()
            .padding(16.dp)
            .testTag(StoryCreatorTestTags.AUDIENCE_SHEET),
    ) {
        Text(stringResource(R.string.studio_audience_title), style = AetherTheme.typography.title, color = colors.ink)
        Spacer(Modifier.size(8.dp))
        StoryCreatorUiState.Audiences.forEach { audience ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .selectable(state.audience == audience, role = Role.RadioButton) { actions.onAudience(audience) }
                    .testTag(StoryCreatorTestTags.audience(audience)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = state.audience == audience, onClick = null)
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(audienceLabel(audience), style = AetherTheme.typography.bodyEmphasis, color = colors.ink)
                    state.countOf(audience)?.let { count ->
                        Text(
                            pluralStringResource(R.plurals.studio_list_count, count, count),
                            style = AetherTheme.typography.caption,
                            color = colors.inkSecondary,
                        )
                    }
                }
                StoryCreatorUiState.listOf(audience)?.let { type ->
                    TextButton({ actions.onEditList(type) }, Modifier.testTag(StoryCreatorTestTags.editList(type))) {
                        Text(stringResource(R.string.studio_list_edit))
                    }
                }
            }
        }
        TextButton(
            { actions.onChooseAudience(false) },
            Modifier.align(Alignment.End).testTag(StoryCreatorTestTags.AUDIENCE_DONE),
        ) { Text(stringResource(R.string.studio_audience_done)) }
    }
}

@Composable
private fun ListEditor(editor: AudienceListEditorUi, actions: StoryCreatorActions, modifier: Modifier) {
    val colors = AetherTheme.colors
    val title = when (editor.type) {
        AudienceListType.EXCEPT -> R.string.studio_list_title_except
        AudienceListType.ONLY_SHARE_WITH -> R.string.studio_list_title_only
        else -> R.string.studio_list_title_close
    }
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(max = 560.dp)
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(colors.surfaceElevated)
            .navigationBarsPadding()
            .padding(16.dp)
            .testTag(StoryCreatorTestTags.LIST_EDITOR),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(actions.onCancelList) { Icon(Icons.Rounded.Close, stringResource(R.string.stories_close), tint = colors.ink) }
            Text(stringResource(title), Modifier.weight(1f), style = AetherTheme.typography.title, color = colors.ink)
            TextButton(actions.onSaveList, Modifier.testTag(StoryCreatorTestTags.LIST_SAVE)) {
                Text(stringResource(R.string.studio_list_save))
            }
        }
        if (editor.contacts.isEmpty()) {
            Text(
                stringResource(R.string.studio_list_empty),
                Modifier.padding(16.dp),
                style = AetherTheme.typography.body,
                color = colors.inkSecondary,
            )
        }
        LazyColumn {
            items(editor.contacts, key = { it.userId }) { contact ->
                val checked = contact.userId in editor.selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(checked, role = Role.Checkbox) { actions.onToggleMember(contact.userId) }
                        .padding(vertical = 8.dp)
                        .testTag(StoryCreatorTestTags.member(contact.userId)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AetherAvatar(contact.avatar, size = 40.dp, contentDescription = null)
                    Spacer(Modifier.size(12.dp))
                    Text(contact.avatar.displayName, Modifier.weight(1f), style = AetherTheme.typography.bodyEmphasis, color = colors.ink)
                    Checkbox(checked = checked, onCheckedChange = null)
                }
            }
        }
    }
}
