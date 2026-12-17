package com.aether.core.database.converter

/**
 * Every enum persisted in the database carries an explicit, stable integer [code]. Ordinals and names are
 * never stored, so enum entries can be renamed or reordered without a schema migration.
 * Codes are append-only: a code, once shipped, is never reused for a different meaning.
 */
interface CodedEnum {
    val code: Int
}

/** Lookup table from stored code to enum entry; unknown codes (written by a newer app version) map to [fallback]. */
class EnumCodec<E>(entries: List<E>, private val fallback: E) where E : Enum<E>, E : CodedEnum {
    private val byCode: Map<Int, E> = entries.associateBy { it.code }

    init {
        require(byCode.size == entries.size) { "duplicate enum codes in ${fallback.declaringJavaClass.simpleName}" }
    }

    fun decode(code: Int): E = byCode[code] ?: fallback

    fun encode(value: E): Int = value.code
}
