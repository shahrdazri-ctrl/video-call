package com.aether.core.sync.di

import android.content.Context
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.network.codec.WireFrameCodec
import com.aether.core.network.nqe.ConnectivityMonitor
import com.aether.core.network.relay.AuthTokenProvider
import com.aether.core.network.relay.RelayClient
import com.aether.core.network.transport.AetherTransportSocket
import com.aether.core.sync.engine.SyncEngine
import com.aether.core.sync.push.AndroidWakeLock
import com.aether.core.sync.push.FcmPushProvider
import com.aether.core.sync.push.MessageNotifier
import com.aether.core.sync.push.NotificationDispatcher
import com.aether.core.sync.push.PendingEnvelopeFetcher
import com.aether.core.sync.push.PushEndpointRegistry
import com.aether.core.sync.push.PushManager
import com.aether.core.sync.push.PushTokens
import com.aether.core.sync.push.PushWakeHandler
import com.aether.core.sync.push.UnifiedPushProvider
import com.aether.core.sync.push.WakeLockHolder
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Push wiring. Requires `PushEndpointRegistry` (account feature) and `MessageNotifier` (notifications feature).
 * Call `PushManager.start(scope)` and `NotificationDispatcher.start(scope)` at app start.
 */
@Module
@InstallIn(SingletonComponent::class)
object PushModule {
    @Provides
    @Singleton
    fun providePushTokens(): PushTokens = PushTokens()

    @Provides
    @Singleton
    fun providePushManager(@ApplicationContext context: Context, tokens: PushTokens, registry: PushEndpointRegistry): PushManager =
        PushManager(listOf(FcmPushProvider(context), UnifiedPushProvider(context)), tokens, registry)

    @Provides
    @Singleton
    fun provideWakeLock(@ApplicationContext context: Context): WakeLockHolder = AndroidWakeLock(context)

    @Provides
    fun provideFetcher(
        socket: AetherTransportSocket,
        tokens: AuthTokenProvider,
        connectivity: ConnectivityMonitor,
        codec: WireFrameCodec,
        engine: SyncEngine,
        clock: Clock,
    ): PendingEnvelopeFetcher = PendingEnvelopeFetcher(
        connect = { socket.connect(tokens.token(forceRefresh = false), connectivity.link.value.networkId) },
        codec = codec,
        engine = engine,
        clock = clock,
    )

    @Provides
    @Singleton
    fun providePushWakeHandler(
        relay: RelayClient,
        fetcher: PendingEnvelopeFetcher,
        wakeLock: WakeLockHolder,
        dispatchers: AetherDispatchers,
    ): PushWakeHandler = PushWakeHandler({ relay.session.value?.isOpen == true }, fetcher, wakeLock, dispatchers)

    @Provides
    @Singleton
    fun provideNotificationDispatcher(engine: SyncEngine, notifier: MessageNotifier): NotificationDispatcher =
        NotificationDispatcher(engine, notifier)
}
