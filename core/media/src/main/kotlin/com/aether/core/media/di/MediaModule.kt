package com.aether.core.media.di

import com.aether.core.media.transcription.Transcriber
import com.aether.core.media.transcription.VoskTranscriber
import com.aether.core.media.transfer.download.ChunkFetcher
import com.aether.core.media.transfer.download.EncryptedMediaResolver
import com.aether.core.media.transfer.download.RangeChunkFetcher
import com.aether.core.media.transfer.download.RoomEncryptedMediaResolver
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * `:core:media` bindings. The application graph must additionally provide `MediaTransferApi` and
 * `MediaNetworkProfileSource` (both bound in `:app`), plus `AetherDispatchers` / `Clock`.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class MediaModule {
    @Binds
    abstract fun bindChunkFetcher(impl: RangeChunkFetcher): ChunkFetcher

    @Binds
    abstract fun bindEncryptedMediaResolver(impl: RoomEncryptedMediaResolver): EncryptedMediaResolver

    @Binds
    abstract fun bindTranscriber(impl: VoskTranscriber): Transcriber
}
