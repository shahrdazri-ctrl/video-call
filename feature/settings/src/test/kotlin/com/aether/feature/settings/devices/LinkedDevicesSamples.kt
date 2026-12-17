package com.aether.feature.settings.devices

import com.aether.core.database.model.DevicePlatform
import java.time.Instant
import kotlinx.collections.immutable.persistentListOf

/** Deterministic Linked Devices state for Compose tests and goldens (test source set only). */
object LinkedDevicesSamples {
    private val now = Instant.parse("2026-12-17T15:00:00Z").toEpochMilli()

    val primary = LinkedDevicesUiState(
        devices = persistentListOf(
            LinkedDeviceUi(1, "Pixel 9 Pro", DevicePlatform.ANDROID, true, now - 90 * DAY, now, null),
            LinkedDeviceUi(2, "Galaxy Tab S10", DevicePlatform.ANDROID, false, now - 12 * DAY, now - 25 * 60_000L, "Lisbon"),
            LinkedDeviceUi(3, null, DevicePlatform.DESKTOP, false, now - 3 * DAY, now - 9 * DAY, null),
        ),
        isPrimary = true,
        nowMillis = now,
    )

    val companion = primary.copy(
        isPrimary = false,
        devices = persistentListOf(primary.devices[1].copy(isCurrent = true), primary.devices[0].copy(isCurrent = false)),
    )

    private const val DAY = 86_400_000L
}
