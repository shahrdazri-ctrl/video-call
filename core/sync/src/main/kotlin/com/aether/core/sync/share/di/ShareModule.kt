package com.aether.core.sync.share.di

import android.content.Context
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.dao.MessageDao
import com.aether.core.database.dao.UserDao
import com.aether.core.sync.chat.ChatAddressing
import com.aether.core.sync.chat.MessageRepository
import com.aether.core.sync.export.ChatExporter
import com.aether.core.sync.groups.ContentInterceptor
import com.aether.core.sync.groups.SelfUserId
import com.aether.core.sync.outbox.OutboxProcessor
import com.aether.core.sync.share.AndroidDeviceContactReader
import com.aether.core.sync.share.CalendarRepository
import com.aether.core.sync.share.CalendarRsvpInterceptor
import com.aether.core.sync.share.DeviceContactReader
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton

/** Phase 116/118 bindings: calendar invites/RSVPs, the device contact picker reader and chat export. */
@Module
@InstallIn(SingletonComponent::class)
object ShareModule {
    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideCalendarRepository(
        messages: MessageRepository,
        chats: ChatDao,
        meta: DbMetaDao,
        outbox: OutboxProcessor,
        addressing: ChatAddressing,
        self: SelfUserId,
        clock: Clock,
    ): CalendarRepository = CalendarRepository(messages, chats, meta, outbox, addressing, self, clock)

    @Provides
    @IntoSet
    fun provideCalendarRsvpInterceptor(repository: CalendarRepository): ContentInterceptor = CalendarRsvpInterceptor(repository)

    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideChatExporter(
        @ApplicationContext context: Context,
        chats: ChatDao,
        messages: MessageDao,
        users: UserDao,
        clock: Clock,
        dispatchers: AetherDispatchers,
    ): ChatExporter = ChatExporter(chats, messages, users, { context.contentResolver }, clock, dispatchers)

    @Provides
    @Singleton
    fun provideDeviceContactReader(@ApplicationContext context: Context, dispatchers: AetherDispatchers): DeviceContactReader =
        AndroidDeviceContactReader(context, dispatchers)
}
