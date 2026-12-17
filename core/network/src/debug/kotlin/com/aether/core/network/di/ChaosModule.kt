package com.aether.core.network.di

import com.aether.core.network.chaos.ChaosConnectorDecorator
import com.aether.core.network.chaos.ChaosController
import com.aether.core.network.chaos.ChaosNetworkInterceptor
import com.aether.core.network.transport.FrameConnectorDecorator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton
import okhttp3.Interceptor

/** Debug builds only: the chaos simulator is wired in but idle until [ChaosController.enable] is called. */
@Module
@InstallIn(SingletonComponent::class)
object ChaosModule {
    @Provides
    @Singleton
    fun provideChaosController(): ChaosController = ChaosController()

    @Provides
    @IntoSet
    @NetworkInterceptors
    fun provideChaosInterceptor(controller: ChaosController): Interceptor = ChaosNetworkInterceptor { controller.network }

    @Provides
    fun provideChaosDecorator(controller: ChaosController): FrameConnectorDecorator = ChaosConnectorDecorator { controller.network }
}
