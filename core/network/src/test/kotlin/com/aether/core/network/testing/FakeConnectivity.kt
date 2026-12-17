package com.aether.core.network.testing

import com.aether.core.network.heartbeat.DozeState
import com.aether.core.network.nqe.ConnectivityMonitor
import com.aether.core.network.nqe.LinkEvent
import com.aether.core.network.nqe.LinkSnapshot
import com.aether.core.network.nqe.LinkTransport
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class FakeConnectivity(initial: LinkSnapshot = wifi(1)) : ConnectivityMonitor {
    override val link = MutableStateFlow(initial)
    override val events = MutableSharedFlow<LinkEvent>(extraBufferCapacity = 16)

    override fun start() = Unit

    override fun stop() = Unit

    fun switchTo(snapshot: LinkSnapshot) {
        val old = link.value
        if (old.networkId != snapshot.networkId && old.available) events.tryEmit(LinkEvent.Lost(old.networkId))
        link.value = snapshot
        if (snapshot.available) events.tryEmit(LinkEvent.Available(snapshot.networkId))
    }

    /** The default network moves to [snapshot] while the old one stays up (e.g. Wi-Fi joins while on cellular). */
    fun handover(snapshot: LinkSnapshot) {
        link.value = snapshot
        events.tryEmit(LinkEvent.Available(snapshot.networkId))
    }

    companion object {
        fun wifi(id: Long) = LinkSnapshot(id, true, true, true, LinkTransport.WIFI, 50_000, 20_000)

        fun cellular(id: Long, kbps: Int = 2_000) = LinkSnapshot(id, true, true, false, LinkTransport.CELLULAR, kbps, kbps / 4)
    }
}

class FakeDoze(dozing: Boolean = false) : DozeState {
    override val dozing: StateFlow<Boolean> = MutableStateFlow(dozing)
}
