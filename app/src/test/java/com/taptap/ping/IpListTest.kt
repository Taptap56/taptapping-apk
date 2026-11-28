package com.taptap.ping

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IpListTest {

    @Test
    fun `parse strips comments, ips header, dash prefix, dedupes, keeps order`() {
        val text = """
            # TaptapPing — daftar IP
            ips:
              - 104.17.3.81
              - www.udemy.com # edukasi
              - 104.17.3.81
              - 13.249.231.93

              - cdn.appsflyer.com
        """.trimIndent()
        val (valid, invalid) = IpList.parse(text)
        assertEquals(
            listOf("104.17.3.81", "www.udemy.com", "13.249.231.93", "cdn.appsflyer.com"),
            valid,
        )
        assertTrue(invalid.isEmpty())
    }

    @Test
    fun `parse reports invalid lines instead of dropping silently`() {
        val (valid, invalid) = IpList.parse("104.17.3.81\nnot an entry!!\n256.1.1.1\n")
        assertEquals(listOf("104.17.3.81"), valid)
        assertEquals(listOf("not an entry!!", "256.1.1.1"), invalid)
    }

    @Test
    fun `isValid accepts IPv4 and hostnames only`() {
        assertTrue(IpList.isValid("104.17.3.81"))
        assertTrue(IpList.isValid("support.zoom.us"))
        assertFalse(IpList.isValid("999.1.1.1"))
        assertFalse(IpList.isValid("has space.com"))
        assertFalse(IpList.isValid(""))
    }

    @Test
    fun `toText is one entry per line`() {
        assertEquals("104.17.3.81\nwww.udemy.com\n", IpList.toText(listOf("104.17.3.81", "www.udemy.com")))
        assertEquals("", IpList.toText(emptyList()))
    }

    @Test
    fun `toYaml matches the Magisk ips yaml form`() {
        val yaml = IpList.toYaml(listOf("104.17.3.81"))
        assertTrue(yaml.contains("ips:\n"))
        assertTrue(yaml.contains("  - 104.17.3.81\n"))
    }
}
