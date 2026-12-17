package com.aether.app.di

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.dispatchers.DefaultAetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.common.time.SystemClock
import com.aether.core.crypto.keystore.DatabasePassphraseProvider
import com.aether.core.database.security.DatabaseKeyProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking

/** Process-lifetime scope for fire-and-forget work that must outlive any screen (sync, warm-up). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
abstract class AppBindingsModule {
    @Binds
    abstract fun bindDispatchers(impl: DefaultAetherDispatchers): AetherDispatchers

    @Binds
    abstract fun bindClock(impl: SystemClock): Clock

    companion object {
        @Provides
        @Singleton
        @ApplicationScope
        fun provideApplicationScope(dispatchers: AetherDispatchers): CoroutineScope =
            CoroutineScope(SupervisorJob() + dispatchers.default)

        /**
         * Bridges the Keystore-wrapped SQLCipher passphrase (:core:crypto) to the database layer.
         * Room invokes [DatabaseKeyProvider.loadKey] lazily on its own background executor (never Main),
         * so blocking on the suspend provider here is safe and happens exactly once per process.
         */
        @Provides
        @Singleton
        fun provideDatabaseKeyProvider(passphrase: DatabasePassphraseProvider): DatabaseKeyProvider =
            DatabaseKeyProvider { runBlocking { passphrase.passphrase() } }
    }
}
