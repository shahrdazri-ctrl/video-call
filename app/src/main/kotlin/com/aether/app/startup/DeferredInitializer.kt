package com.aether.app.startup

import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.crossfade
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.database.AetherDatabase
import com.google.android.gms.net.CronetProviderInstaller
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.Path.Companion.toOkioPath

/**
 * Off-main-thread warm-up (Phase 019). Each step is lazy and idempotent:
 * - SQLCipher: loads the native library and opens the encrypted database (passphrase unwrapped from the
 *   Keystore on this background thread) so the first screen query does not pay that cost.
 * - Coil: registers a singleton loader factory; the loader itself is built on first image request.
 * - Cronet: installs/updates the Play Services Cronet provider asynchronously (OkHttp is used until ready).
 * - WorkManager: initialised on demand through [androidx.work.Configuration.Provider] in the Application.
 * - [AppRuntime]: network sensing now; relay/sync/calls once the account record says this device is registered.
 */
@Singleton
class DeferredInitializer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: Lazy<AetherDatabase>,
    private val dispatchers: AetherDispatchers,
    private val runtime: Lazy<AppRuntime>,
) {
    private val firstScreenReady = CompletableDeferred<Unit>()

    fun onFirstScreenDrawn() {
        firstScreenReady.complete(Unit)
    }

    fun start(scope: CoroutineScope) {
        installCoil()
        scope.launch(dispatchers.default) {
            StartupTrace.measureStep("runtime") { runtime.get().start(scope) }
        }
        scope.launch(dispatchers.io) {
            StartupTrace.measureStep("sqlcipher") { warmDatabase() }
        }
        scope.launch(dispatchers.io) {
            // Play Services loads a separate DEX. Avoid contending with first-screen class loading.
            // Headless starts have no activity to report readiness. OkHttp works throughout.
            withTimeoutOrNull(HEADLESS_TIMEOUT_MS) { firstScreenReady.await() }
            StartupTrace.measureStep("cronet") { installCronetProvider() }
        }
    }

    private fun warmDatabase() {
        runCatching { database.get().openHelper.writableDatabase }
            .onFailure { SafeLogger.e(StartupTrace.TAG, it) { "database warm-up failed" } }
    }

    private fun installCoil() {
        SingletonImageLoader.setSafe { ctx ->
            ImageLoader.Builder(ctx)
                .memoryCache {
                    val lowRam = ctx.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
                    val limit = if (lowRam) LOW_RAM_CACHE else NORMAL_CACHE
                    MemoryCache.Builder().maxSizeBytes(minOf(Runtime.getRuntime().maxMemory() / HEAP_DIVISOR, limit)).build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(ctx.cacheDir.resolve("coil").toOkioPath())
                        .maxSizeBytes(DISK_CACHE_BYTES)
                        .build()
                }
                .crossfade(true)
                .build()
        }
    }

    private fun installCronetProvider() {
        CronetProviderInstaller.installProvider(context).addOnFailureListener {
            SafeLogger.w(StartupTrace.TAG, it) { "Cronet provider unavailable; OkHttp transport stays active" }
        }
    }

    private companion object {
        const val HEADLESS_TIMEOUT_MS = 5_000L
        const val HEAP_DIVISOR = 8L
        const val LOW_RAM_CACHE = 8L * 1024 * 1024
        const val NORMAL_CACHE = 32L * 1024 * 1024
        const val DISK_CACHE_BYTES = 128L * 1024 * 1024
    }
}
