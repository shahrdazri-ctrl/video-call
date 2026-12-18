package com.aether.core.crypto.secure

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.view.WindowManager
import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.primitives.AesGcm
import com.aether.core.crypto.primitives.CryptoRandom
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AntiExfiltrationTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    private fun isSecure() = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    fun perChatGlobalAndViewOnceSecureFlag() {
        val controller = SecureWindowController()
        controller.setChatSecure("chat-a", true)
        controller.setVisibleChat("chat-b")
        controller.apply(activity)
        assertFalse(isSecure())
        controller.setVisibleChat("chat-a")
        controller.apply(activity)
        assertTrue(isSecure())
        controller.setVisibleChat(null)
        controller.viewOnceOpened()
        controller.apply(activity)
        assertTrue(isSecure())
        controller.viewOnceClosed()
        controller.apply(activity)
        assertFalse(isSecure())
        controller.setGlobal(true)
        controller.apply(activity)
        assertTrue(isSecure())
    }

    @Test
    fun openChatScreensFollowTheDatabaseSecureSetAcrossTransitions() {
        val controller = SecureWindowController()
        controller.setHideInRecents(false)
        controller.setSecureChats(setOf("chat-a"))
        val closeB = controller.openChat("chat-b")
        controller.apply(activity)
        assertFalse(isSecure())
        val closeA = controller.openChat("chat-a")
        val closeThreadA = controller.openChat("chat-a")
        controller.apply(activity)
        assertTrue(isSecure())
        closeA()
        closeA()
        controller.apply(activity)
        assertTrue("the thread of chat-a is still open", isSecure())
        closeThreadA()
        controller.apply(activity)
        assertFalse(isSecure())
        controller.setSecureChats(setOf("chat-b"))
        controller.apply(activity)
        assertTrue("a remote device turned on screen security for the open chat", isSecure())
        closeB()
        val release = controller.holdSecure()
        controller.apply(activity)
        assertTrue(isSecure())
        release()
        release()
        controller.apply(activity)
        assertFalse(isSecure())
        assertEquals(0, controller.policy.value.viewOnceViewers)
    }

    @Test
    fun legacyRecentsPrivacyFallsBackToFlagSecure() {
        assertTrue(SecureWindowPolicy(hideInRecents = true).requiresFlagSecure(sdkInt = 30))
        assertFalse(SecureWindowPolicy(hideInRecents = true).requiresFlagSecure(sdkInt = 34))
        assertFalse(SecureWindowPolicy(hideInRecents = false).requiresFlagSecure(sdkInt = 30))
    }

    @Test
    fun viewOnceDecodesFromMemoryWithoutTouchingDisk() = runBlocking {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val key = CryptoRandom.bytes(32)
        val sealed = AesGcm.seal(key, png, "view-once".toByteArray())
        val cache = activity.cacheDir
        val before = cache.walkTopDown().filter(File::isFile).count()
        val decoder = ViewOnceMediaDecoder(SingleAetherDispatchers(Dispatchers.Unconfined))
        val decoded = decoder.decode(sealed, key, "view-once".toByteArray())
        assertEquals(64, decoded.width)
        assertEquals(Color.RED, decoded.getPixel(10, 10))
        assertEquals(before, cache.walkTopDown().filter(File::isFile).count())
        val downsampled = decoder.decode(sealed, key, "view-once".toByteArray(), maxDimension = 16)
        assertEquals(16, downsampled.width)
        try {
            decoder.decode(sealed, CryptoRandom.bytes(32), "view-once".toByteArray())
            throw AssertionError("wrong key must fail")
        } catch (expected: InvalidMessageException) {
            assertNotNull(expected.message)
        }
    }

    @Test
    fun screenCaptureCallbackRegistersOnApi34Plus() {
        assertTrue(ScreenCaptureDetector.isSupported(34))
        assertFalse(ScreenCaptureDetector.isSupported(33))
        val handle = ScreenCaptureDetector.register(activity) { }
        assertNotNull(handle)
        handle!!.close()
        assertEquals(4, ViewOnceMediaDecoder.sampleSize(4000, 3000, 1024))
    }
}
