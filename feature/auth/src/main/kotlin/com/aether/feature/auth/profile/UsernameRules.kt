package com.aether.feature.auth.profile

import com.aether.core.common.asciiDigits
import java.util.Locale

/** Mirror of the gateway's `directory.NormalizeUsername`, so the form can validate as the user types. */
object UsernameRules {
    const val MIN = 3
    const val MAX = 32
    private const val PERSIAN = "آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیئؤأ"
    private val RESERVED = setOf(
        "اتر", "مدیر", "پشتیبانی", "رسمی", "امنیت", "سیستم",
        "aether", "admin", "administrator", "support", "help", "security", "official", "staff", "system", "root", "moderator", "team",
    )

    /** The normalized handle (lower-case, leading '@' dropped), or null when it is not a valid username. */
    fun normalize(raw: String): String? {
        val name = raw.trim().removePrefix("@").lowercase(Locale.ROOT)
            .replace('ي', 'ی').replace('ك', 'ک').asciiDigits()
        val alphabet = if (name.isNotEmpty() && name.first() in 'a'..'z') "abcdefghijklmnopqrstuvwxyz" else PERSIAN
        val valid = name.length in MIN..MAX &&
            name.first() in alphabet &&
            name.all { it in alphabet || it in '0'..'9' || it == '_' } &&
            "__" !in name &&
            !name.endsWith('_') &&
            name !in RESERVED
        return name.takeIf { valid }
    }
}
