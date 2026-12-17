package com.aether.core.common

/** Constant-time helpers for secret comparison (law 5). */
object ConstantTime {
    /** Compares two arrays in time dependent only on their lengths. */
    fun equals(a: ByteArray, b: ByteArray): Boolean {
        var diff = a.size xor b.size
        val n = minOf(a.size, b.size)
        for (i in 0 until n) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }
}

/** Overwrites the array with zeros (best-effort zeroization of key material). */
fun ByteArray.wipe() = fill(0)

/** Runs [block] and zeroizes the array afterwards, even on exception. */
inline fun <R> ByteArray.useAndWipe(block: (ByteArray) -> R): R = try {
    block(this)
} finally {
    wipe()
}
