package com.taptap.ping.engine.core.proto

import com.taptap.ping.engine.data.ProfileItem

/**
 * Plain socket ladder as a [LadderStream] — the non-SlowDNS branch
 * of TaptapNG's `SlowDnsTransport.open`, extracted so the protocol
 * clients don't need the DNSTT package. SlowDNS is out of scope for
 * TaptapPing v1: every entry here is a plain entry, so the ladder is
 * always the socket ladder (TCP → TLS → WS).
 */
object DirectTransport {
    fun open(item: ProfileItem, stats: SpeedStats? = null): LadderStream {
        val t = Transport.open(item, stats)
        return LadderStream(
            t.input,
            t.output,
            onClose = { t.close() },
            onHandshakeDone = {
                t.socket.soTimeout = 0
                Transport.clearWatchdogSocket()
            },
        )
    }
}
