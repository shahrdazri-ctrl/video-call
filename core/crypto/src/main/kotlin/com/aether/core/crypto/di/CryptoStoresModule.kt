package com.aether.core.crypto.di

import com.aether.core.common.time.Clock
import com.aether.core.crypto.group.PersistentSenderKeyStore
import com.aether.core.crypto.group.SenderKeyStore
import com.aether.core.crypto.identity.IdentityStore
import com.aether.core.crypto.identity.PersistentIdentityStore
import com.aether.core.crypto.identity.PersistentPreKeyStore
import com.aether.core.crypto.identity.PreKeyStore
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.prekey.PreKeyReplenisher
import com.aether.core.crypto.prekey.PreKeyServerApi
import com.aether.core.crypto.session.PersistentSessionStore
import com.aether.core.crypto.session.SessionManager
import com.aether.core.crypto.session.SessionStore
import com.aether.core.crypto.vault.VaultManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.security.SecureRandom
import javax.inject.Singleton

/** Default (hardware-sealed file) implementations of the crypto persistence interfaces. */
@Module
@InstallIn(SingletonComponent::class)
object CryptoStoresModule {
    @Provides
    @Singleton
    fun provideIdentityStore(@CryptoStorage blobs: SecureBlobStore, clock: Clock, random: SecureRandom): IdentityStore =
        PersistentIdentityStore(blobs, clock, random)

    @Provides
    @Singleton
    fun providePreKeyStore(@CryptoStorage blobs: SecureBlobStore, random: SecureRandom): PreKeyStore = PersistentPreKeyStore(blobs, random)

    @Provides
    @Singleton
    fun provideSessionStore(@CryptoStorage blobs: SecureBlobStore): SessionStore = PersistentSessionStore(blobs)

    @Provides
    @Singleton
    fun provideSessionManager(
        identityStore: IdentityStore,
        preKeyStore: PreKeyStore,
        sessionStore: SessionStore,
        clock: Clock,
        random: SecureRandom,
    ): SessionManager = SessionManager(identityStore, preKeyStore, sessionStore, clock, random)

    /** Requires a [PreKeyServerApi] binding from the network layer. */
    @Provides
    @Singleton
    fun providePreKeyReplenisher(
        identityStore: IdentityStore,
        preKeyStore: PreKeyStore,
        api: PreKeyServerApi,
        clock: Clock,
        random: SecureRandom,
    ): PreKeyReplenisher = PreKeyReplenisher(identityStore, preKeyStore, api, clock, random)

    @Provides
    @Singleton
    fun provideSenderKeyStore(@CryptoStorage blobs: SecureBlobStore): SenderKeyStore = PersistentSenderKeyStore(blobs)

    @Provides
    @Singleton
    fun provideVaultManager(@CryptoStorage blobs: SecureBlobStore, clock: Clock, random: SecureRandom): VaultManager =
        VaultManager(blobs, clock, random = random)
}
