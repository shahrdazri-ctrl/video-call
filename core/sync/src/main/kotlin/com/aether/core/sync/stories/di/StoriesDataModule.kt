package com.aether.core.sync.stories.di

import android.content.Context
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.Clock
import com.aether.core.database.DatabaseTransactionRunner
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.dao.StoryDao
import com.aether.core.database.dao.UserDao
import com.aether.core.network.nqe.NetworkQualityEstimator
import com.aether.core.sync.chat.ResolvedChatPrivacy
import com.aether.core.sync.groups.ContentInterceptor
import com.aether.core.sync.groups.SelfUserId
import com.aether.core.sync.outbox.OutboxProcessor
import com.aether.core.sync.stories.StoryAudienceResolver
import com.aether.core.sync.stories.StoryDistributions
import com.aether.core.sync.stories.StoryFiles
import com.aether.core.sync.stories.StoryInterceptor
import com.aether.core.sync.stories.StoryMediaTransfer
import com.aether.core.sync.stories.StoryPrefetcher
import com.aether.core.sync.stories.StoryRepository
import com.aether.core.sync.stories.StoryRuntime
import com.aether.core.sync.stories.StoryViewPrivacy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.io.File
import javax.inject.Singleton

/**
 * Phase 161 data layer of stories. [StoryMediaTransfer] is bound by `:feature:stories` (it adapts `:core:media`);
 * the Sender-Key policy that knows our story distributions is composed in `GroupsDataModule`.
 */
@Module
@InstallIn(SingletonComponent::class)
object StoriesDataModule {
    @Provides
    @Singleton
    fun provideStoryDistributions(meta: DbMetaDao, ulids: UlidGenerator, clock: Clock): StoryDistributions =
        StoryDistributions(meta, ulids, clock)

    @Provides
    fun provideStoryViewPrivacy(privacy: ResolvedChatPrivacy): StoryViewPrivacy = StoryViewPrivacy(privacy::allowsReadReceiptTo)

    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideStoryRepository(
        @ApplicationContext context: Context,
        transaction: DatabaseTransactionRunner,
        stories: StoryDao,
        users: UserDao,
        outbox: OutboxProcessor,
        distributions: StoryDistributions,
        transfer: StoryMediaTransfer,
        privacy: StoryViewPrivacy,
        ulids: UlidGenerator,
        clock: Clock,
        self: SelfUserId,
        dispatchers: AetherDispatchers,
    ): StoryRepository = StoryRepository(
        transaction = transaction,
        stories = stories,
        users = users,
        outbox = outbox,
        distributions = distributions,
        audiences = StoryAudienceResolver(users, stories),
        transfer = transfer,
        privacy = privacy,
        files = StoryFiles(File(context.filesDir, "stories")),
        ulids = ulids,
        clock = clock,
        self = self,
        dispatchers = dispatchers,
    )

    @Provides
    @Singleton
    fun provideStoryPrefetcher(repository: StoryRepository, estimator: NetworkQualityEstimator): StoryPrefetcher =
        StoryPrefetcher(repository, estimator.profile)

    @Provides
    @Singleton
    fun provideStoryRuntime(repository: StoryRepository, prefetcher: StoryPrefetcher, clock: Clock): StoryRuntime =
        StoryRuntime(repository, prefetcher, clock)

    @Provides
    @IntoSet
    fun provideStoryInterceptor(repository: StoryRepository): ContentInterceptor = StoryInterceptor(repository)
}
