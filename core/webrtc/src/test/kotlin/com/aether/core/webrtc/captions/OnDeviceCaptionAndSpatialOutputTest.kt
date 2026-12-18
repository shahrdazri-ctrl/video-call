package com.aether.core.webrtc.captions

import android.content.Context
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.aether.core.webrtc.audio.AudioRoute
import com.aether.core.webrtc.audio.spatial.SpatialAudioOutput
import com.aether.core.webrtc.audio.spatial.SpatialMixer
import io.mockk.spyk
import io.mockk.verify
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OnDeviceCaptionAndSpatialOutputTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = ShadowSpeechRecognizer.reset()

    private fun results(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }

    @Test
    fun unavailableRecognizerDoesNotStart() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        assertFalse(OnDeviceSpeechCaptionEngine.available(context))
        assertFalse(startOnMain(OnDeviceSpeechCaptionEngine(context)))
    }

    /** [OnDeviceSpeechCaptionEngine.start] hops to the main looper, which the test itself runs on: idle it explicitly. */
    private fun startOnMain(engine: OnDeviceSpeechCaptionEngine): Boolean {
        val started = CoroutineScope(Dispatchers.Unconfined).async { engine.start() }
        ShadowLooper.idleMainLooper()
        return runBlocking { started.await() }
    }

    @Test
    fun recognizerStreamsCallAudioAndEmitsPartialAndFinalSegments() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        assertTrue(OnDeviceSpeechCaptionEngine.available(context))
        val engine = OnDeviceSpeechCaptionEngine(context)
        assertEquals(CaptionEngineKind.PLATFORM_ON_DEVICE, engine.kind)
        assertTrue(startOnMain(engine))
        val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        val intent = checkNotNull(recognizer.lastRecognizerIntent)
        assertTrue(intent.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
        assertEquals(CaptionEngine.SAMPLE_RATE, intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 0))

        engine.feed(ShortArray(160) { it.toShort() }, 160)
        runTest {
            engine.segments.test {
                recognizer.triggerOnReadyForSpeech(Bundle())
                recognizer.triggerOnRmsChanged(1f)
                recognizer.triggerOnPartialResults(results("hel"))
                assertEquals(CaptionSegment("hel", final = false), awaitItem())
                recognizer.triggerOnPartialResults(results(" "))
                recognizer.triggerOnEndOfSpeech()
                recognizer.triggerOnResults(results("hello"))
                assertEquals(CaptionSegment("hello", final = true), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }
        // A new listening session (with a fresh pipe) follows every final result and recoverable error.
        recognizer.triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        engine.feed(ShortArray(16_000), 16_000)

        engine.stop()
        engine.feed(ShortArray(4), 4)
        ShadowLooper.idleMainLooper()
        assertTrue(recognizer.isDestroyed)
        recognizer.triggerOnError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
    }

    @Test
    fun spatialSinksFeedTheMixerAndNeedStereoRoutes() {
        val mixer = spyk(SpatialMixer())
        val output = SpatialAudioOutput(mixer)
        val pcm = ByteBuffer.allocateDirect(480 * 2).order(ByteOrder.nativeOrder())
        output.sinkFor("peer").onData(pcm, 16, 48_000, 1, 480, 0L)
        output.stop()
        verify { mixer.push("peer", pcm, 16, 48_000, 1, 480) }
        assertTrue(SpatialAudioOutput.availableOn(AudioRoute.WIRED_HEADSET))
        assertTrue(SpatialAudioOutput.availableOn(AudioRoute.BLUETOOTH))
        assertFalse(SpatialAudioOutput.availableOn(AudioRoute.SPEAKER))
        assertFalse(SpatialAudioOutput.availableOn(null))
    }
}
