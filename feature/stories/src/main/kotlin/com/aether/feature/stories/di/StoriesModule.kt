package com.aether.feature.stories.di

import com.aether.core.sync.stories.StoryMediaTransfer
import com.aether.feature.stories.creator.DefaultStoryStudio
import com.aether.feature.stories.creator.StoryStudio
import com.aether.feature.stories.data.MediaStoryTransfer
import com.aether.feature.stories.viewer.ChatStoryReplySender
import com.aether.feature.stories.viewer.StoryReplySender
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Binds the story data layer's media seam to `:core:media` and story replies to the chat send path. */
@Module
@InstallIn(SingletonComponent::class)
abstract class StoriesModule {
    @Binds
    abstract fun mediaTransfer(impl: MediaStoryTransfer): StoryMediaTransfer

    @Binds
    abstract fun replies(impl: ChatStoryReplySender): StoryReplySender

    @Binds
    abstract fun studio(impl: DefaultStoryStudio): StoryStudio
}
