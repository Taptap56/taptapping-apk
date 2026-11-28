package com.taptap.ping

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ResultFormatTest {

    private fun results() = listOf(
        CheckResult("104.17.3.81", CheckStatus.OK, 427),
        CheckResult("13.249.231.93", CheckStatus.OK, 120),
        CheckResult("104.16.107.96", CheckStatus.FAIL, stage = "TLS gagal"),
        CheckResult("www.udemy.com", CheckStatus.PENDING),
    )

    @Test
    fun `proxy-ok lines are fastest first with ms and proto`() {
        assertEquals(
            "13.249.231.93 120ms vmess\n104.17.3.81 427ms vmess\n",
            ResultFormat.proxyOkLines(results(), "vmess"),
        )
    }

    @Test
    fun `bare working entries are fastest first, one per line`() {
        assertEquals(
            "13.249.231.93\n104.17.3.81\n",
            ResultFormat.bareWorkingEntries(results()),
        )
    }

    @Test
    fun `proxy-fail lines list failures`() {
        assertEquals(
            "104.16.107.96 vmess-fail\n",
            ResultFormat.proxyFailLines(results(), "vmess"),
        )
    }

    @Test
    fun `empty results produce empty text`() {
        assertEquals("", ResultFormat.proxyOkLines(emptyList(), "vmess"))
        assertEquals("", ResultFormat.bareWorkingEntries(emptyList()))
        assertEquals("", ResultFormat.proxyFailLines(emptyList(), "vmess"))
    }
}
