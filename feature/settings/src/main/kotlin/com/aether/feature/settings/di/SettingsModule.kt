package com.aether.feature.settings.di

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.crypto.di.CryptoStorage
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.feature.settings.security.PasskeyCreator
import com.aether.feature.settings.security.TwoStepPinManager
import com.aether.feature.settings.security.TwoStepVerificationGateway
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.security.SecureRandom
import javax.inject.Singleton

/**
 * Settings-owned singletons. Interfaces implemented outside this module (network/server gateways) are bound in
 * `:app`: [TwoStepVerificationGateway] and [com.aether.feature.settings.security.PasskeyGateway].
 */
@Module
@InstallIn(SingletonComponent::class)
object SettingsModule {
    @Provides
    @Singleton
    fun provideTwoStepPinManager(
        @CryptoStorage store: SecureBlobStore,
        gateway: TwoStepVerificationGateway,
        clock: Clock,
        dispatchers: AetherDispatchers,
        random: SecureRandom,
    ): TwoStepPinManager = TwoStepPinManager(store, gateway, clock, dispatchers, random = random)

    @Provides
    fun providePasskeyCreator(): PasskeyCreator = PasskeyCreator()
}
