package com.aether.core.network.di

import android.content.Context
import com.aether.core.network.codec.AssetZstdDictionarySource
import com.aether.core.network.codec.ZstdDictionaryCompressor
import com.aether.core.network.codec.ZstdDictionarySource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CodecModule {
    @Provides
    @Singleton
    fun provideDictionarySource(@ApplicationContext context: Context): ZstdDictionarySource =
        AssetZstdDictionarySource(context.assets)

    /** Construction is free; dictionaries are read from assets on first encode/decode (off the main thread). */
    @Provides
    @Singleton
    fun provideZstdDictionaryCompressor(source: ZstdDictionarySource): ZstdDictionaryCompressor =
        ZstdDictionaryCompressor(source)
}
