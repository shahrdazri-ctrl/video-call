package com.aether.feature.auth.profile

import java.util.Locale

/** Mirror of the gateway's `directory.NormalizeUsername`, so the form can validate as the user types. */
object UsernameRules {
    const val MIN = 3
    const val MAX = 32
    private val RESERVED = setOf(
        "aether", "admin", "administrator", "support", "help", "security", "official", "staff", "system", "root", "moderator", "team",
    )

    /** The normalized handle (lower-case, leading '@' dropped), or null when it is not a valid username. */
    fun normalize(raw: String): String? {
        val name = raw.trim().removePrefix("@").lowercase(Locale.ROOT)
        val valid = name.length in MIN..MAX &&
            name.first() in 'a'..'z' &&
            name.all { it in 'a'..'z' || it in '0'..'9' || it == '_' } &&
            "__" !in name &&
            !name.endsWith('_') &&
            name !in RESERVED
        return name.takeIf { valid }
    }
}
