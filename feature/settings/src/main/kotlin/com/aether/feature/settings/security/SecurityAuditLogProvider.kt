package com.aether.feature.settings.security

import com.aether.core.common.time.Clock
import com.aether.core.crypto.di.CryptoStorage
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.transparency.TamperEvidentAuditLog
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Opens the process-wide [TamperEvidentAuditLog] in the hardware-sealed crypto store exactly once. Writers elsewhere
 * (identity-key changes, device linking) must obtain the log from this provider so the hash chain has one owner.
 */
@Singleton
class SecurityAuditLogProvider @Inject constructor(
    @CryptoStorage private val blobs: SecureBlobStore,
    private val clock: Clock,
) {
    private val mutex = Mutex()
    private var log: TamperEvidentAuditLog? = null

    suspend fun get(): TamperEvidentAuditLog = mutex.withLock {
        log ?: TamperEvidentAuditLog.open(blobs, clock).also { log = it }
    }
}
