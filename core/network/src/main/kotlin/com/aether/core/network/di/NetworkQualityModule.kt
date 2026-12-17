package com.aether.core.network.di

import android.content.Context
import android.net.ConnectivityManager
import com.aether.core.common.time.Clock
import com.aether.core.network.nqe.AndroidConnectivityMonitor
import com.aether.core.network.nqe.ConnectivityMonitor
import com.aether.core.network.nqe.NetworkQualityEstimator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkQualityModule {
    @Provides
    @Singleton
    fun provideNetworkQualityEstimator(clock: Clock): NetworkQualityEstimator = NetworkQualityEstimator(clock)

    @Provides
    @Singleton
    fun provideConnectivityMonitor(@ApplicationContext context: Context, estimator: NetworkQualityEstimator): ConnectivityMonitor =
        AndroidConnectivityMonitor(context.getSystemService(ConnectivityManager::class.java), estimator)
}
