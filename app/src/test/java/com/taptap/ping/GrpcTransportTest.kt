package com.taptap.ping

import com.taptap.ping.engine.core.proto.GrpcTransport
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class GrpcTransportTest {

    @Test
    fun `path is serviceName Tun, multi is TunMulti`() {
        assertEquals("/vmess-grpc/Tun", GrpcTransport.grpcPath("vmess-grpc", "gun"))
        assertEquals("/vmess-grpc/TunMulti", GrpcTransport.grpcPath("vmess-grpc", "multi"))
        assertEquals("/vmess-grpc/Tun", GrpcTransport.grpcPath("/vmess-grpc/", ""))
    }

    @Test
    fun `connect writes preface settings and headers with authority`() {
        val rawOut = ByteArrayOutputStream()
        GrpcTransport.connect(
            ByteArrayInputStream(ByteArray(0)), rawOut,
            authority = "r1---sn-x.googlevideo.com",
            serviceName = "vmess-grpc", mode = "gun", tls = true,
        )
        val bytes = rawOut.toByteArray()
        val text = String(bytes, Charsets.US_ASCII)
        assertTrue(text.startsWith("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"))
        assertTrue(text.contains(":authority"))
        assertTrue(text.contains("r1---sn-x.googlevideo.com"))
        assertTrue(text.contains("/vmess-grpc/Tun"))
        assertTrue(text.contains("application/grpc"))
    }

    @Test
    fun `data round trip de-frames grpc messages across frames`() {
        // Server side: SETTINGS + HEADERS + two DATA frames carrying
        // one gRPC message split in the middle + trailers END_STREAM.
        val payload = "hello-grpc-stream".toByteArray()
        val msg = ByteArray(5 + payload.size)
        msg[4] = payload.size.toByte()
        payload.copyInto(msg, 5)
        val server = ByteArrayOutputStream()
        server.write(GrpcTransport.frame(0x4, 0, 0, ByteArray(0))) // SETTINGS
        server.write(GrpcTransport.frame(0x1, 0x4, 1, byteArrayOf(0x00))) // HEADERS
        server.write(GrpcTransport.frame(0x0, 0, 1, msg.copyOfRange(0, 8)))
        server.write(GrpcTransport.frame(0x0, 0, 1, msg.copyOfRange(8, msg.size)))
        server.write(GrpcTransport.frame(0x1, 0x5, 1, byteArrayOf(0x00))) // trailers
        val rawOut = ByteArrayOutputStream()
        val stream = GrpcTransport.connect(
            ByteArrayInputStream(server.toByteArray()), rawOut,
            authority = "ws.taptapapp.my.id", serviceName = "vmess-grpc",
        )
        val got = stream.input.readBytes()
        assertArrayEquals(payload, got)
    }

    @Test
    fun `write wraps payload in grpc message data frame`() {
        val rawOut = ByteArrayOutputStream()
        val stream = GrpcTransport.connect(
            ByteArrayInputStream(ByteArray(0)), rawOut,
            authority = "a.example.com", serviceName = "svc",
        )
        val before = rawOut.size()
        stream.output.write("abc".toByteArray())
        val frame = rawOut.toByteArray().copyOfRange(before, rawOut.size())
        // 9-byte h2 header + 5-byte grpc prefix + 3 payload
        assertEquals(9 + 5 + 3, frame.size)
        assertEquals(0x0, frame[3].toInt()) // DATA
        assertEquals(1, frame[8].toInt()) // stream 1
        assertEquals(3, frame[13].toInt()) // grpc length
        assertEquals("abc", String(frame.copyOfRange(14, 17), Charsets.US_ASCII))
    }
}
