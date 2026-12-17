package com.aether.core.webrtc.di

import com.aether.core.webrtc.audio.AudioRouting
import com.aether.core.webrtc.audio.AudioSwitchRouting
import com.aether.core.webrtc.media.WebRtcPeerSessionFactory
import com.aether.core.webrtc.notification.CallActionHandler
import com.aether.core.webrtc.session.AndroidCallSystemIntegration
import com.aether.core.webrtc.session.CallLifecycleListener
import com.aether.core.webrtc.session.CallManager
import com.aether.core.webrtc.session.CallSystemIntegration
import com.aether.core.webrtc.session.PeerSessionFactory
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

/**
 * 1:1 call bindings. `:app` must bind: [com.aether.core.webrtc.signaling.CallSignalingTransport],
 * [com.aether.core.webrtc.net.CallNetworkSignals], [com.aether.core.webrtc.e2ee.CallKeyDistributor],
 * [com.aether.core.webrtc.session.LocalCallIdentity], [com.aether.core.webrtc.session.CallPeerResolver] and
 * [com.aether.core.webrtc.notification.CallActivityContract].
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class CallSessionModule {
    @Binds
    abstract fun peerSessionFactory(impl: WebRtcPeerSessionFactory): PeerSessionFactory

    @Binds
    abstract fun audioRouting(impl: AudioSwitchRouting): AudioRouting

    @Binds
    abstract fun callSystemIntegration(impl: AndroidCallSystemIntegration): CallSystemIntegration

    @Binds
    abstract fun callActionHandler(impl: CallManager): CallActionHandler

    @Multibinds
    abstract fun callLifecycleListeners(): Set<CallLifecycleListener>
}
