package com.taptap.ping.engine.core.proto

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Minimal HTTP/2 + gRPC client for Xray gRPC transport (gun mode),
 * written from scratch — no OkHttp, to keep the APK small.
 * v1.0.9 (TaptapPing): lets the checker use a VMess/VLESS gRPC
 * account as its template. One dial = one HTTP/2 stream (id 1) to
 * POST /<serviceName>/Tun (or /TunMulti when the account mode is
 * "multi"), :authority = the account authority (the checker
 * replaces it with the bug/SNI being checked), content-type
 * application/grpc. Stream bytes ride as gRPC messages
 * (5-byte prefix: compressed flag + big-endian length) inside
 * HTTP/2 DATA frames, exactly like xray-core's grpc transport.
 *
 * Deliberately small: HPACK encoding is literal-without-indexing
 * (no Huffman, no dynamic table); incoming header blocks are not
 * decoded (only DATA payload is delivered; trailers end the
 * stream). Flow control: we advertise a 1 MiB initial window and
 * top up connection + stream windows as DATA is consumed, so a
 * probe-sized exchange never stalls. Server SETTINGS/PING are
 * handled (PING is ACKed); WINDOW_UPDATE from the server is
 * tracked only coarsely — writes are probe-sized.
 */
object GrpcTransport {

    private const val PREFACE = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"
    private const val MAX_FRAME = 16 * 1024 * 1024
    private const val INITIAL_WINDOW = 1024 * 1024

    // HTTP/2 frame types
    private const val F_DATA = 0x0
    private const val F_HEADERS = 0x1
    private const val F_SETTINGS = 0x4
    private const val F_PING = 0x6
    private const val F_GOAWAY = 0x7
    private const val F_WINDOW_UPDATE = 0x8
    private const val F_CONTINUATION = 0x9

    private const val FLAG_END_STREAM = 0x1
    private const val FLAG_END_HEADERS = 0x4
    private const val FLAG_PADDED = 0x8
    private const val FLAG_PRIORITY = 0x20
    private const val FLAG_ACK = 0x1

    class GrpcStream internal constructor(
        rawIn: InputStream,
        rawOut: OutputStream,
    ) {
        private val writeLock = Any()
        val input: InputStream = GrpcInputStream(rawIn, rawOut, writeLock)
        val output: OutputStream = GrpcOutputStream(rawOut, writeLock)
    }

    /** gRPC path for [serviceName]; multi mode uses TunMulti (xray-core). */
    fun grpcPath(serviceName: String, mode: String): String {
        val svc = serviceName.trim().trim('/')
        val method = if (mode.equals("multi", ignoreCase = true)) "TunMulti" else "Tun"
        return "/$svc/$method"
    }

    fun connect(
        rawIn: InputStream,
        rawOut: OutputStream,
        authority: String,
        serviceName: String,
        mode: String = "gun",
        tls: Boolean = true,
    ): GrpcStream {
        require(serviceName.isNotBlank()) { "gRPC serviceName kosong" }
        val out = ByteArrayOutputStream()
        out.write(PREFACE.toByteArray(Charsets.US_ASCII))
        // SETTINGS: INITIAL_WINDOW_SIZE = 1 MiB.
        out.write(frame(F_SETTINGS, 0, 0, settingsPayload()))
        // HEADERS (END_HEADERS, no END_STREAM): the gRPC call.
        val headers = headerBlock(authority, grpcPath(serviceName, mode), tls)
        out.write(frame(F_HEADERS, FLAG_END_HEADERS, 1, headers))
        rawOut.write(out.toByteArray())
        rawOut.flush()
        return GrpcStream(rawIn, rawOut)
    }

    private fun settingsPayload(): ByteArray {
        // id 0x3 = INITIAL_WINDOW_SIZE
        return byteArrayOf(0x00, 0x03,
            (INITIAL_WINDOW ushr 24).toByte(), (INITIAL_WINDOW ushr 16).toByte(),
            (INITIAL_WINDOW ushr 8).toByte(), INITIAL_WINDOW.toByte())
    }

