package com.aether.core.sync.chat

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.MessageDao
import com.aether.core.database.dao.StarDao
import com.aether.core.database.entity.MessageReminderEntity
import com.aether.core.database.model.MessageType
import com.aether.core.sync.R
import com.aether.core.sync.crdt.HybridLogicalClock
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Deep links into a conversation, handled by the `:app` NavHost (`aether://chat/{chatId}?focusMessageId=…`). */
object ChatDeepLinks {
    const val SCHEME = "aether"
    const val HOST_CHAT = "chat"
    const val BASE = "$SCHEME://$HOST_CHAT"

    fun chat(chatId: Ulid, focusMessageId: Ulid? = null): Uri = Uri.Builder()
        .scheme(SCHEME)
        .authority(HOST_CHAT)
        .appendPath(chatId.toString())
        .apply { focusMessageId?.let { appendQueryParameter("focusMessageId", it.toString()) } }
        .build()
}

/** Quick picks of the "Remind me" sheet (Phase 097). */
enum class ReminderPreset { IN_ONE_HOUR, TONIGHT, TOMORROW_MORNING }

/** Pure time math for reminder presets (unit-tested; zone injectable). */
object ReminderTimes {
    private val TONIGHT: LocalTime = LocalTime.of(20, 0)
    private val MORNING: LocalTime = LocalTime.of(9, 0)

    fun resolve(preset: ReminderPreset, now: Instant, zone: ZoneId): Instant {
        val local = ZonedDateTime.ofInstant(now, zone)
        return when (preset) {
            ReminderPreset.IN_ONE_HOUR -> now.plusSeconds(3_600)
            ReminderPreset.TONIGHT -> {
                val tonight = local.with(TONIGHT)
                if (tonight.isAfter(local)) tonight.toInstant() else local.plusDays(1).with(TONIGHT).toInstant()
            }
            ReminderPreset.TOMORROW_MORNING -> ZonedDateTime.of(LocalDate.from(local).plusDays(1), MORNING, zone).toInstant()
        }
    }
}

/** Phase 097 — local "Remind me about this message" triggers backed by WorkManager. */
interface MessageReminderRepository {
    fun observePending(): Flow<List<MessageReminderEntity>>

    suspend fun remind(messageId: Ulid, at: Instant): Ulid

    suspend fun cancel(reminderId: Ulid)
}

class WorkManagerReminderRepository(
    private val stars: StarDao,
    private val workManager: () -> WorkManager,
    private val hlc: HybridLogicalClock,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) : MessageReminderRepository {
    override fun observePending(): Flow<List<MessageReminderEntity>> = stars.observePendingReminders()

    override suspend fun remind(messageId: Ulid, at: Instant): Ulid {
        val id = hlc.nextOperationId()
        val now = Instant.ofEpochMilli(clock.nowMillis())
        val work = "$WORK_PREFIX$id"
        withContext(dispatchers.io) {
            stars.addReminder(MessageReminderEntity(id = id, messageId = messageId, remindAt = at, workName = work, createdAt = now))
        }
        val request = OneTimeWorkRequestBuilder<MessageReminderWorker>()
            .setInitialDelay((at.toEpochMilli() - now.toEpochMilli()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .addTag(TAG)
            .build()
        workManager().enqueueUniqueWork(work, ExistingWorkPolicy.REPLACE, request)
        return id
    }

    override suspend fun cancel(reminderId: Ulid) {
        withContext(dispatchers.io) { stars.deleteReminder(reminderId) }
        workManager().cancelUniqueWork("$WORK_PREFIX$reminderId")
    }

    companion object {
        const val WORK_PREFIX = "aether.chat.reminder."
        const val TAG = "aether.chat.reminder"
    }
}

/** Posts every due reminder as a notification that deep-links to the bubble. */
@HiltWorker
class MessageReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val stars: StarDao,
    private val messages: MessageDao,
    private val clock: Clock,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val now = Instant.ofEpochMilli(clock.nowMillis())
        stars.dueReminders(now).forEach { reminder ->
            if (stars.markReminderFired(reminder.id, now) == 0) return@forEach
            val message = messages.get(reminder.messageId) ?: return@forEach
            val text = preview(message.type, MessageText.of(message.type, message.body))
            ReminderNotifications.post(applicationContext, reminder.id, message.chatId, message.id, text)
        }
        return Result.success()
    }

    private fun preview(type: MessageType, body: String?): String = body?.take(PREVIEW_CHARS)
        ?: applicationContext.getString(if (type == MessageType.TEXT) R.string.chat_reminder_generic else R.string.chat_reminder_media)

    private companion object {
        const val PREVIEW_CHARS = 140
    }
}

/** Notification channel + builder for message reminders. */
object ReminderNotifications {
    const val CHANNEL_ID = "aether.message_reminders"

    fun post(context: Context, reminderId: Ulid, chatId: Ulid, messageId: Ulid, text: String) {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            SafeLogger.i(TAG) { "notification permission missing; reminder not shown" }
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, ChatDeepLinks.chat(chatId, messageId)).setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            context,
            reminderId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_chat_reminder)
            .setContentTitle(context.getString(R.string.chat_reminder_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        NotificationManagerCompat.from(context).notify(reminderId.toString(), NOTIFICATION_ID, notification)
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.chat_reminder_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        channel.description = context.getString(R.string.chat_reminder_channel_description)
        manager.createNotificationChannel(channel)
    }

    private const val TAG = "Reminders"
    private const val NOTIFICATION_ID = 0x5EED
}
