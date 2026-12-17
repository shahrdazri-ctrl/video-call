package com.aether.core.network.transport

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class OkHttpWebSocketConnectorTest {
    private val server = MockWebServer()

    @BeforeEach
    fun setUp() = server.start()

    private val client = OkHttpClient()

    @AfterEach
    fun tearDown() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        server.close()
    }

    private val echo = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            webSocket.send(bytes)
        }

        override fun onOpen(webSocket: WebSocket, response: Response) = Unit

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
        }
    }

    private fun connector() = OkHttpWebSocketConnector(client, server.url("/").toString().removeSuffix("/"))

    @Test
    fun `binary frames round-trip with bearer auth and the relay subprotocol`() = runBlocking {
        server.enqueue(
            MockResponse.Builder().addHeader("Sec-WebSocket-Protocol", RelayProtocol.SUBPROTOCOL).webSocketUpgrade(echo).build(),
        )
        val connection = connector().connect("tkn")
        assertEquals(TransportKind.WEBSOCKET, connection.kind)
        connection.send(byteArrayOf(0x10, 1, 2, 3))
        assertArrayEquals(byteArrayOf(0x10, 1, 2, 3), connection.incoming.receive())
        val request = server.takeRequest()
        assertEquals("/v1/relay/ws", request.url.encodedPath)
        assertEquals("Bearer tkn", request.headers["Authorization"])
        connection.close("bye")
        assertFalse(connection.isOpen)
    }

    @Test
    fun `401 surfaces as unauthorized and a missing subprotocol is refused`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(401).build())
        assertThrows<TransportUnauthorizedException> { runBlocking { connector().connect("bad") } }
        server.enqueue(MockResponse.Builder().webSocketUpgrade(echo).build())
        assertThrows<TransportException> { runBlocking { connector().connect("tkn") } }
        Unit
    }
}
