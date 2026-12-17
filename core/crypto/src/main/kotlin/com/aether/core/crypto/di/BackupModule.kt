package com.aether.core.crypto.di

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.crypto.backup.BackupBlobStore
import com.aether.core.crypto.backup.BackupEngine
import com.aether.core.crypto.backup.BackupRestorer
import com.aether.core.crypto.backup.BackupSnapshotSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.security.SecureRandom

/**
 * Backup wiring. [BackupBlobStore] comes from the network layer (chunked object storage) and
 * [BackupSnapshotSource] from the database layer (SQLCipher exporter).
 */
@Module
@InstallIn(SingletonComponent::class)
object BackupModule {
    @Provides
    fun provideBackupEngine(
        blobStore: BackupBlobStore,
        source: BackupSnapshotSource,
        clock: Clock,
        dispatchers: AetherDispatchers,
        random: SecureRandom,
    ): BackupEngine = BackupEngine(blobStore, source, clock, dispatchers, random = random)

    @Provides
    fun provideBackupRestorer(blobStore: BackupBlobStore, dispatchers: AetherDispatchers): BackupRestorer =
        BackupRestorer(blobStore, dispatchers)
}
