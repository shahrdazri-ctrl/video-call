package com.aether.core.crypto.testing

import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.identity.LocalKeyBootstrapper
import com.aether.core.crypto.identity.PersistentIdentityStore
import com.aether.core.crypto.identity.PersistentPreKeyStore
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.pqxdh.PreKeyBundle
import com.aether.core.crypto.pqxdh.PreKeyBundleFactory
import com.aether.core.crypto.session.PersistentSessionStore
import com.aether.core.crypto.session.SessionManager
import kotlinx.coroutines.runBlocking

/** A fully wired protocol participant backed by in-memory sealed stores (shared by the crypto test suites). */
class TestParty(
    val name: String,
    val deviceId: Int = 1,
    val clock: FakeClock = FakeClock(),
    oneTimeCount: Int = 10,
    linkedIdentity: IdentityKeyPair? = null,
) {
    val address = ProtocolAddress(name, deviceId)
    val blobs = InMemorySecureBlobStore()
    val identityStore = PersistentIdentityStore(blobs, clock)
    val preKeyStore = PersistentPreKeyStore(blobs)
    val sessionStore = PersistentSessionStore(blobs)
    val sessions = SessionManager(identityStore, preKeyStore, sessionStore, clock)
    val bootstrapper = LocalKeyBootstrapper(identityStore, preKeyStore, clock)

    init {
        runBlocking {
            linkedIdentity?.let { identityStore.importLocalIdentity(it, 1000 + deviceId) }
            bootstrapper.bootstrap(oneTimeCount)
        }
    }

    val identity get() = runBlocking { identityStore.getIdentityKeyPair() }

    suspend fun bundle(exclude: Set<Int> = emptySet()): PreKeyBundle =
        PreKeyBundleFactory(identityStore, preKeyStore).create(deviceId, exclude)

    /** Establishes a session from this party to [other] using [other]'s published bundle. */
    suspend fun startSessionWith(other: TestParty) = sessions.processPreKeyBundle(other.address, other.bundle())
}
