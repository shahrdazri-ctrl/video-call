package com.aether.core.sync.location.di

import android.content.Context
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.dao.MessageDao
import com.aether.core.network.nqe.NetworkQualityEstimator
import com.aether.core.sync.chat.ChatAddressing
import com.aether.core.sync.chat.MessageRepository
import com.aether.core.sync.groups.ContentInterceptor
import com.aether.core.sync.groups.di.GroupsScope
import com.aether.core.sync.location.AndroidLocationSource
import com.aether.core.sync.location.LiveLocationInterceptor
import com.aether.core.sync.location.LiveLocationRepository
import com.aether.core.sync.location.LiveLocationService
import com.aether.core.sync.location.LocationSource
import com.aether.core.sync.location.MapThumbnails
import com.aether.core.sync.location.batteryLowSignal
import com.aether.core.sync.outbox.OutboxProcessor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/** Phase 115 bindings: platform location, offline map thumbnails and the live-location engine. */
@Module
@InstallIn(SingletonComponent::class)
object LocationModule {
    @Provides
    @Singleton
    fun provideLocationSource(@ApplicationContext context: Context): LocationSource = AndroidLocationSource(context)

    @Provides
    @Singleton
    fun provideMapThumbnails(@ApplicationContext context: Context, dispatchers: AetherDispatchers): MapThumbnails =
        MapThumbnails(File(context.filesDir, "map_thumbs"), dispatchers)

    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideLiveLocationRepository(
        @ApplicationContext context: Context,
        messages: MessageRepository,
        messageDao: MessageDao,
        meta: DbMetaDao,
        outbox: OutboxProcessor,
        addressing: ChatAddressing,
        thumbnails: MapThumbnails,
        source: LocationSource,
        estimator: NetworkQualityEstimator,
        clock: Clock,
        @GroupsScope scope: CoroutineScope,
    ): LiveLocationRepository = LiveLocationRepository(
        messages = messages,
        messageDao = messageDao,
        meta = meta,
        outbox = outbox,
        addressing = addressing,
        thumbnails = thumbnails,
        source = source,
        profile = estimator.profile,
        batteryLow = batteryLowSignal(context),
        keeper = LiveLocationService.keeper(context),
        clock = clock,
        scope = scope,
    )

    @Provides
    @IntoSet
    fun provideLiveLocationInterceptor(repository: LiveLocationRepository): ContentInterceptor = LiveLocationInterceptor(repository)
}
