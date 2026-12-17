package com.aether.core.common.dispatchers

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Injectable dispatcher set. Law 6: disk I/O, decoding and crypto never run on [main].
 * Tests substitute a [kotlinx.coroutines.test.TestDispatcher] for every lane.
 */
interface AetherDispatchers {
    val main: CoroutineDispatcher
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher

    /** Single-threaded lane for crypto state machines that must never interleave (ratchets, outbox). */
    val serial: CoroutineDispatcher
}

@Singleton
class DefaultAetherDispatchers @Inject constructor() : AetherDispatchers {
    override val main: CoroutineDispatcher = Dispatchers.Main
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val default: CoroutineDispatcher = Dispatchers.Default
    override val serial: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
}

/** All lanes backed by one dispatcher — used by tests and benchmarks. */
class SingleAetherDispatchers(dispatcher: CoroutineDispatcher) : AetherDispatchers {
    override val main = dispatcher
    override val io = dispatcher
    override val default = dispatcher
    override val serial = dispatcher
}