    internal fun frame(type: Int, flags: Int, streamId: Int, payload: ByteArray): ByteArray {
        val b = ByteArray(9 + payload.size)
        b[0] = (payload.size ushr 16).toByte()
        b[1] = (payload.size ushr 8).toByte()
        b[2] = payload.size.toByte()
        b[3] = type.toByte()
        b[4] = flags.toByte()
        b[5] = (streamId ushr 24).toByte()
        b[6] = (streamId ushr 16).toByte()
        b[7] = (streamId ushr 8).toByte()
        b[8] = streamId.toByte()
        payload.copyInto(b, 9)
        return b
    }

    /** HPACK literal-without-indexing, new name (0x00) fields only. */
    internal fun headerBlock(authority: String, path: String, tls: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        fun field(name: String, value: String) {
            out.write(0x00)
            writeHpackString(out, name)
            writeHpackString(out, value)
        }
        field(":method", "POST")
        field(":scheme", if (tls) "https" else "http")
        field(":path", path)
        if (authority.isNotBlank()) field(":authority", authority)
        field("content-type", "application/grpc")
        field("user-agent", "grpc-go/1.64.0")
        field("te", "trailers")
        return out.toByteArray()
    }

    private fun writeHpackString(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        // No Huffman (H bit 0), 7-bit prefix length.
        var len = bytes.size
        if (len < 127) {
            out.write(len)
        } else {
            out.write(127)
            len -= 127
            while (len >= 128) {
                out.write((len % 128) + 128)
                len /= 128
            }
            out.write(len)
        }
        out.write(bytes)
    }

    /** One gRPC message: 5-byte prefix + payload, in one DATA frame. */
    internal fun dataFrame(payload: ByteArray, offset: Int, length: Int): ByteArray {
        val msg = ByteArray(5 + length)
        msg[0] = 0 // not compressed
        msg[1] = (length ushr 24).toByte()
        msg[2] = (length ushr 16).toByte()
        msg[3] = (length ushr 8).toByte()
        msg[4] = length.toByte()
        payload.copyInto(msg, 5, offset, offset + length)
        return frame(F_DATA, 0, 1, msg)
    }

