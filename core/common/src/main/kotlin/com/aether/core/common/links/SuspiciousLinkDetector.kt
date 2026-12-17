package com.aether.core.common.links

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException

/** Why a link looks deceptive (Phase 168). Ordered roughly by severity. */
enum class LinkRisk {
    /** The visible text names a different site than the one the link actually opens. */
    MismatchedDisplayText,

    /** A domain label mixes alphabets or uses look-alike letters (e.g. Cyrillic "а" in "pаypal"). */
    Homograph,

    /** The host is internationalised (`xn--` punycode) and renders differently from how it is encoded. */
    Punycode,

    /** `user@host` authority: everything before `@` is ignored by the browser and only disguises the real host. */
    CredentialsInUrl,

    /** The host is a raw IP address instead of a domain name. */
    IpAddressHost,

    /** A URL shortener hides the final destination. */
    Shortener,

    /** Plain `http://` — content can be altered in transit. */
    Insecure,
}

/** Outcome of [SuspiciousLinkDetector.assess]. [displayHost] is the Unicode form the user would perceive. */
data class LinkAssessment(
    val url: String,
    val host: String?,
    val displayHost: String?,
    val risks: Set<LinkRisk>,
) {
    /** Insecure-only links are informational; everything else warrants an interstitial warning. */
    val isSuspicious: Boolean get() = risks.any { it != LinkRisk.Insecure }
}

/**
 * Pure-Kotlin heuristics that flag deceptive links before they are opened: punycode/homograph domains, display text
 * that names another site, credential-style authorities, raw IP hosts and known URL shorteners. No network access.
 */
object SuspiciousLinkDetector {

    fun assess(url: String, displayText: String? = null): LinkAssessment {
        val trimmed = url.trim()
        val uri = parse(trimmed) ?: return LinkAssessment(trimmed, null, null, emptySet())
        val rawHost = uri.rawAuthority?.substringAfterLast('@')?.substringBefore(':')?.trimEnd('.')?.lowercase()
        if (rawHost.isNullOrEmpty()) return LinkAssessment(trimmed, null, null, emptySet())
        val asciiHost = toAscii(rawHost)
        val unicodeHost = toUnicode(asciiHost)
        val risks = linkedSetOf<LinkRisk>()
        if (displayText != null && mismatchedDisplayText(displayText, asciiHost)) risks += LinkRisk.MismatchedDisplayText
        if (unicodeHost.split('.').any(::isHomographLabel)) risks += LinkRisk.Homograph
        if (asciiHost.split('.').any { it.startsWith(PUNYCODE_PREFIX) }) risks += LinkRisk.Punycode
        if (uri.rawAuthority?.contains('@') == true) risks += LinkRisk.CredentialsInUrl
        if (isIpLiteral(asciiHost)) risks += LinkRisk.IpAddressHost
        if (registrableDomain(asciiHost) in SHORTENERS || asciiHost in SHORTENERS) risks += LinkRisk.Shortener
        if (uri.scheme.equals("http", ignoreCase = true)) risks += LinkRisk.Insecure
        return LinkAssessment(trimmed, asciiHost, unicodeHost, risks)
    }

