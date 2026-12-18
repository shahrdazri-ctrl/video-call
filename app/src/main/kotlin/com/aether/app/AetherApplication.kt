package com.aether.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.aether.app.di.ApplicationScope
import com.aether.app.startup.DeferredInitializer
import com.aether.app.startup.StartupTrace
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope

@HiltAndroidApp
class AetherApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var deferredInitializer: DeferredInitializer

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    override fun attachBaseContext(base: android.content.Context) {
        java.util.Locale.setDefault(Persian)
        super.attachBaseContext(base.inPersian())
    }

    override fun onCreate() {
        StartupTrace.measureOnCreate {
            super.onCreate()
            deferredInitializer.start(applicationScope)
        }
    }

    /** WorkManager is initialised lazily on first use with the Hilt worker factory (default initializer removed). */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(if (BuildConfig.DEBUG) android.util.Log.INFO else android.util.Log.ERROR)
            .build()
}

internal val Persian = java.util.Locale.forLanguageTag("fa-IR")

/** Also localise resources on Android 8–12, where system per-app locales are unavailable. */
internal fun android.content.Context.inPersian(): android.content.Context =
    createConfigurationContext(android.content.res.Configuration().apply {
        setLocale(Persian)
        setLayoutDirection(Persian)
    })
