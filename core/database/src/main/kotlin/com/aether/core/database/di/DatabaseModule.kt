package com.aether.core.database.di

import android.content.Context
import com.aether.core.database.AetherDatabase
import com.aether.core.database.AetherDatabaseBuilder
import com.aether.core.database.DatabaseTransactionRunner
import com.aether.core.database.RoomTransactionRunner
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.dao.MessageSearchDao
import com.aether.core.database.security.DatabaseKeyProvider
import com.aether.core.database.security.SqlCipherOpenHelperFactory
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Provides the SQLCipher-encrypted [AetherDatabase] and its DAOs.
 *
 * Requires a [DatabaseKeyProvider] binding from the application graph (the Keystore-backed implementation in
 * `:core:crypto`, bound in `:app`). Building the database is cheap: no key is loaded and no file is opened
 * until the first query runs on Room's background executor.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context, keyProvider: DatabaseKeyProvider): AetherDatabase =
        AetherDatabaseBuilder.build(context, SqlCipherOpenHelperFactory(keyProvider))

    @Provides
    fun provideDbMetaDao(db: AetherDatabase): DbMetaDao = db.dbMetaDao()

    @Provides
    fun provideMessageSearchDao(db: AetherDatabase): MessageSearchDao = db.messageSearchDao()
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DatabaseBindingsModule {
    @Binds
    abstract fun bindTransactionRunner(impl: RoomTransactionRunner): DatabaseTransactionRunner
}
