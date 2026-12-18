package com.aether.core.webrtc.captions

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import com.aether.core.common.log.SafeLogger
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

/**
 * Platform recognizer pinned to *on-device* recognition (`createOnDeviceSpeechRecognizer`, never the cloud service),
 * fed call audio through a pipe (`EXTRA_AUDIO_SOURCE`, Android 13+). Sessions end on silence, so the engine restarts
 * listening after every final result. The SpeechRecognizer API must be driven from the main thread; only that
 * lightweight control runs there, the audio is written from the caller's worker thread.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class OnDeviceSpeechCaptionEngine(private val context: Context, private val unavailable: () -> Unit = {}) : CaptionEngine {
    override val kind = CaptionEngineKind.PLATFORM_ON_DEVICE
    private val _segments = MutableSharedFlow<CaptionSegment>(extraBufferCapacity = BUFFER)
    override val segments: Flow<CaptionSegment> = _segments.asSharedFlow()
    private var recognizer: SpeechRecognizer? = null

    @Volatile
    private var sink: OutputStream? = null
    private var readSide: ParcelFileDescriptor? = null

    @Volatile
    private var running = false
    private val bytes = ByteBuffer.allocate(MAX_BLOCK_BYTES).order(ByteOrder.LITTLE_ENDIAN)

    override suspend fun start(): Boolean = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return@withContext false
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        r.setRecognitionListener(Listener())
        recognizer = r
        running = true
        listen()
        true
    }

    private fun listen() {
        val r = recognizer ?: return
        closePipe()
        val (read, write) = ParcelFileDescriptor.createPipe()
        readSide = read
        sink = ParcelFileDescriptor.AutoCloseOutputStream(write)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, CaptionEngine.SAMPLE_RATE)
        r.startListening(intent)
    }

    override fun feed(pcm: ShortArray, length: Int) {
        val out = sink ?: return
        bytes.clear()
        val n = minOf(length, MAX_BLOCK_BYTES / 2)
        for (i in 0 until n) bytes.putShort(pcm[i])
        try {
            out.write(bytes.array(), 0, n * 2)
        } catch (e: IOException) {
            // Pipe closed between sessions; the next session opens a new one.
            SafeLogger.d(TAG) { "caption pipe closed: ${e.javaClass.simpleName}" }
            sink = null
        }
    }

    override fun stop() {
        running = false
        val r = recognizer
        recognizer = null
        android.os.Handler(android.os.Looper.getMainLooper()).post { r?.destroy() }
        closePipe()
    }

    private fun closePipe() {
        try {
            sink?.close()
            readSide?.close()
        } catch (e: IOException) {
            SafeLogger.d(TAG) { "pipe close: ${e.javaClass.simpleName}" }
        }
        sink = null
        readSide = null
    }

    private inner class Listener : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            text(partialResults)?.let { _segments.tryEmit(CaptionSegment(it, final = false)) }
        }

        override fun onResults(results: Bundle?) {
            text(results)?.let { _segments.tryEmit(CaptionSegment(it, final = true)) }
            if (running) listen()
        }

        override fun onError(error: Int) {
            SafeLogger.d(TAG) { "recognizer error $error" }
            if (!running) return
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                listen()
            } else {
                running = false
                closePipe()
                unavailable()
            }
        }

        private fun text(bundle: Bundle?): String? =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    companion object {
        private const val TAG = "OnDeviceCaptions"
        private const val BUFFER = 32
        private const val MAX_BLOCK_BYTES = 16_000

        fun available(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }
}
