package com.aether.core.sync.discovery

import com.aether.core.common.id.Ulid
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * What a contact QR code carries: `aether://contact?u=<account id>&n=<username>`. Never a phone number. The account
 * id is authoritative; an included username is re-checked against the directory before the contact is added.
 */
data class ContactLink(val userId: String, val username: String?) {
    fun encode(): String = buildString {
        append(SCHEME).append("://").append(HOST).append("?u=").append(userId)
        username?.let { append("&n=").append(URLEncoder.encode(it, "UTF-8")) }
    }

    companion object {
        const val SCHEME = "aether"
        const val HOST = "contact"
        private const val MAX_LENGTH = 256

        fun parse(text: String): ContactLink? {
            if (text.length > MAX_LENGTH) return null
            val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
            if (uri.scheme != SCHEME || uri.host != HOST) return null
            val params = uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
                val key = part.substringBefore('=', "")
                val value = part.substringAfter('=', "")
                if (key.isEmpty()) null else key to runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()
            }.toMap()
            val id = params["u"]?.let(Ulid::parseOrNull) ?: return null
            return ContactLink(id.toString(), params["n"]?.takeIf { it.isNotBlank() })
        }
    }
}
