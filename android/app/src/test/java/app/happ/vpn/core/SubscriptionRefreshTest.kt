package app.happ.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Subscription refresh parsing: Xray JSON subscriptions must produce usable
 * display names. Panels emit outbounds whose tags are all the generic
 * "proxy"; those used to render as "proxy #2", "proxy #3". Real names live in
 * `remarks` — on the config, or on bare outbound objects — and must survive
 * verbatim so same-name nodes group into one card.
 */
class SubscriptionRefreshTest {

    private fun vlessOutbound(tag: String, server: String, port: Int = 443, remarks: String? = null) = """
        {"tag":"$tag","protocol":"vless","settings":{"vnext":[{"address":"$server","port":$port,
        "users":[{"id":"b831381d-6324-4d53-ad4f-8cda48b30811","encryption":"none"}]}]},
        "streamSettings":{"network":"tcp","security":"tls"}${remarks?.let { ",\"remarks\":\"$it\"" } ?: ""}}
    """.trimIndent()

    @Test
    fun xrayJsonDuplicatedProxyTagsBecomeServerPortNames() {
        val json = """{"outbounds":[${vlessOutbound("proxy", "1.1.1.1")},${vlessOutbound("proxy", "2.2.2.2")}]}"""
        val result = SubscriptionParser.parse(json)
        assertEquals(listOf("1.1.1.1:443", "2.2.2.2:443"), result.nodes.map { it.name })
    }

    @Test
    fun xrayJsonSingleGenericTagBecomesServerPortName() {
        val json = """{"outbounds":[${vlessOutbound("proxy", "1.1.1.1", 8443)}]}"""
        val result = SubscriptionParser.parse(json)
        assertEquals(listOf("1.1.1.1:8443"), result.nodes.map { it.name })
    }

    @Test
    fun xrayJsonRemarksAreUsedAsTheDisplayName() {
        val json = """{"remarks":"NL 1","outbounds":[${vlessOutbound("proxy", "1.1.1.1")}]}"""
        val result = SubscriptionParser.parse(json)
        assertEquals(listOf("NL 1"), result.nodes.map { it.name })
    }

    @Test
    fun xrayJsonBareOutboundsParses() {
        val json = """[${vlessOutbound("proxy", "1.1.1.1")},${vlessOutbound("proxy", "2.2.2.2")}]"""
        val result = SubscriptionParser.parse(json)
        assertEquals(listOf("1.1.1.1:443", "2.2.2.2:443"), result.nodes.map { it.name })
    }

    @Test
    fun xrayJsonArrayOfConfigsParses() {
        val json = """[{"remarks":"NL 1","outbounds":[${vlessOutbound("proxy", "1.1.1.1")}]},
            {"remarks":"DE 1","outbounds":[${vlessOutbound("proxy", "2.2.2.2")}]}]"""
        val result = SubscriptionParser.parse(json)
        assertEquals(listOf("NL 1", "DE 1"), result.nodes.map { it.name })
    }

    @Test
    fun xrayJsonBareOutboundRemarksAreUsedAsTheName() {
        // Panels that emit one bare outbound per server carry the name in the
        // outbound's own remarks; the Windows client reads it the same way.
        val json = """[${vlessOutbound("proxy", "1.1.1.1", remarks = "NL 1")},
            ${vlessOutbound("proxy", "2.2.2.2", remarks = "NL 1")}]"""
        val result = SubscriptionParser.parse(json)
        assertEquals(listOf("NL 1", "NL 1"), result.nodes.map { it.name })
        // Same name on two addresses -> one group with two addresses.
        val groups = groupNodes(result.nodes)
        assertEquals(1, groups.size)
        assertEquals(2, groups[0].nodes.size)
        assertTrue(groups[0].isMultiAddress)
    }

    @Test
    fun xrayJsonDuplicateRemarksAreKeptVerbatimForGrouping() {
        // One config, one remarks, several addresses: all keep the name so the
        // UI can group them under a single server card.
        val json = """{"remarks":"NL 1","outbounds":[${vlessOutbound("proxy", "1.1.1.1")},${vlessOutbound("proxy", "2.2.2.2")}]}"""
        val result = SubscriptionParser.parse(json)
        assertEquals(listOf("NL 1", "NL 1"), result.nodes.map { it.name })
        assertEquals(1, groupNodes(result.nodes).size)
    }

    @Test
    fun xrayJsonSkipsNonProxyOutbounds() {
        val json = """{"outbounds":[{"tag":"direct","protocol":"freedom"},
            ${vlessOutbound("proxy", "1.1.1.1")},{"tag":"block","protocol":"blackhole"}]}"""
        val result = SubscriptionParser.parse(json)
        assertEquals(1, result.nodes.size)
        assertEquals("1.1.1.1:443", result.nodes[0].name)
    }


    @Test
    fun xrayJsonKeepsMlkemEncryptionCertPinAndFinalMask() {
        // Panels may require ML-KEM VLESS encryption, pin the server cert, and
        // apply a Sudoku finalmask. Dropping any of them breaks the handshake
        // ("connects but no internet").
        val json = """{"remarks": "NL 1", "outbounds": [{"tag": "proxy", "protocol": "vless", "settings": {"vnext": [{"address": "1.1.1.1", "port": 443, "users": [{"id": "b831381d-6324-4d53-ad4f-8cda48b30811", "encryption": "mlkem768x25519plus.native.0rtt.KEY", "flow": "xtls-rprx-vision"}]}]}, "streamSettings": {"network": "tcp", "security": "tls", "tlsSettings": {"serverName": "www.gnu.org", "fingerprint": "firefox", "pinnedPeerCertSha256": "A1E08B18750B2DB852ADE6C1DDDC2E061BCE5D681D6A84E60A737AC8B20D3F73"}, "finalmask": {"tcp": [{"type": "sudoku", "settings": {"password": "pw"}}]}}}]}"""
        val result = SubscriptionParser.parse(json)
        assertEquals(1, result.nodes.size)
        val node = result.nodes[0]
        assertEquals("mlkem768x25519plus.native.0rtt.KEY", node.encryption)
        assertEquals("A1E08B18750B2DB852ADE6C1DDDC2E061BCE5D681D6A84E60A737AC8B20D3F73",
            node.tls?.pinnedPeerCertSha256)
        assertTrue(node.finalMask.contains("sudoku"))
        // And the generated config must carry all three through to the core.
        val profile = Profile(id = "p", name = "t", type = ProfileType.SUBSCRIPTION, nodes = listOf(node))
        val config = ConfigBuilder.buildConfigJson(profile, Settings())
        val outbound = config.arr("outbounds")!![0] as kotlinx.serialization.json.JsonObject
        // Android builder emits flat settings (address/port/id), not legacy vnext.
        val settings = outbound.obj("settings")!!
        assertEquals("mlkem768x25519plus.native.0rtt.KEY", settings.str("encryption"))
        val stream = outbound.obj("streamSettings")!!
        assertEquals("A1E08B18750B2DB852ADE6C1DDDC2E061BCE5D681D6A84E60A737AC8B20D3F73",
            stream.obj("tlsSettings")!!.str("pinnedPeerCertSha256"))
        assertTrue(stream.obj("finalmask") != null)
    }

    @Test
    fun parseRejectsContentWithoutProxyLinks() {
        try {
            SubscriptionParser.parse("not a subscription at all")
            fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("no supported proxy links"))
        }
    }
}
