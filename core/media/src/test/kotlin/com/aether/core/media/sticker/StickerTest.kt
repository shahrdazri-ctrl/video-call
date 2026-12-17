package com.aether.core.media.sticker

import android.graphics.Bitmap
import android.graphics.Color
import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.media.storage.MediaWorkspace
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StickerTest {
    private lateinit var root: File
    private lateinit var workspace: MediaWorkspace
    private val dispatchers = SingleAetherDispatchers(Dispatchers.Unconfined)

    @Before
    fun setUp() {
        root = Files.createTempDirectory("stickers").toFile()
        workspace = MediaWorkspace(File(root, "files"), File(root, "cache"))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun webp(w: Int = 512, h: Int = 512): ByteArray {
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
            .compress(StickerPackStore.losslessWebp(), 100, out)
        return out.toByteArray()
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            entries.forEach { (name, data) ->
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private val lottie = """{"v":"5.7.4","w":512,"h":512,"layers":[]}""".toByteArray()

    private fun manifest(id: String, vararg files: String) =
        """{"id":"$id","title":"Cats","author":"Ada","stickers":[${files.joinToString(",") { """{"file":"$it","emoji":"🐱"}""" }}]}"""
            .toByteArray()

    @Test
    fun importsValidPackAndFindsStickers() = runTest {
        val store = StickerPackStore(workspace, dispatchers)
        val pack = store.importPack(
            ByteArrayInputStream(
                zip("manifest.json" to manifest("cats", "a.webp", "b.json"), "a.webp" to webp(), "b.json" to lottie),
            ),
        )
        assertEquals("cats", pack.id)
        assertEquals(listOf(StickerFormat.WEBP, StickerFormat.LOTTIE), pack.stickers.map { it.format })
        assertNotNull(store.find("cats/b.json"))
        store.delete("cats")
        assertTrue(store.packs.value.isEmpty())
    }

    @Test
    fun rejectsMaliciousOrInvalidPacks() = runTest {
        val store = StickerPackStore(workspace, dispatchers)
        val bad = listOf(
            zip("manifest.json" to manifest("cats", "a.webp"), "../a.webp" to webp()),
            zip("manifest.json" to manifest("cats", "a.webp"), "a.webp" to webp(300, 300)),
            zip("manifest.json" to manifest("../evil", "a.webp"), "a.webp" to webp()),
            zip("manifest.json" to manifest("cats", "a.json"), "a.json" to "{}".toByteArray()),
            zip("manifest.json" to manifest(StickerPackStore.MY_PACK, "a.webp"), "a.webp" to webp()),
            zip("a.webp" to webp()),
        )
        bad.forEach { archive ->
            try {
                store.importPack(ByteArrayInputStream(archive))
                fail("accepted invalid pack")
            } catch (expected: StickerPackException) {
                assertNotNull(expected.message)
            }
        }
        assertTrue(store.refresh().isEmpty())
    }

    @Test
    fun recentsAreMruAndCapped() {
        var r = emptyList<String>()
        repeat(40) { r = StickerPreferences.pushRecent(r, "p/$it") }
        r = StickerPreferences.pushRecent(r, "p/20")
        assertEquals(StickerPreferences.MAX_RECENTS, r.size)
        assertEquals("p/20", r.first())
        assertEquals(1, r.count { it == "p/20" })
    }

    @Test
    fun localMaskCutsSubjectFromPlainBackdrop() = runTest {
        val photo = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            for (y in 30 until 70) for (x in 80 until 140) setPixel(x, y, Color.BLUE)
        }
        val cut = checkNotNull(AlphaMaskCutter.maskSubject(photo))
        assertEquals(0, Color.alpha(cut.getPixel(5, 5)))
        assertEquals(255, Color.alpha(cut.getPixel(100, 50)))
        assertEquals(android.graphics.Rect(80, 30, 140, 70), StickerMaker.opaqueBounds(cut))
        val sticker = checkNotNull(StickerMaker.fitSticker(cut))
        assertEquals(512, sticker.width)
        val b = checkNotNull(StickerMaker.opaqueBounds(sticker))
        assertTrue(b.left >= 16 && b.right <= 496 && b.width() >= 470)
        val plain = Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        assertNull(AlphaMaskCutter.maskSubject(plain))
        val saved = StickerPackStore(workspace, dispatchers).addCreated(sticker, "💙")
        assertEquals(StickerPackStore.MY_PACK, saved.packId)
    }

    @Test
    fun gifClientOnlyAcceptsProxyOriginAndCachesPreviews() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                val base = request.url.newBuilder().encodedPath("/").query(null).build().toString().trimEnd('/')
                return when {
                    path == "/v2/search" -> MockResponse.Builder().body(
                        """{"results":[
                          {"id":"1","content_description":"cat","media_formats":{
                            "tinygif":{"url":"$base/m/1.gif","dims":[220,124],"size":1000},
                            "mp4":{"url":"$base/m/1.mp4","dims":[480,270],"size":50000}}},
                          {"id":"2","content_description":"leak","media_formats":{
                            "tinygif":{"url":"https://media.tenor.example/2.gif","dims":[1,1],"size":1}}}
                        ],"next":"CAo="}""",
                    ).build()
                    path == "/m/1.gif" -> MockResponse.Builder().body("GIF89a-bytes").build()
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
        try {
            val client = GifSearchClient({ server.url("/").toString() }, { OkHttpClient() }, workspace, dispatchers)
            val page = client.search("cats")
            assertEquals(listOf("1"), page.results.map { it.id })
            assertEquals("CAo=", page.next)
            assertEquals("video/mp4", page.results.single().sendMimeType)
            val searchRequest = server.takeRequest()
            assertEquals("cats", searchRequest.url.queryParameter("q"))
            val first = client.preview(page.results.single())
            val second = client.preview(page.results.single())
            assertEquals(first, second)
            assertEquals("GIF89a-bytes", first.readText())
            assertEquals(2, server.requestCount)
        } finally {
            server.close()
        }
        val disabled = GifSearchClient({ null }, { OkHttpClient() }, workspace, dispatchers)
        assertTrue(!disabled.isEnabled && disabled.featured().results.isEmpty())
    }
}
