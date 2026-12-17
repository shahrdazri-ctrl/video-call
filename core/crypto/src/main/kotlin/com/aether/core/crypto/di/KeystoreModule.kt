package com.aether.core.crypto.di

import android.content.Context
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.crypto.keystore.DatabasePassphraseProvider
import com.aether.core.crypto.keystore.EncryptedFileBlobStore
import com.aether.core.crypto.keystore.HardwareKeyManager
import com.aether.core.crypto.keystore.MasterKeySpec
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.keystore.WrappedDatabasePassphraseProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.security.SecureRandom
import javax.inject.Qualifier
import javax.inject.Singleton

/** The hardware-sealed blob store holding all crypto state (no-backup directory: never in cloud/adb backups). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CryptoStorage

@Module
@InstallIn(SingletonComponent::class)
object KeystoreModule {
    @Provides
    @Singleton
    fun provideSecureRandom(): SecureRandom = SecureRandom()

    @Provides
    @Singleton
    @CryptoStorage
    fun provideCryptoBlobStore(
        @ApplicationContext context: Context,
        keyManager: HardwareKeyManager,
        dispatchers: AetherDispatchers,
    ): SecureBlobStore = EncryptedFileBlobStore(
        directory = File(context.noBackupFilesDir, "aether_crypto"),
        wrapper = keyManager.wrapper(MasterKeySpec.STORAGE),
        dispatchers = dispatchers,
    )

    @Provides
    @Singleton
    fun provideDatabasePassphraseProvider(
        @CryptoStorage store: SecureBlobStore,
        random: SecureRandom,
    ): DatabasePassphraseProvider = WrappedDatabasePassphraseProvider(store, random)
}
