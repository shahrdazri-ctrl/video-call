package com.aether.core.media.testing

import com.aether.core.common.dispatchers.AetherDispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** Routes every lane to one dispatcher (defaults to Unconfined so tests run inline). */
class TestDispatchers(dispatcher: CoroutineDispatcher = Dispatchers.Unconfined) : AetherDispatchers {
    override val main: CoroutineDispatcher = dispatcher
    override val io: CoroutineDispatcher = dispatcher
    override val default: CoroutineDispatcher = dispatcher
    override val serial: CoroutineDispatcher = dispatcher
}
