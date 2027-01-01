package app.happ.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HappDnsMetadataTest {
    @Test fun readsHappDoHSettingsFromSubscriptionComments() {
        val parsed = SubscriptionParser.parse("""#server-address-resolve-enable: 1
#server-address-resolve-dns-domain: https://common.dot.dns.yandex.net/dns-query
#server-address-resolve-dns-ip: 77.88.8.8
vless://b831381d-6324-4d53-ad4f-8cda48b30811@example.org:443?security=tls&sni=example.org#Test""")
        assertTrue(parsed.serverAddressResolveEnabled)
        assertEquals("https://common.dot.dns.yandex.net/dns-query", parsed.serverAddressResolveDnsDomain)
        assertEquals("77.88.8.8", parsed.serverAddressResolveDnsIp)
    }

    @Test fun responseHeadersOverrideBodyAndInvalidBootstrapIsIgnored() {
        val parsed = SubscriptionParser.parse("""#server-address-resolve-enable: 1
#server-address-resolve-dns-domain: https://body.example/dns-query
#server-address-resolve-dns-ip: not-an-ip
vless://b831381d-6324-4d53-ad4f-8cda48b30811@example.org:443#Test""", mapOf(
            "server-address-resolve-dns-domain" to listOf("https://header.example/dns-query")
        ))
        assertFalse(parsed.serverAddressResolveEnabled)
        assertEquals("https://header.example/dns-query", parsed.serverAddressResolveDnsDomain)
    }
}
