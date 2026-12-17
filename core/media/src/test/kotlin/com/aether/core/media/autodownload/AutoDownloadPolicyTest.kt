package com.aether.core.media.autodownload

import com.aether.core.database.model.AttachmentKind
import com.aether.core.media.network.MediaNetworkProfile
import com.aether.core.media.network.MediaNetworkState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoDownloadPolicyTest {
    private val matrix = AutoDownloadMatrix.DEFAULT
    private fun state(p: MediaNetworkProfile, roaming: Boolean = false) = MediaNetworkState(p, roaming)

    @Test
    fun `defaults follow the spec`() {
        assertTrue(matrix.enabled.getValue(AutoDownloadNetwork.ROAMING_2G).isEmpty())
        assertTrue(matrix.isEnabled(AutoDownloadNetwork.CELLULAR, AutoDownloadCategory.VOICE_NOTES))
        assertFalse(matrix.isEnabled(AutoDownloadNetwork.CELLULAR, AutoDownloadCategory.VIDEOS))
        assertTrue(AutoDownloadCategory.entries.all { matrix.isEnabled(AutoDownloadNetwork.WIFI, it) })
    }

    @Test
    fun `2G and roaming download nothing by default`() {
        AttachmentKind.entries.forEach {
            assertEquals(AutoDownloadDecision.NONE, AutoDownloadPolicy.decide(matrix, state(MediaNetworkProfile.SURVIVAL_2G), it, 10))
        }
        assertEquals(
            AutoDownloadDecision.NONE,
            AutoDownloadPolicy.decide(matrix, state(MediaNetworkProfile.STANDARD_4G, roaming = true), AttachmentKind.IMAGE, 50_000),
        )
    }

    @Test
    fun `3G fetches voice and micro images only`() {
        val s = state(MediaNetworkProfile.CONSTRAINED_3G)
        assertEquals(AutoDownloadDecision.FULL, AutoDownloadPolicy.decide(matrix, s, AttachmentKind.VOICE_NOTE, 60_000))
        assertEquals(AutoDownloadDecision.FULL, AutoDownloadPolicy.decide(matrix, s, AttachmentKind.IMAGE, 20_000))
        assertEquals(AutoDownloadDecision.MICRO_PREVIEW_ONLY, AutoDownloadPolicy.decide(matrix, s, AttachmentKind.IMAGE, 110_000))
        assertEquals(AutoDownloadDecision.NONE, AutoDownloadPolicy.decide(matrix, s, AttachmentKind.VIDEO, 1_000_000))
    }

    @Test
    fun `4G and Wi-Fi honour the matrix`() {
        val lte = state(MediaNetworkProfile.STANDARD_4G)
        assertEquals(AutoDownloadDecision.FULL, AutoDownloadPolicy.decide(matrix, lte, AttachmentKind.IMAGE, 110_000))
        assertEquals(AutoDownloadDecision.NONE, AutoDownloadPolicy.decide(matrix, lte, AttachmentKind.VIDEO, 2_000_000))
        val wifi = MediaNetworkState(MediaNetworkProfile.UNLIMITED_WIFI)
        assertEquals(AutoDownloadDecision.FULL, AutoDownloadPolicy.decide(matrix, wifi, AttachmentKind.VIDEO, 20_000_000))
        assertEquals(AutoDownloadDecision.NONE, AutoDownloadPolicy.decide(matrix, wifi, AttachmentKind.DOCUMENT, 500_000_000))
        val offline = state(MediaNetworkProfile.OFFLINE)
        assertEquals(AutoDownloadDecision.NONE, AutoDownloadPolicy.decide(matrix, offline, AttachmentKind.IMAGE, 1))
    }

    @Test
    fun `user toggles change the outcome`() {
        val custom = matrix.with(AutoDownloadNetwork.CELLULAR, AutoDownloadCategory.VIDEOS, true)
            .with(AutoDownloadNetwork.CELLULAR, AutoDownloadCategory.PHOTOS, false)
        val lte = state(MediaNetworkProfile.STANDARD_4G)
        assertEquals(AutoDownloadDecision.FULL, AutoDownloadPolicy.decide(custom, lte, AttachmentKind.VIDEO, 2_000_000))
        assertEquals(AutoDownloadDecision.MICRO_PREVIEW_ONLY, AutoDownloadPolicy.decide(custom, lte, AttachmentKind.IMAGE, 90_000))
    }
}