    /**
     * eTLD+1 approximation: the last two labels, or three when the public suffix is a known two-label suffix
     * such as `co.uk`.
     */
    fun registrableDomain(host: String): String {
        val labels = host.lowercase().trimEnd('.').split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2 || isIpLiteral(host)) return labels.joinToString(".")
        val lastTwo = labels.takeLast(2).joinToString(".")
        val take = if (lastTwo in TWO_LABEL_SUFFIXES) 3 else 2
        return labels.takeLast(take).joinToString(".")
    }

    /** Maps look-alike letters to their Latin skeleton (e.g. "раураl" → "paypal"). */
    fun skeleton(text: String): String = buildString(text.length) {
        text.lowercase().forEach { append(CONFUSABLES[it] ?: it) }
    }

    private fun parse(url: String): URI? {
        if (!SCHEME.containsMatchIn(url) && OPAQUE_SCHEME.containsMatchIn(url)) return null
        val withScheme = if (SCHEME.containsMatchIn(url)) url else "https://$url"
        return try {
            URI(withScheme).takeIf { it.scheme.equals("http", true) || it.scheme.equals("https", true) }
        } catch (expected: URISyntaxException) {
            null
        }
    }

    private fun toAscii(host: String): String = try {
        IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).lowercase()
    } catch (expected: IllegalArgumentException) {
        host
    }

    private fun toUnicode(host: String): String = IDN.toUnicode(host, IDN.ALLOW_UNASSIGNED)

    /** A label is a homograph risk when it mixes scripts, or is non-Latin but its Latin skeleton is plain ASCII. */
    private fun isHomographLabel(label: String): Boolean {
        val scripts = label.filter(Char::isLetter).map { Character.UnicodeScript.of(it.code) }.toSet()
        if (scripts.size > 1) return true
        val nonLatinOnly = scripts.singleOrNull()?.let { it != Character.UnicodeScript.LATIN } == true
        if (!nonLatinOnly) return label.any { it.code > ASCII_MAX && it in CONFUSABLES }
        val skeleton = skeleton(label)
        return skeleton != label && skeleton.all { it.code <= ASCII_MAX }
    }

    private fun mismatchedDisplayText(displayText: String, actualAsciiHost: String): Boolean {
        val candidate = DOMAIN_IN_TEXT.find(displayText.trim())?.value ?: return false
        val shown = parse(candidate)?.rawAuthority?.substringAfterLast('@')?.substringBefore(':')?.lowercase() ?: return false
        val shownDomain = registrableDomain(toAscii(shown))
        return shownDomain.contains('.') && shownDomain != registrableDomain(actualAsciiHost)
    }

    private fun isIpLiteral(host: String): Boolean = IPV4.matches(host) || host.startsWith('[') || host.count { it == ':' } >= 2

    private const val PUNYCODE_PREFIX = "xn--"
    private const val ASCII_MAX = 0x7F
    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    /** `mailto:`, `tel:`, … (a scheme not followed by `//` nor by a port number). */
    private val OPAQUE_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(?!\\d)")
    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val DOMAIN_IN_TEXT = Regex("""(?i)(https?://)?([\p{L}\p{N}-]+\.)+[\p{L}]{2,}(/\S*)?""")

    private val SHORTENERS = setOf(
        "bit.ly", "bitly.com", "tinyurl.com", "t.co", "goo.gl", "ow.ly", "is.gd", "buff.ly", "rebrand.ly", "cutt.ly",
        "shorturl.at", "tiny.cc", "rb.gy", "t.ly", "s.id", "v.gd", "trib.al", "shorte.st", "adf.ly", "bl.ink",
    )

    private val TWO_LABEL_SUFFIXES = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "com.au", "net.au", "org.au", "co.jp", "ne.jp", "com.br", "com.mx",
        "co.in", "net.in", "org.in", "co.nz", "co.za", "com.tr", "com.cn", "com.sg", "com.ar", "co.kr", "com.eg",
    )

    /** Common Cyrillic/Greek/Latin-extended look-alikes of Latin letters (subset of Unicode TR39 confusables). */
    private val CONFUSABLES: Map<Char, Char> = mapOf(
        'а' to 'a', 'е' to 'e', 'о' to 'o', 'р' to 'p', 'с' to 'c', 'у' to 'y', 'х' to 'x', 'і' to 'i', 'ј' to 'j',
        'ѕ' to 's', 'ԁ' to 'd', 'ӏ' to 'l', 'һ' to 'h', 'ԛ' to 'q', 'ԝ' to 'w', 'ʋ' to 'v', 'к' to 'k', 'м' to 'm',
        'т' to 't', 'в' to 'b', 'н' to 'h', 'ο' to 'o', 'α' to 'a', 'ν' to 'v', 'ρ' to 'p', 'τ' to 't', 'ι' to 'i',
        'κ' to 'k', 'χ' to 'x', 'υ' to 'u', 'ɡ' to 'g', 'ı' to 'i', 'ł' to 'l', 'ß' to 'b',
    )
}
