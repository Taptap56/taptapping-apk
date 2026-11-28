package com.taptap.ping

import com.taptap.ping.engine.data.ConfigType
import com.taptap.ping.engine.data.ProfileItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** v1.0.3: legacy single-template → account-list migration. */
class AccountsMigrationTest {

    @Test
    fun `legacy template with uuid seeds one account`() {
        val legacy = ProfileItem(
            remarks = "Taptap edukasi",
            configType = ConfigType.VMESS,
            address = "chat.sociomile.com",
            uuid = "11111111-2222-3333-4444-555555555555",
        )
        val seeded = Stores.seedFromLegacy(legacy)
        assertEquals(1, seeded.size)
        assertEquals(legacy.guid, seeded.first().guid)
    }

    @Test
    fun `legacy template with password seeds one account`() {
        val legacy = ProfileItem(
            configType = ConfigType.TROJAN,
            address = "example.com",
            password = "secret",
        )
        assertEquals(1, Stores.seedFromLegacy(legacy).size)
    }

    @Test
    fun `blank default template seeds nothing`() {
        assertTrue(Stores.seedFromLegacy(Stores.defaultTemplate()).isEmpty())
    }
}
