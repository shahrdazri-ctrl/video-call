package com.aether.core.network.transport

import com.aether.core.proto.wire.ClientFrame
import com.aether.core.proto.wire.ServerFrame

/** Raw (uncompressed) codec frames: header byte 0x00 + protobuf. */
object RawTestCodec : RelayFrameCodec {
    override fun encodeClient(frame: ClientFrame): ByteArray = byteArrayOf(0) + frame.toByteArray()

    override fun decodeServer(frame: ByteArray): ServerFrame = ServerFrame.parseFrom(frame.copyOfRange(1, frame.size))

    fun encodeServer(frame: ServerFrame): ByteArray = byteArrayOf(0) + frame.toByteArray()

    fun decodeClient(frame: ByteArray): ClientFrame = ClientFrame.parseFrom(frame.copyOfRange(1, frame.size))
}
