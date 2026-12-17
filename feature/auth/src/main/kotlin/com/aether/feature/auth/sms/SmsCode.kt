package com.aether.feature.auth.sms

/** Pulls the verification code out of an SMS body ("Your Aether code is 123-456" / "123456 is your code"). */
object SmsCodeExtractor {
    const val CODE_LENGTH = 6
    private val SEPARATED = Regex("(?<!\\d)(\\d{3})[ -](\\d{3})(?!\\d)")
    private val PLAIN = Regex("(?<!\\d)(\\d{6})(?!\\d)")

    fun extract(message: String?): String? {
        if (message.isNullOrBlank()) return null
        PLAIN.find(message)?.let { return it.groupValues[1] }
        return SEPARATED.find(message)?.let { it.groupValues[1] + it.groupValues[2] }
    }
}
