package app.happ.vpn.core

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DesktopParityTest {
    private val first = Node(name = "NL", type = Protocol.VLESS, server = "203.0.113.1", serverPort = 443, uuid = "test")
    private val second = first.copy(name = "DE", server = "203.0.113.2")
    private val profile = Profile(id = "p", name = "test", type = ProfileType.LOCAL, nodes = listOf(first, second))

    @Test
    fun manualSelectionIsTheFirstXrayOutbound() {
        val root = ConfigBuilder.buildConfigJson(profile, Settings(groupMode = GroupMode.SELECTOR), second.tag)
        val outbounds = root.getValue("outbounds").jsonArray.map { it.jsonObject }
        assertEquals(ConfigBuilder.urlTestOutboundTag(1), outbounds.first()["tag"]?.jsonPrimitive?.content)
        assertFalse(root.getValue("routing").jsonObject.containsKey("balancers"))
    }

    @Test
    fun automaticSelectionUsesLeastPingBalancer() {
        val root = ConfigBuilder.buildConfigJson(profile, Settings(groupMode = GroupMode.URLTEST), second.tag)
        val balancer = root.getValue("routing").jsonObject.getValue("balancers").jsonArray.first().jsonObject
        assertEquals("leastPing", balancer.getValue("strategy").jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals(ConfigBuilder.urlTestOutboundTag(1), balancer.getValue("fallbackTag").jsonPrimitive.content)
        assertTrue(root.containsKey("observatory"))
    }

    @Test
    fun importsLegacyWindowsProfile() {
        val legacy = """{"id":"legacy","name":"NL","type":"subscription","subscriptionUrl":"https://example.invalid/sub","nodes":[{"name":"NL","type":"vless","server":"203.0.113.1","serverPort":443,"uuid":"test"}]}"""
        val profiles = ProfileAdapter.decode(legacy)
        assertEquals("203.0.113.1", profiles.single().nodes.single().server)
        assertEquals("https://example.invalid/sub", profiles.single().subscriptionUrl)
        assertEquals(profiles, ProfileAdapter.decode(ProfileAdapter.encode(profiles)))
    }

    @Test
    fun importsRawXrayOutboundConfig() {
        val raw = """{
          "inbounds": [],
          "outbounds": [{
            "tag": "edge",
            "protocol": "vless",
            "settings": {"address":"198.51.100.8","port":443,"id":"11111111-1111-1111-1111-111111111111","encryption":"none"},
            "streamSettings": {"method":"xhttp","security":"tls","tlsSettings":{"serverName":"example.com"},"xhttpSettings":{"path":"/x","mode":"stream-one"}}
          }]
        }"""
        val node = ProfileAdapter.decode(raw).single().nodes.single()
        assertEquals("edge", node.name)
        assertEquals("198.51.100.8", node.server)
        assertEquals("xhttp", node.transport?.type)
        assertEquals("stream-one", node.transport?.mode)
        assertEquals("example.com", node.tls?.serverName)
    }

    @Test
    fun bootstrapAcceptsOnlyIpLiterals() {
        listOf("1.1.1.1", "8.8.8.8", "2001:4860:4860::8888", "::1").forEach { assertTrue(it, DnsInput.isIpLiteral(it)) }
        listOf("", "example.com", "https://1.1.1.1/dns-query", "999.1.1.1", "1.2.3", "1.1.1.1:53", "a:b:c", " 1.1.1.1").forEach { assertFalse(it, DnsInput.isIpLiteral(it)) }
    }
}
