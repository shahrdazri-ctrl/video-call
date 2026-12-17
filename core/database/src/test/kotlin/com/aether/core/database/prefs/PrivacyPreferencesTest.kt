package com.aether.core.database.prefs

import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PrivacyPreferencesTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `audience rules evaluate contacts and exceptions`() {
        val except = AudienceSetting(AudienceRule.MyContactsExcept, setOf("bob"))
        assertTrue(AudiencePolicy.allows(AudienceSetting(AudienceRule.Everyone), "x", viewerIsContact = false))
        assertTrue(AudiencePolicy.allows(AudienceSetting(AudienceRule.MyContacts), "x", viewerIsContact = true))
        assertFalse(AudiencePolicy.allows(AudienceSetting(AudienceRule.MyContacts), "x", viewerIsContact = false))
        assertTrue(AudiencePolicy.allows(except, "alice", viewerIsContact = true))
        assertFalse(AudiencePolicy.allows(except, "bob", viewerIsContact = true))
        assertFalse(AudiencePolicy.allows(except, "carol", viewerIsContact = false))
        assertFalse(AudiencePolicy.allows(AudienceSetting(AudienceRule.Nobody), "alice", viewerIsContact = true))
    }

    @Test
    fun `online status is never more visible than last seen`() {
        val prefs = PrivacyPreferences().let {
            it.copy(audiences = it.audiences + (PrivacySetting.LastSeen to AudienceSetting(AudienceRule.Nobody)))
        }
        assertTrue(AudiencePolicy.allows(prefs, PrivacySetting.OnlineStatus, "a", true))
        assertFalse(AudiencePolicy.allowsOnlineStatus(prefs, "a", true))
    }

    @Test
    fun `reciprocity applies to presence and receipts only`() {
        assertTrue(AudiencePolicy.isReciprocal(PrivacySetting.ReadReceipts))
        assertTrue(AudiencePolicy.isReciprocal(PrivacySetting.LastSeen))
        assertFalse(AudiencePolicy.isReciprocal(PrivacySetting.ProfilePhoto))
    }

    @Test
    fun `sanitize fills every setting and drops blank ids`() {
        val sanitized = PrivacyPreferences(
            audiences = mapOf(PrivacySetting.Bio to AudienceSetting(AudienceRule.Nobody, setOf("", " ", "id"))),
        ).sanitized()
        assertEquals(PrivacySetting.entries.toSet(), sanitized.audiences.keys)
        assertEquals(setOf("id"), sanitized.audience(PrivacySetting.Bio).exceptions)
        assertEquals(AudienceRule.MyContacts, sanitized.audience(PrivacySetting.GroupAdd).rule)
    }

    @Test
    fun `repository persists rules, exceptions and call privacy`() = runTest {
        val repo = PrivacyPreferencesRepository(privacyStore(File(dir, "privacy.json"), backgroundScope))
        assertEquals(PrivacyPreferences().sanitized(), repo.preferences.first())

        repo.setExceptions(PrivacySetting.LastSeen, setOf("u1", "u2"))
        repo.setRule(PrivacySetting.ReadReceipts, AudienceRule.Nobody)
        repo.setProtectIpAddressInCalls(true)
        repo.setSilenceUnknownCallers(true)
        repo.setSuspiciousLinkWarnings(false)
        repo.setRule(PrivacySetting.LastSeen, AudienceRule.MyContacts)

        val prefs = repo.preferences.first()
        assertEquals(AudienceSetting(AudienceRule.MyContacts, setOf("u1", "u2")), prefs.audience(PrivacySetting.LastSeen))
        assertEquals(AudienceRule.Nobody, prefs.audience(PrivacySetting.ReadReceipts).rule)
        assertTrue(repo.protectIpAddressInCalls.first())
        assertTrue(repo.silenceUnknownCallers.first())
        assertFalse(prefs.suspiciousLinkWarnings)
    }

    @Test
    fun `corrupt file falls back to defaults`() = runTest {
        val file = File(dir, "corrupt.json").apply { writeText("{not json") }
        val repo = PrivacyPreferencesRepository(privacyStore(file, backgroundScope))
        assertEquals(PrivacyPreferences().sanitized(), repo.preferences.first())
    }

    private fun privacyStore(file: File, scope: kotlinx.coroutines.CoroutineScope) = JsonPreferencesStore.create(
        file = { file },
        serializer = PrivacyPreferences.serializer(),
        defaultValue = PrivacyPreferencesRepository.DEFAULT,
        scope = scope,
        tag = PrivacyPreferencesRepository.TAG,
        sanitize = PrivacyPreferencesRepository.sanitize,
    )
}
