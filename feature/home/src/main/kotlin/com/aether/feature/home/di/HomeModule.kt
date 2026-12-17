package com.aether.feature.home.di

import com.aether.core.sync.chat.PresenceRepository
import com.aether.feature.home.data.ChatActivitySource
import com.aether.feature.home.data.HomeRepository
import com.aether.feature.home.data.RoomHomeRepository
import com.aether.feature.home.vault.ManagedVaultGateway
import com.aether.feature.home.vault.VaultGateway
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class HomeModule {
    @Binds
    abstract fun bindHomeRepository(impl: RoomHomeRepository): HomeRepository

    @Binds
    abstract fun bindVaultGateway(impl: ManagedVaultGateway): VaultGateway
}

@Module
@InstallIn(SingletonComponent::class)
object HomeActivityModule {
    @Provides
    fun provideChatActivitySource(presence: PresenceRepository): ChatActivitySource = ChatActivitySource(presence::observeActivities)
}
