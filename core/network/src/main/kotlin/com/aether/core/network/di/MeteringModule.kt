package com.aether.core.network.di

import com.aether.core.network.codec.WireStatsListener
import com.aether.core.network.metering.BandwidthMeter
import com.aether.core.network.metering.OkHttpWireMeterInterceptor
import com.aether.core.network.nqe.ConnectivityMonitor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton
import okhttp3.Interceptor

/** Phase 075 — one process-wide [BandwidthMeter] fed by the relay codec, OkHttp and Cronet. */
@Module
@InstallIn(SingletonComponent::class)
object MeteringModule {
    @Provides
    @Singleton
    fun provideBandwidthMeter(connectivity: ConnectivityMonitor): BandwidthMeter =
        BandwidthMeter { BandwidthMeter.linkOf(connectivity.link.value) }

    @Provides
    fun provideRelayWireStats(meter: BandwidthMeter): WireStatsListener = meter.socketListener()

    @Provides
    @IntoSet
    @NetworkInterceptors
    fun provideWireMeterInterceptor(meter: BandwidthMeter): Interceptor = OkHttpWireMeterInterceptor(meter)
}
