package com.aether.feature.stories.di

import com.aether.core.sync.stories.StoryMediaTransfer
import com.aether.feature.stories.data.MediaStoryTransfer
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Binds the story data layer's media seam to the `:core:media` implementation. */
@Module
@InstallIn(SingletonComponent::class)
abstract class StoriesModule {
    @Binds
    abstract fun mediaTransfer(impl: MediaStoryTransfer): StoryMediaTransfer
}
