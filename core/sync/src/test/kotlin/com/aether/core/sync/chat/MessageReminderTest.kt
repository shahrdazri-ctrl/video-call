package com.aether.core.sync.chat

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.aether.core.database.entity.ChatEntity
import com.aether.core.sync.testing.ChatHarness
import java.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Phase 097 — "Remind me about this message": a WorkManager trigger whose notification deep-links to the bubble. */
@RunWith(RobolectricTestRunner::class)
class MessageReminderTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val h = ChatHarness()
    private lateinit var workManager: WorkManager
    private lateinit var reminders: WorkManagerReminderRepository
    private lateinit var chat: ChatEntity

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        workManager = WorkManager.getInstance(context)
        reminders = WorkManagerReminderRepository(h.db.starDao(), { workManager }, h.hlc, h.clock, h.dispatchers)
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() = h.close()

    @Test
    fun reminderIsStoredArmedAndPostsADeepLinkNotificationWhenDue(): Unit = runBlocking {
        chat = h.fx.seedChat(h.db)
        val messageId = h.messages.send(chat.id, OutgoingContent.Text("call the bank")).messageId
        val reminderId = reminders.remind(messageId, h.fx.now().plus(Duration.ofHours(1)))
        assertEquals(listOf(reminderId), reminders.observePending().first().map { it.id })
        val work = workManager.getWorkInfosForUniqueWork(WorkManagerReminderRepository.WORK_PREFIX + reminderId).get().single()
        assertTrue(work.tags.contains(WorkManagerReminderRepository.TAG))

        h.clock.advanceBy(Duration.ofHours(1).toMillis())
        val worker = TestListenableWorkerBuilder<MessageReminderWorker>(context)
            .setWorkerFactory(
                object : WorkerFactory() {
                    override fun createWorker(appContext: Context, workerClassName: String, params: WorkerParameters): ListenableWorker =
                        MessageReminderWorker(appContext, params, h.db.starDao(), h.db.messageDao(), h.clock)
                },
            )
            .build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())

        assertTrue(reminders.observePending().first().isEmpty())
        val posted = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.single()
        val intent = shadowOf(posted.contentIntent).savedIntent
        assertEquals(ChatDeepLinks.chat(chat.id, messageId), intent.data)
        assertEquals("call the bank", posted.extras.getString(android.app.Notification.EXTRA_TEXT))
    }

    @Test
    fun cancelledReminderNeverFires(): Unit = runBlocking {
        chat = h.fx.seedChat(h.db)
        val messageId = h.messages.send(chat.id, OutgoingContent.Text("x")).messageId
        val id = reminders.remind(messageId, h.fx.now().plusSeconds(60))
        reminders.cancel(id)
        assertTrue(reminders.observePending().first().isEmpty())
    }
}
