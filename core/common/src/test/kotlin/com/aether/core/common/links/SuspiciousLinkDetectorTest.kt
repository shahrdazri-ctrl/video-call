package com.aether.core.common.links

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class SuspiciousLinkDetectorTest {
    @Test
    fun `ordinary https link is clean`() {
        val result = SuspiciousLinkDetector.assess("https://www.example.com/path?q=1")
        assertEquals(emptySet<LinkRisk>(), result.risks)
        assertFalse(result.isSuspicious)
        assertEquals("www.example.com", result.host)
    }

    @Test
    fun `missing scheme is treated as https`() {
        assertEquals("example.org", SuspiciousLinkDetector.assess("example.org/a").host)
    }

    @Test
    fun `punycode homograph of a brand is flagged`() {
        // "аpple.com" with a Cyrillic а, encoded as punycode.
        val result = SuspiciousLinkDetector.assess("https://xn--pple-43d.com/login")
        assertTrue(LinkRisk.Punycode in result.risks)
        assertTrue(LinkRisk.Homograph in result.risks)
        assertEquals("аpple.com", result.displayHost)
        assertTrue(result.isSuspicious)
    }

    @Test
    fun `unicode homograph without punycode input is flagged`() {
        val result = SuspiciousLinkDetector.assess("https://pаypal.com")
        assertTrue(LinkRisk.Homograph in result.risks)
        assertTrue(LinkRisk.Punycode in result.risks)
    }

    @Test
    fun `whole-cyrillic lookalike label is flagged`() {
        assertTrue(LinkRisk.Homograph in SuspiciousLinkDetector.assess("https://раураl.com").risks)
    }

    @Test
    fun `legitimate non latin domain is not a homograph`() {
        val result = SuspiciousLinkDetector.assess("https://пример.рф")
        assertFalse(LinkRisk.Homograph in result.risks)
        assertTrue(LinkRisk.Punycode in result.risks)
    }

    @Test
    fun `display text naming another site is flagged`() {
        val result = SuspiciousLinkDetector.assess("https://evil.example.net/x", displayText = "www.mybank.com")
        assertTrue(LinkRisk.MismatchedDisplayText in result.risks)
    }

    @Test
    fun `display text on same registrable domain is fine`() {
        val result = SuspiciousLinkDetector.assess("https://login.mybank.co.uk/x", displayText = "https://mybank.co.uk")
        assertFalse(LinkRisk.MismatchedDisplayText in result.risks)
    }

    @Test
    fun `plain words as display text never mismatch`() {
        assertFalse(SuspiciousLinkDetector.assess("https://a.com", displayText = "click here").isSuspicious)
    }

    @ParameterizedTest
    @ValueSource(strings = ["https://bit.ly/3abc", "http://tinyurl.com/x", "t.co/abc", "https://www.bitly.com/q"])
    fun `known shorteners are flagged`(url: String) {
        assertTrue(LinkRisk.Shortener in SuspiciousLinkDetector.assess(url).risks)
    }

    @Test
    fun `credentials authority disguises host`() {
        val result = SuspiciousLinkDetector.assess("https://google.com@evil.io/login")
        assertEquals("evil.io", result.host)
        assertTrue(LinkRisk.CredentialsInUrl in result.risks)
    }

    @Test
    fun `ip literal and insecure scheme`() {
        val result = SuspiciousLinkDetector.assess("http://192.168.10.4:8080/admin")
        assertTrue(LinkRisk.IpAddressHost in result.risks)
        assertTrue(LinkRisk.Insecure in result.risks)
        assertTrue(result.isSuspicious)
        val insecureOnly = SuspiciousLinkDetector.assess("http://example.com")
        assertEquals(setOf(LinkRisk.Insecure), insecureOnly.risks)
        assertFalse(insecureOnly.isSuspicious)
    }

    @Test
    fun `non web schemes and garbage are ignored`() {
        assertEquals(emptySet<LinkRisk>(), SuspiciousLinkDetector.assess("mailto:a@b.com").risks)
        assertEquals(emptySet<LinkRisk>(), SuspiciousLinkDetector.assess("http://exa mple.com").risks)
    }

    @Test
    fun `registrable domain handles two-label suffixes`() {
        assertEquals("example.co.uk", SuspiciousLinkDetector.registrableDomain("a.b.example.co.uk"))
        assertEquals("example.com", SuspiciousLinkDetector.registrableDomain("x.example.com"))
        assertEquals("paypal", SuspiciousLinkDetector.skeleton("раураl"))
    }
}
