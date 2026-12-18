package com.aether.app.platform.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.aether.app.MainActivity
import com.aether.app.R
import com.aether.core.common.navigation.AetherLinks
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow

/** Widgets are created by the launcher, not by Hilt; they reach the graph through this entry point. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun chatsWidgetData(): ChatsWidgetData
}

private fun widgetData(context: Context): Flow<ChatsWidgetState> =
    EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java).chatsWidgetData().observe()

/** Intents the widgets fire; all of them land in [MainActivity], which maps them onto typed destinations. */
internal object WidgetIntents {
    fun openApp(context: Context): Intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)

    fun openChat(context: Context, chatId: String): Intent =
        Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(AetherLinks.chat(chatId)))

    fun voiceNote(context: Context, chatId: String?): Intent = Intent(context, MainActivity::class.java)
        .setAction(MainActivity.ACTION_QUICK_VOICE_NOTE)
        .apply { if (chatId != null) putExtra(MainActivity.EXTRA_CHAT_ID, chatId).setData(Uri.parse(AetherLinks.chat(chatId))) }
}

/**
 * Phase 178 — "Chats" glass widget: pinned chats first, then the most recent, each with its unread badge; tapping a
 * row opens that conversation. Shows names and counts only, never message text, and only the unread total when
 * Notification Studio hides all content.
 */
class ChatsWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val states = widgetData(context)
        provideContent {
            val state by states.collectAsState(initial = null)
            GlanceTheme { ChatsWidgetContent(state) }
        }
    }
}

/** Phase 178 — "Quick voice note": one tap to record into a chosen chat, plus shortcuts to the top conversations. */
class QuickVoiceNoteWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val states = widgetData(context)
        provideContent {
            val state by states.collectAsState(initial = null)
            GlanceTheme { QuickVoiceNoteContent(state) }
        }
    }
}

class ChatsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ChatsWidget()
}

class QuickVoiceNoteWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickVoiceNoteWidget()
}

private val ROW_HEIGHT = 48.dp

@Composable
private fun Glass(onClick: Action, content: @Composable () -> Unit) {
    Box(
        GlanceModifier.fillMaxSize()
            .cornerRadius(24.dp)
            .background(GlanceTheme.colors.widgetBackground)
            .padding(12.dp)
            .clickable(onClick),
    ) { content() }
}

@Composable
private fun ChatsWidgetContent(state: ChatsWidgetState?) {
    val context = LocalContext.current
    Glass(onClick = actionStartActivity(WidgetIntents.openApp(context))) {
        Column(GlanceModifier.fillMaxSize()) {
            val ready = state as? ChatsWidgetState.Ready
            Header(
                title = context.getString(R.string.widget_chats_title),
                unread = ready?.totalUnread ?: 0,
            )
            Spacer(GlanceModifier.height(8.dp))
            when {
                state == null -> Unit
                state is ChatsWidgetState.SignedOut -> Message(context.getString(R.string.widget_signed_out))
                ready != null && ready.hideNames -> Message(
                    context.resources.getQuantityString(R.plurals.widget_unread_total, ready.totalUnread, ready.totalUnread),
                )
                ready != null && ready.chats.isEmpty() -> Message(context.getString(R.string.widget_no_chats))
                ready != null -> LazyColumn(GlanceModifier.fillMaxSize()) {
                    items(ready.chats, itemId = { it.chatId.hashCode().toLong() }) { chat -> ChatRow(chat) }
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, unread: Int) {
    val context = LocalContext.current
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Image(
            ImageProvider(R.drawable.ic_notification),
            contentDescription = null,
            modifier = GlanceModifier.size(20.dp),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
        )
        Spacer(GlanceModifier.width(8.dp))
        Text(
            title,
            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.defaultWeight(),
        )
        if (unread > 0) {
            Badge(unread, context.resources.getQuantityString(R.plurals.widget_unread_total, unread, unread))
        }
    }
}

@Composable
private fun ChatRow(chat: WidgetChat) {
    val context = LocalContext.current
    val description = if (chat.unread > 0) {
        context.resources.getQuantityString(R.plurals.widget_chat_unread, chat.unread, chat.title, chat.unread)
    } else {
        chat.title
    }
    Row(
        GlanceModifier.fillMaxWidth().height(ROW_HEIGHT)
            .clickable(actionStartActivity(WidgetIntents.openChat(context, chat.chatId)))
            .semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Initial(chat.title)
        Spacer(GlanceModifier.width(10.dp))
        Text(
            chat.title,
            maxLines = 1,
            style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = 14.sp,
                fontWeight = if (chat.unread > 0) FontWeight.Bold else FontWeight.Normal,
            ),
            modifier = GlanceModifier.defaultWeight(),
        )
        if (chat.pinned) {
            Image(
                ImageProvider(R.drawable.ic_widget_pin),
                contentDescription = context.getString(R.string.widget_pinned),
                modifier = GlanceModifier.size(16.dp),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
            )
            Spacer(GlanceModifier.width(6.dp))
        }
        if (chat.unread > 0) Badge(chat.unread, null, muted = chat.muted)
    }
}

@Composable
private fun Initial(title: String) {
    Box(
        GlanceModifier.size(32.dp).cornerRadius(16.dp).background(GlanceTheme.colors.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title.removePrefix("@").take(1).uppercase(),
            style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 14.sp, fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
private fun Badge(count: Int, description: String?, muted: Boolean = false) {
    val label = if (count > MAX_BADGE) "$MAX_BADGE+" else count.toString()
    Box(
        GlanceModifier.height(22.dp).cornerRadius(11.dp)
            .background(if (muted) GlanceTheme.colors.outline else GlanceTheme.colors.primary)
            .padding(horizontal = 7.dp)
            .let { if (description != null) it.semantics { contentDescription = description } else it },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(color = GlanceTheme.colors.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun Message(text: String) {
    Text(text, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp))
}

@Composable
private fun QuickVoiceNoteContent(state: ChatsWidgetState?) {
    val context = LocalContext.current
    val ready = state as? ChatsWidgetState.Ready
    val signedIn = ready != null
    val tap = if (signedIn) {
        actionStartActivity(WidgetIntents.voiceNote(context, null))
    } else {
        actionStartActivity(WidgetIntents.openApp(context))
    }
    Glass(onClick = tap) {
        Column(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                GlanceModifier.size(56.dp).cornerRadius(28.dp).background(GlanceTheme.colors.primary)
                    .clickable(tap)
                    .semantics { contentDescription = context.getString(R.string.widget_voice_note_action) },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    ImageProvider(R.drawable.ic_widget_mic),
                    contentDescription = null,
                    modifier = GlanceModifier.size(28.dp),
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimary),
                )
            }
            Spacer(GlanceModifier.height(6.dp))
            Text(
                context.getString(if (signedIn) R.string.widget_voice_note_title else R.string.widget_signed_out),
                maxLines = 2,
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            )
            if (ready != null && !ready.hideNames) {
                Spacer(GlanceModifier.height(6.dp))
                ready.chats.take(VOICE_SHORTCUTS).forEach { chat ->
                    Row(
                        GlanceModifier.fillMaxWidth().height(ROW_HEIGHT)
                            .clickable(actionStartActivity(WidgetIntents.voiceNote(context, chat.chatId)))
                            .semantics { contentDescription = context.getString(R.string.widget_voice_note_to, chat.title) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Initial(chat.title)
                        Spacer(GlanceModifier.width(8.dp))
                        Text(chat.title, maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 13.sp))
                    }
                }
            }
        }
    }
}

private const val MAX_BADGE = 99
private const val VOICE_SHORTCUTS = 3
