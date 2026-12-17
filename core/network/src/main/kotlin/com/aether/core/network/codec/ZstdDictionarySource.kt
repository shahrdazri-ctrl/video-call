package com.aether.core.network.codec

import android.content.res.AssetManager

/** Supplies the raw bytes of a static Zstd dictionary by version nibble. Called once per version, lazily. */
fun interface ZstdDictionarySource {
    /** Returns the dictionary for [version], or null when this build does not ship it. */
    fun load(version: Int): ByteArray?
}

/** Reads dictionaries bundled under `assets/zdict/` (`chat_v1.zdict`, ...). Performs disk I/O. */
class AssetZstdDictionarySource(private val assets: AssetManager) : ZstdDictionarySource {
    override fun load(version: Int): ByteArray? {
        val name = FILES[version] ?: return null
        return assets.open(name).use { it.readBytes() }
    }

    private companion object {
        val FILES = mapOf(FrameHeader.DICT_CHAT_V1 to "zdict/chat_v1.zdict")
    }
}