    private class GrpcOutputStream(
        private val rawOut: OutputStream,
        private val writeLock: Any,
    ) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len == 0) return
            synchronized(writeLock) {
                var pos = off
                var left = len
                while (left > 0) {
                    val n = minOf(left, 16 * 1024)
                    rawOut.write(dataFrame(b, pos, n))
                    pos += n
                    left -= n
                }
                rawOut.flush()
            }
        }

        override fun flush() {
            synchronized(writeLock) { rawOut.flush() }
        }

        override fun close() {
            // Half-close: empty DATA with END_STREAM. The socket
            // itself is owned by Transport.OpenStream.
            synchronized(writeLock) {
                runCatching {
                    rawOut.write(frame(F_DATA, FLAG_END_STREAM, 1, ByteArray(0)))
                    rawOut.flush()
                }
            }
        }
    }

    private class GrpcInputStream(
        private val rawIn: InputStream,
        private val rawOut: OutputStream,
        private val writeLock: Any,
    ) : InputStream() {
        // Decoded stream bytes waiting for the reader.
        private var buf = ByteArray(0)
        private var bufPos = 0
        // Partial gRPC message reassembly across DATA frames.
        private var msgBuf = ByteArray(0)
        private var ended = false

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (bufPos >= buf.size) {
                if (ended) return -1
                if (!pumpFrame()) return -1
            }
            val n = minOf(len, buf.size - bufPos)
            buf.copyInto(b, off, bufPos, bufPos + n)
            bufPos += n
            return n
        }

        override fun available(): Int = buf.size - bufPos

        /**
         * Read one HTTP/2 frame. Returns false at end of stream.
         * DATA payloads are de-framed from gRPC messages into [buf].
         */
        private fun pumpFrame(): Boolean {
            val header = readFully(9) ?: run { ended = true; return false }
            val length = ((header[0].toInt() and 0xFF) shl 16) or
                ((header[1].toInt() and 0xFF) shl 8) or (header[2].toInt() and 0xFF)
            if (length > MAX_FRAME) throw IOException("gRPC frame terlalu besar: $length")
            val type = header[3].toInt() and 0xFF
            val flags = header[4].toInt() and 0xFF
            val streamId = ((header[5].toInt() and 0x7F) shl 24) or
                ((header[6].toInt() and 0xFF) shl 16) or
                ((header[7].toInt() and 0xFF) shl 8) or (header[8].toInt() and 0xFF)
            val payload = if (length == 0) ByteArray(0) else
                readFully(length) ?: throw EOFException("gRPC frame terputus")
            when (type) {
                F_DATA -> {
                    if (streamId == 1) {
                        var data = payload
                        if (flags and FLAG_PADDED != 0 && data.isNotEmpty()) {
                            val pad = data[0].toInt() and 0xFF
                            data = data.copyOfRange(1, maxOf(1, data.size - pad))
                        }
                        if (data.isNotEmpty()) {
                            msgBuf += data
                            drainMessages()
                            topUpWindows(data.size)
                        }
                    }
                    if (flags and FLAG_END_STREAM != 0) ended = true
                }
                F_HEADERS, F_CONTINUATION -> {
                    // Response headers / trailers: not decoded. A
                    // HEADERS with END_STREAM is trailers-only
                    // (call rejected) or the end of a finished call.
                    if (flags and FLAG_END_STREAM != 0) ended = true
                }
                F_SETTINGS -> {
                    if (flags and FLAG_ACK == 0) {
                        synchronized(writeLock) {
                            runCatching {
                                rawOut.write(frame(F_SETTINGS, FLAG_ACK, 0, ByteArray(0)))
                                rawOut.flush()
                            }
                        }
                    }
                }
                F_PING -> {
                    if (flags and FLAG_ACK == 0) {
                        synchronized(writeLock) {
                            runCatching {
                                rawOut.write(frame(F_PING, FLAG_ACK, 0, payload))
                                rawOut.flush()
                            }
                        }
                    }
                }
                F_GOAWAY -> ended = true
                else -> Unit // WINDOW_UPDATE etc: nothing to do
            }
            return bufPos < buf.size || !ended
        }

        /** Move complete gRPC messages from [msgBuf] into [buf]. */
        private fun drainMessages() {
            val out = ByteArrayOutputStream()
            var pos = 0
            while (msgBuf.size - pos >= 5) {
                val len = ((msgBuf[pos + 1].toInt() and 0xFF) shl 24) or
                    ((msgBuf[pos + 2].toInt() and 0xFF) shl 16) or
                    ((msgBuf[pos + 3].toInt() and 0xFF) shl 8) or
                    (msgBuf[pos + 4].toInt() and 0xFF)
                if (len < 0 || len > MAX_FRAME) throw IOException("gRPC message terlalu besar: $len")
                if (msgBuf.size - pos - 5 < len) break
                out.write(msgBuf, pos + 5, len)
                pos += 5 + len
            }
            msgBuf = msgBuf.copyOfRange(pos, msgBuf.size)
            if (out.size() > 0) {
                buf = out.toByteArray()
                bufPos = 0
            }
        }

        private fun topUpWindows(n: Int) {
            val inc = byteArrayOf(
                (n ushr 24).toByte(), (n ushr 16).toByte(),
                (n ushr 8).toByte(), n.toByte(),
            )
            synchronized(writeLock) {
                runCatching {
                    rawOut.write(frame(F_WINDOW_UPDATE, 0, 0, inc))
                    rawOut.write(frame(F_WINDOW_UPDATE, 0, 1, inc))
                    rawOut.flush()
                }
            }
        }

        private fun readFully(n: Int): ByteArray? {
            val b = ByteArray(n)
            var pos = 0
            while (pos < n) {
                val r = rawIn.read(b, pos, n - pos)
                if (r < 0) return if (pos == 0) null else b.copyOf(pos)
                pos += r
            }
            return b
        }
    }
}
