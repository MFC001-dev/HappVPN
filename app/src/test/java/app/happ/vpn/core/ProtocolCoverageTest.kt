package app.happ.vpn.core

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import java.io.File

class ProtocolCoverageTest {
    private val host = "edge.example.test"
    @Test fun hy2AndHysteria2WithTlsAndSalamanderRoundTrip() {
        for (scheme in listOf("hy2", "hysteria2")) {
            val node = ShareLinkParser.parse("$scheme://test%2Bauth@$host:443/?sni=host.example.test&obfs=salamander&obfs-password=fixture#Hy2")
            assertEquals(Protocol.HYSTERIA2, node.type)
            assertEquals("test+auth", node.password)
            assertEquals("host.example.test", node.tls?.serverName)
            val config = ConfigBuilder.outboundFor(node)
            assertEquals("hysteria", config.str("protocol"))
            assertEquals(2, config.obj("settings")!!["version"]!!.jsonPrimitive.int)
            val stream = config.obj("streamSettings")!!
            assertEquals("hysteria", stream.str("method"))
            assertEquals("test+auth", stream.obj("hysteriaSettings")!!.str("auth"))
            assertEquals("tls", stream.str("security"))
            assertEquals("fixture", stream.obj("finalmask")!!.arr("udp")!!.first().jsonObject.obj("settings")!!.str("password"))
            val encoded = ShareLinkParser.parse(ShareLinkEncoder.encode(node))
            assertEquals(node.password, encoded.password)
            assertEquals(ConfigBuilder.JSON.parseToJsonElement(node.finalMask), ConfigBuilder.JSON.parseToJsonElement(encoded.finalMask))
            val imported = ProfileAdapter.decode("{\"outbounds\":[$config]}").first().nodes.first()
            assertEquals(node.password, imported.password)
            assertEquals(node.type, imported.type)
        }
        assertNull(ShareLinkParser.tryParse("hysteria://test@$host:443"))
        assertNull(ShareLinkParser.tryParse("hy2://test@$host:443?obfs=salamander"))
        assertNull(ShareLinkParser.tryParse("hy2://test@$host:443?obfs=unknown"))
    }

    @Test fun httpHttpsAndSocks5WithOptionalAuthenticationRoundTrip() {
        for (scheme in listOf("http", "https", "socks5")) {
            val node = ShareLinkParser.parse("$scheme://user:p%40ss@$host:1234#Proxy")
            val config = ConfigBuilder.outboundFor(node)
            assertEquals(if (scheme == "socks5") "socks" else "http", config.str("protocol"))
            assertEquals("user", config.obj("settings")!!.str("user"))
            assertEquals("p@ss", config.obj("settings")!!.str("pass"))
            assertEquals(if (scheme == "https") "tls" else "none", config.obj("streamSettings")!!.str("security"))
            assertEquals(node, ShareLinkParser.parse(ShareLinkEncoder.encode(node)))
            val imported = SubscriptionParser.parse("[$config]").nodes.first()
            assertEquals("user", imported.username)
            assertEquals("p@ss", imported.password)
            val noAuth = ShareLinkParser.parse("$scheme://$host")
            assertFalse(ConfigBuilder.outboundFor(noAuth).obj("settings")!!.containsKey("user"))
        }
        assertEquals(80, ShareLinkParser.parse("http://$host").serverPort)
        assertEquals(1080, ShareLinkParser.parse("socks5://$host").serverPort)
        assertNull(ShareLinkParser.tryParse("https://$host/subscription"))
    }

    @Test fun xhttpAliasAndModeAndLegacyShadowsocks() {
        val n = ShareLinkParser.parse("vless://b831381d-6324-4d53-ad4f-8cda48b30811@$host:443?type=httpx&mode=packet-up&path=%2Fx&security=tls#XHTTP")
        assertEquals("packet-up", ConfigBuilder.outboundFor(n).obj("streamSettings")!!.obj("xhttpSettings")!!.str("mode"))
        assertEquals("packet-up", ShareLinkParser.parse(ShareLinkEncoder.encode(n)).transport?.mode)
        val legacy = Base64.getEncoder().encodeToString("aes-128-gcm:fixture@$host:8388".toByteArray())
        assertEquals("fixture", ShareLinkParser.parse("ss://$legacy#SS").password)
        assertEquals("p@ss", ShareLinkParser.parse("ss://aes-128-gcm:p%40ss@$host:8388#SS").password)
    }

    @Test fun subscriptionAndPortableProfileContainEveryNewProtocol() {
        val links = listOf("hy2://auth@$host:443", "http://user:pass@$host:8080", "socks5://$host:1080")
        val nodes = SubscriptionParser.parse(Base64.getEncoder().encodeToString(links.joinToString("\n").toByteArray())).nodes
        assertEquals(listOf(Protocol.HYSTERIA2, Protocol.HTTP, Protocol.SOCKS), nodes.map { it.type })
        val p = Profile("parity", "fixture", ProfileType.LOCAL, nodes)
        assertEquals(nodes, ProfileAdapter.decode(ProfileAdapter.encode(listOf(p))).first().nodes)
        val config = ConfigBuilder.buildConfigJson(p.copy(nodes = listOf(nodes[1])), Settings(remoteDns = "8.8.8.8"))
        assertEquals("tcp://8.8.8.8", config.obj("dns")!!.arr("servers")!!.last().jsonPrimitive.content)
    }

    @Test fun exportNativeConfigurationFixtures() {
        val out = File("../verification/configs").apply { mkdirs() }
        val links = mapOf("hy2" to "hy2://fixture@$host:443", "hy2-salamander" to "hy2://fixture@$host:443?obfs=salamander&obfs-password=fixture", "http" to "http://user:fixture@$host:8080", "https" to "https://user:fixture@$host:443", "socks5" to "socks5://user:fixture@$host:1080")
        for ((name, link) in links) {
            val node = ShareLinkParser.parse(link)
            File(out, "$name.json").writeText(ConfigBuilder.build(Profile("fixture", name, ProfileType.LOCAL, listOf(node)), Settings()))
        }
    }
}
