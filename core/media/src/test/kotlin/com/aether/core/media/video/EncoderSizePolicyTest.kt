package com.aether.core.media.video

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Gate 140 / gap G10: the transcode size respects the encoder's VideoCapabilities (sizes and alignment). */
class EncoderSizePolicyTest {
    private class Caps(
        override val widthAlignment: Int = 2,
        override val heightAlignment: Int = 2,
        private val maxWidth: Int = 4096,
        private val maxHeight: Int = 4096,
        private val rejected: Set<Pair<Int, Int>> = emptySet(),
    ) : EncoderSizeCapabilities {
        val asked = mutableListOf<Pair<Int, Int>>()
        override fun isSizeSupported(width: Int, height: Int): Boolean {
            asked += width to height
            return width % widthAlignment == 0 &&
                height % heightAlignment == 0 &&
                width <= maxWidth &&
                height <= maxHeight &&
                (width to height) !in rejected
        }
    }

    @Test
    fun `an encoder that takes the preset size gets exactly 480p`() {
        val plan = EncoderSizePolicy.plan(640, 480, VideoPreset.DATA_SAVER.shortEdge, square = false, caps = Caps())
        assertEquals(EncoderSizePlan(640, 480, reducedByEncoder = false), plan)
    }

    @Test
    fun `a width-capped encoder gets the largest aspect-preserving size, not a coarse fallback`() {
        // The API 34 emulator case: 640x480 rejected. Media3's 0.8 factor landed on 384p; the largest legal 4:3 size is
        // 512x384 for a 512-wide cap, and with a 528 cap the policy finds 528x396 where the factors would skip it.
        val capped512 = EncoderSizePolicy.plan(640, 480, 480, square = false, caps = Caps(widthAlignment = 16, maxWidth = 512))
        assertEquals(EncoderSizePlan(512, 384, reducedByEncoder = true), capped512)
        val capped528 = EncoderSizePolicy.plan(640, 480, 480, square = false, caps = Caps(widthAlignment = 16, maxWidth = 528))
        assertEquals(EncoderSizePlan(528, 396, reducedByEncoder = true), capped528)
    }

    @Test
    fun `the target is aligned down to the encoder alignment`() {
        // 1001x777 -> preset target 618x480; 16-pixel alignment gives 608x480 without any reduction of the short edge.
        val plan = EncoderSizePolicy.plan(1001, 777, 480, square = false, caps = Caps(widthAlignment = 16, heightAlignment = 16))
        assertEquals(608, plan.width)
        assertEquals(480, plan.height)
        assertFalse(plan.reducedByEncoder)
        assertEquals(0, plan.width % 16)
    }

    @Test
    fun `portrait sources keep their orientation`() {
        val plan = EncoderSizePolicy.plan(1080, 1920, 480, square = false, caps = Caps(maxHeight = 720))
        assertTrue(plan.height <= 720)
        assertTrue(plan.width < plan.height)
        assertTrue(plan.reducedByEncoder)
        assertEquals(1080.0 / 1920, plan.width.toDouble() / plan.height, 0.01)
    }

    @Test
    fun `square circles stay square`() {
        val plan = EncoderSizePolicy.plan(1920, 1080, 360, square = true, caps = Caps(widthAlignment = 16, heightAlignment = 16))
        assertEquals(EncoderSizePlan(352, 352, reducedByEncoder = false), plan)
    }

    @Test
    fun `never upscales a small source`() {
        val plan = EncoderSizePolicy.plan(320, 240, 480, square = false, caps = Caps())
        assertEquals(EncoderSizePlan(320, 240, reducedByEncoder = false), plan)
    }

    @Test
    fun `unknown capabilities keep the preset target`() {
        assertEquals(EncoderSizePlan(854, 480, reducedByEncoder = false), EncoderSizePolicy.plan(1920, 1080, 480, false, caps = null))
    }

    @Test
    fun `no supported size returns null so the encoder factory decides`() {
        val none = object : EncoderSizeCapabilities {
            override val widthAlignment = 2
            override val heightAlignment = 2
            override fun isSizeSupported(width: Int, height: Int) = false
        }
        assertNull(EncoderSizePolicy.fit(640 to 480, none))
        assertEquals(EncoderSizePlan(640, 480, reducedByEncoder = false), EncoderSizePolicy.plan(640, 480, 480, false, none))
    }

    @Test
    fun `a specifically rejected size steps down one alignment unit`() {
        val caps = Caps(widthAlignment = 16, heightAlignment = 2, rejected = setOf(640 to 480))
        assertEquals(EncoderSizePlan(624, 468, reducedByEncoder = true), EncoderSizePolicy.fit(640 to 480, caps))
    }

    @Test
    fun `alignDown never returns less than one unit`() {
        assertEquals(16, EncoderSizePolicy.alignDown(7, 16))
        assertEquals(608, EncoderSizePolicy.alignDown(618, 16))
    }
}
