package app.happ.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsMigrationTest {
    @Test
    fun oldDefaultUdpDnsMovesToDohOnUpgrade() {
        assertEquals(DEFAULT_REMOTE_DNS, Settings(remoteDns = "1.1.1.1").withDnsTransportUpgrade().remoteDns)
    }

    @Test
    fun customResolverChoiceIsPreservedOnUpgrade() {
        val settings = Settings(remoteDns = "https://dns.quad9.net/dns-query")
        assertEquals(settings.remoteDns, settings.withDnsTransportUpgrade().remoteDns)
        assertEquals("8.8.8.8", Settings(remoteDns = "8.8.8.8").withDnsTransportUpgrade().remoteDns)
    }
}
