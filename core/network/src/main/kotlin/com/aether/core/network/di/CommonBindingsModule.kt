package com.aether.core.network.di

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.dispatchers.DefaultAetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.common.time.SystemClock
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Bindings for the `:core:common` primitives. `:core:common` is a plain JVM module without Hilt, so the first
 * Hilt-enabled module on every app's classpath that needs them (`:core:network`) declares them once.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class CommonBindingsModule {
    @Binds
    abstract fun bindDispatchers(impl: DefaultAetherDispatchers): AetherDispatchers

    @Binds
    abstract fun bindClock(impl: SystemClock): Clock
}
