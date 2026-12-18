package com.aether.core.network.codec

import android.content.res.AssetManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AssetZstdDictionarySourceTest {
    @Test
    fun `loads the bundled chat dictionary and nothing else`() {
        val shipped = File("src/main/assets/zdict/chat_v1.zdict").readBytes()
        val assets = mockk<AssetManager> { every { open("zdict/chat_v1.zdict") } answers { ByteArrayInputStream(shipped) } }
        val source = AssetZstdDictionarySource(assets)
        assertArrayEquals(shipped, source.load(FrameHeader.DICT_CHAT_V1))
        assertNull(source.load(FrameHeader.DICT_CHAT_V1 + 1))
        verify(exactly = 1) { assets.open(any()) }
    }
}
