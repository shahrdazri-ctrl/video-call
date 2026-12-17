package com.aether.core.webrtc.di

import com.aether.core.webrtc.engine.AudioProcessingConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object WebRtcEngineModule {
    @Provides
    @Singleton
    fun audioProcessingConfig(): AudioProcessingConfig = AudioProcessingConfig()
}
