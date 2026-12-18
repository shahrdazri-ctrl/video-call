package com.aether.core.common

/** Accept Persian and Arabic keyboard digits while keeping protocol and PIN bytes canonical. */
fun String.asciiDigits(): String = buildString(length) {
    for (c in this@asciiDigits) {
        append(
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                else -> c
            },
        )
    }
}

fun String.persianDigits(): String = buildString(length) {
    for (c in this@persianDigits) append(if (c in '0'..'9') '۰' + (c - '0') else c)
}
