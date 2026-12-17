package com.aether.core.network.device

import com.aether.core.network.nqe.ConnectivityMonitor
import com.aether.core.network.nqe.MediaPolicy
import com.aether.core.network.nqe.NetworkPolicy
import com.aether.core.network.nqe.NetworkProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Phase 074 — what the device itself (not the link) allows: system Data Saver and low-RAM hardware.
 * Consumed by image loading ([maxDecodeDimensionPx]), the ambient mesh background ([ambientAnimations]) and the
 * media manager ([media], which already folds in the step-down).
 */
data class DeviceConstraints(
    /** Data Saver is on, Aether is not exempt, and the current default network is metered. */
    val dataSaverActive: Boolean,
    val lowRamDevice: Boolean,
    /** Longest edge, in pixels, any bitmap may be decoded to. */
    val maxDecodeDimensionPx: Int,
    /** Animated mesh/ambient backgrounds and decorative motion may run. */
    val ambientAnimations: Boolean,
    /** Auto-download rules after the step-down; use instead of the raw profile policy. */
    val media: MediaPolicy,
) {
    companion object {
        const val FULL_DECODE_PX = 4096
        const val DATA_SAVER_DECODE_PX = 2048
        const val LOW_RAM_DECODE_PX = 1280
        const val LOW_RAM_DATA_SAVER_DECODE_PX = 1080

        fun evaluate(profile: NetworkProfile, metered: Boolean, dataSaver: DataSaverState, lowRam: Boolean): DeviceConstraints {
            val saving = dataSaver == DataSaverState.ENABLED && metered
            return DeviceConstraints(
                dataSaverActive = saving,
                lowRamDevice = lowRam,
                maxDecodeDimensionPx = when {
                    lowRam && saving -> LOW_RAM_DATA_SAVER_DECODE_PX
                    lowRam -> LOW_RAM_DECODE_PX
                    saving -> DATA_SAVER_DECODE_PX
                    else -> FULL_DECODE_PX
                },
                ambientAnimations = !lowRam && !saving,
                media = stepDown(NetworkPolicy.of(profile).media, profile, saving, lowRam),
            )
        }

        /**
         * Data Saver drops auto-downloads one profile tier (Wi-Fi → 4G → 3G → 2G limits) and stops background
         * backup and story preloading; low-RAM devices never fetch HD renditions or preload stories.
         */
        internal fun stepDown(base: MediaPolicy, profile: NetworkProfile, saving: Boolean, lowRam: Boolean): MediaPolicy {
            var policy = base
            if (saving) {
                val lower = lowerTier(profile)
                policy = policy.copy(
                    autoDownloadMaxBytes = NetworkPolicy.of(lower).media.autoDownloadMaxBytes,
                    microPreviewFirst = true,
                    hdMedia = false,
                    preloadStories = false,
                    backgroundBackup = false,
                )
            }
            if (lowRam) policy = policy.copy(hdMedia = false, preloadStories = false)
            return policy
        }

        private fun lowerTier(profile: NetworkProfile): NetworkProfile = when (profile) {
            NetworkProfile.UNLIMITED_WIFI -> NetworkProfile.STANDARD_4G
            NetworkProfile.STANDARD_4G -> NetworkProfile.CONSTRAINED_3G
            NetworkProfile.CONSTRAINED_3G, NetworkProfile.SURVIVAL_2G -> NetworkProfile.SURVIVAL_2G
            NetworkProfile.OFFLINE -> NetworkProfile.OFFLINE
        }
    }
}

/** Live [DeviceConstraints] from the estimated profile, the default network's metering and the system signals. */
class DeviceConstraintsMonitor(
    private val source: SystemConstraintsSource,
    private val profile: StateFlow<NetworkProfile>,
    private val connectivity: ConnectivityMonitor,
) {
    private fun current() = DeviceConstraints.evaluate(
        profile.value,
        metered = !connectivity.link.value.notMetered,
        dataSaver = source.dataSaver.value,
        lowRam = source.lowRamDevice,
    )

    /** Starts the system listeners and returns the hot constraints flow bound to [scope]. */
    fun constraints(scope: CoroutineScope): StateFlow<DeviceConstraints> {
        source.start()
        return combine(profile, connectivity.link.map { !it.notMetered }.distinctUntilChanged(), source.dataSaver) { p, metered, saver ->
            DeviceConstraints.evaluate(p, metered, saver, source.lowRamDevice)
        }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, current())
    }
}
