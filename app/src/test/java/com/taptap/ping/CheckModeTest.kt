package com.taptap.ping

import com.taptap.ping.engine.data.ConfigType
import com.taptap.ping.engine.data.ProfileItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CheckModeTest {

    private fun template() = ProfileItem(
        remarks = "Taptap edukasi",
        configType = ConfigType.VMESS,
        address = "chat.sociomile.com",
        port = 443,
        uuid = "11111111-2222-3333-4444-555555555555",
        network = "ws",
        host = "chat.sociomile.com",
        path = "/vmess",
        tls = true,
        sni = "chat.sociomile.com",
        fingerprint = "chrome",
    )

    @Test
    fun `WS mode uses the item as the address`() {
        val c = candidateFor(template(), CheckMode.WS, "104.17.3.81")
        assertEquals("104.17.3.81", c.address)
        assertEquals("chat.sociomile.com", c.sni)
        assertFalse(c.oneringEnabled)
    }

    @Test
    fun `Onering mode hides the bug, address and SNI stay real`() {
        val c = candidateFor(template(), CheckMode.ONERING, "support.zoom.us")
        assertEquals("chat.sociomile.com", c.address)
        assertEquals("chat.sociomile.com", c.sni)
        assertTrue(c.oneringEnabled)
        assertEquals("support.zoom.us", c.oneringBug)
        assertEquals("chat.sociomile.com", c.host)
    }

    @Test
    fun `SNI mode sends the item as SNI, address stays real`() {
        val c = candidateFor(template(), CheckMode.SNI, "live.iflix.com")
        assertEquals("chat.sociomile.com", c.address)
        assertEquals("live.iflix.com", c.sni)
        assertFalse(c.oneringEnabled)
    }

    @Test
    fun `real domain falls back from address to sni to host`() {
        assertEquals("chat.sociomile.com", realDomainOf(template()))
        assertEquals("sni.example.com", realDomainOf(template().copy(address = "", sni = "sni.example.com")))
        assertEquals("host.example.com", realDomainOf(template().copy(address = "", sni = "", host = "host.example.com")))
        assertEquals("", realDomainOf(template().copy(address = "", sni = "", host = "")))
    }

    private fun grpcTemplate() = ProfileItem(
        remarks = "taptapapp-vmess-grpc-tls",
        configType = ConfigType.VMESS,
        address = "43.163.110.196",
        port = 2097,
        uuid = "11111111-2222-3333-4444-555555555555",
        network = "grpc",
        host = "ws.taptapapp.my.id",
        authority = "ws.taptapapp.my.id",
        serviceName = "vmess-grpc",
        mode = "gun",
        tls = true,
        sni = "ws.taptapapp.my.id",
    )

    @Test
    fun `grpc template accepted in SNI and Onering, authority becomes the item`() {
        assertNull(modeError(grpcTemplate(), CheckMode.SNI))
        assertNull(modeError(grpcTemplate(), CheckMode.ONERING))
        val sni = candidateFor(grpcTemplate(), CheckMode.SNI, "r1---sn-x.googlevideo.com")
        assertEquals("43.163.110.196", sni.address)
        assertEquals(2097, sni.port)
        assertEquals("r1---sn-x.googlevideo.com", sni.sni)
        assertEquals("r1---sn-x.googlevideo.com", sni.authority)
        assertEquals("vmess-grpc", sni.serviceName)
        assertTrue(sni.tls)
        val one = candidateFor(grpcTemplate(), CheckMode.ONERING, "support.zoom.us")
        assertEquals("43.163.110.196", one.address)
        assertEquals("ws.taptapapp.my.id", one.sni)
        assertEquals("support.zoom.us", one.authority)
        assertEquals("support.zoom.us", one.oneringBug)
        assertEquals("vmess-grpc", one.serviceName)
        val ws = candidateFor(grpcTemplate(), CheckMode.WS, "104.17.3.81")
        assertEquals("104.17.3.81", ws.address)
        assertEquals("ws.taptapapp.my.id", ws.authority)
        assertEquals("vmess-grpc", ws.serviceName)
    }

    @Test
    fun `Onering and SNI require TLS ws and a real domain`() {
        assertNull(modeError(template(), CheckMode.ONERING))
        assertNull(modeError(template(), CheckMode.SNI))
        assertNull(modeError(template(), CheckMode.WS))
        assertEquals(
            "Mode Onering butuh TLS=1 di akun",
            modeError(template().copy(tls = false), CheckMode.ONERING),
        )
        assertEquals(
            "Mode SNI butuh network ws atau grpc di akun",
            modeError(template().copy(network = "tcp"), CheckMode.SNI),
        )
        assertEquals(
            "Domain asli (address/sni/host) kosong — isi akun dulu",
            modeError(template().copy(address = "", sni = "", host = ""), CheckMode.ONERING),
        )
        assertEquals(
            "Mode Onering hanya untuk VMess/VLESS/Trojan",
            modeError(template().copy(configType = ConfigType.SHADOWSOCKS), CheckMode.ONERING),
        )
    }
}
