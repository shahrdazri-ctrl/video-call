package com.aether.core.network.metering

import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.OkHttpAetherClient
import com.aether.core.network.http.TrafficCategory
import com.aether.core.network.testing.FakeConnectivity
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BandwidthMeterTest {
    private var link = MeteredLink.WIFI
    private val meter = BandwidthMeter { link }
    private val server = MockWebServer().apply { start() }

    @AfterEach
    fun tearDown() = server.close()

    @Test
    fun framesAccumulatePerCategoryAndLinkAndDrainResets() {
        val listener = meter.socketListener()
        listener.onFrame(outbound = true, rawBytes = 100, wireBytes = 40)
        listener.onFrame(outbound = false, rawBytes = 300, wireBytes = 120)
        link = MeteredLink.CELLULAR
        listener.onFrame(outbound = true, rawBytes = 10, wireBytes = 10)
        meter.recordWire(TrafficCategory.VOICE_CALLS, sent = 5, received = 7)
        assertEquals(40L + 120 + 10 + 12, meter.pendingBytes.value)

        val samples = meter.drain().associateBy { it.category to it.link }
        val wifi = samples[TrafficCategory.MESSAGES to MeteredLink.WIFI]
        assertEquals(TrafficSample(TrafficCategory.MESSAGES, MeteredLink.WIFI, 40, 120, 100, 300), wifi)
        val cellular = samples[TrafficCategory.MESSAGES to MeteredLink.CELLULAR]
        assertEquals(TrafficSample(TrafficCategory.MESSAGES, MeteredLink.CELLULAR, 10, 0, 10, 0), cellular)
        assertEquals(12L, samples.getValue(TrafficCategory.VOICE_CALLS to MeteredLink.CELLULAR).let { it.sentWire + it.receivedWire })
        assertTrue(meter.drain().isEmpty())
        assertEquals(0L, meter.pendingBytes.value)

        meter.restore(samples.values.toList())
        assertEquals(samples.values.toSet(), meter.drain().toSet())
    }

    @Test
    fun linkClassFollowsTransportAndMetering() {
        assertEquals(MeteredLink.WIFI, BandwidthMeter.linkOf(FakeConnectivity.wifi(1)))
        assertEquals(MeteredLink.CELLULAR, BandwidthMeter.linkOf(FakeConnectivity.cellular(2)))
        assertEquals(MeteredLink.UNKNOWN, BandwidthMeter.linkOf(FakeConnectivity.wifi(3).copy(available = false)))
    }

    @Test
    fun httpCountsCompressedWireBytesAndDecodedRawBytes(): Unit = runBlocking {
        val text = "hello aether ".repeat(4_000)
        val gz = Buffer().also { buf -> GzipSink(buf).buffer().use { it.writeUtf8(text) } }
        server.enqueue(MockResponse.Builder().addHeader("Content-Encoding", "gzip").body(gz).build())
        val okHttp = OkHttpClient.Builder().addNetworkInterceptor(OkHttpWireMeterInterceptor(meter)).build()
        val client = MeteredHttpClient(OkHttpAetherClient(okHttp), meter)
        val body = ByteArray(1_000)

        val url = server.url("/v1/media").toString()
        val request = HttpRequest("POST", url, body = body, contentType = "application/octet-stream", category = TrafficCategory.MEDIA)
        val response = client.execute(request)

        assertEquals(text, response.body.decodeToString())
        val sample = meter.drain().single()
        assertEquals(TrafficCategory.MEDIA, sample.category)
        assertEquals(text.length.toLong(), sample.receivedRaw)
        assertEquals(1_000L, sample.sentRaw)
        assertTrue(sample.sentWire > 1_000, "headers are on the wire too")
        assertTrue(sample.receivedWire < sample.receivedRaw / 10, "gzip body counted compressed: ${sample.receivedWire}")
    }
}
