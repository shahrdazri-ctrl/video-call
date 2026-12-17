package com.aether.core.media.transfer.tus

/**
 * Reader for the media service's small flat JSON objects (`{"url":…,"expires_at":…}`, `{"code":…,"message":…}`).
 * Handles JSON string escapes, including Go's `\u0026`-style HTML escaping of `&`, `<`, `>` in URLs.
 */
internal object FlatJson {
    fun string(json: String, key: String): String? {
        val m = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json) ?: return null
        return unescape(m.groupValues[1])
    }

    fun long(json: String, key: String): Long? =
        Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)?.toLongOrNull()

    private fun unescape(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i + 1 >= s.length) {
                out.append(c)
                i++
                continue
            }
            when (val e = s[i + 1]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'u' -> {
                    require(i + 6 <= s.length) { "bad unicode escape" }
                    out.append(s.substring(i + 2, i + 6).toInt(16).toChar())
                    i += 4
                }
                else -> out.append(e)
            }
            i += 2
        }
        return out.toString()
    }
}
