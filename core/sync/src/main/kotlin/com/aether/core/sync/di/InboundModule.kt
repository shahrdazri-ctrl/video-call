package com.aether.core.sync.di

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.crypto.session.SessionManager
import com.aether.core.database.DatabaseTransactionRunner
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.dao.MessageDao
import com.aether.core.database.dao.SyncStateDao
import com.aether.core.database.dao.UserDao
import com.aether.core.network.codec.ZstdDictionaryCompressor
import com.aether.core.network.relay.RelayClient
import com.aether.core.network.scheduler.PriorityFrameScheduler
import com.aether.core.sync.engine.InboundSource
import com.aether.core.sync.engine.RelayInboundSource
import com.aether.core.sync.engine.SchedulerServerAckSink
import com.aether.core.sync.engine.ServerAckSink
import com.aether.core.sync.engine.SyncEngine
import com.aether.core.sync.inbound.ContentApplier
import com.aether.core.sync.inbound.InboundApplier
import com.aether.core.sync.inbound.InboundEnvelopeOpener
import com.aether.core.sync.inbound.SessionEnvelopeOpener
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Inbound pipeline wiring. Call `SyncEngine.start(scope)` from the app's process scope. */
@Module
@InstallIn(SingletonComponent::class)
object InboundModule {
    @Provides
    fun provideOpener(sessions: SessionManager, compressor: ZstdDictionaryCompressor): InboundEnvelopeOpener =
        SessionEnvelopeOpener(sessions, compressor)

    @Provides
    fun provideApplier(chats: ChatDao, users: UserDao, messages: MessageDao): InboundApplier = ContentApplier(chats, users, messages)

    @Provides
    fun provideInboundSource(relay: RelayClient): InboundSource = RelayInboundSource(relay)

    @Provides
    fun provideServerAckSink(scheduler: PriorityFrameScheduler): ServerAckSink = SchedulerServerAckSink(scheduler)

    @Provides
    @Singleton
    fun provideSyncEngine(
        source: InboundSource,
        opener: InboundEnvelopeOpener,
        applier: InboundApplier,
        syncState: SyncStateDao,
        transaction: DatabaseTransactionRunner,
        acks: ServerAckSink,
        clock: Clock,
        dispatchers: AetherDispatchers,
    ): SyncEngine = SyncEngine(source, opener, applier, syncState, transaction, acks, clock, dispatchers)
}
