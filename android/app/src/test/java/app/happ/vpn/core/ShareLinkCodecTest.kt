package app.happ.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round trip: Node -> share link -> Node. */
class ShareLinkCodecTest {

    @Test
    fun vlessRealityOverWebsocketKeepsEveryField() {
        val node = Node(
            name = "nl-amsterdam-01",
            type = Protocol.VLESS,
            server = "203.0.113.7",
            serverPort = 443,
            uuid = "b831381d-6324-4d53-ad4f-8cda48b30811",
            flow = "xtls-rprx-vision",
            tls = TlsConfig(
                enabled = true,
                serverName = "cdn.example.com",
                alpn = listOf("h2", "http/1.1"),
                utls = "chrome",
                reality = RealityConfig(enabled = true, publicKey = "xLc3P1sR7v9oPg==", shortId = "abcd")
            ),
            transport = TransportConfig(
                type = "websocket",
                host = listOf("cdn.example.com"),
                path = "/ws",
                headers = mapOf("Host" to "cdn.example.com")
            ),
            multiplex = MultiplexConfig(enabled = true, protocol = "h2mux", maxConnections = 8, padding = true)
        )

        val link = ShareLinkEncoder.encode(node)
        assertTrue(link.startsWith("vless://b831381d-6324-4d53-ad4f-8cda48b30811@203.0.113.7:443?"))
        assertTrue(link.contains("security=reality"))
        assertTrue(link.contains("type=ws"))
        assertTrue(link.endsWith("#nl-amsterdam-01"))

        val back = ShareLinkParser.parse(link)
        assertEquals(Protocol.VLESS, back.type)
        assertEquals(node.server, back.server)
        assertEquals(node.serverPort, back.serverPort)
        assertEquals(node.uuid, back.uuid)
        assertEquals(node.flow, back.flow)
        assertEquals(node.name, back.name)

        assertNotNull(back.tls)
        assertEquals("cdn.example.com", back.tls?.serverName)
        assertEquals(listOf("h2", "http/1.1"), back.tls?.alpn)
        assertEquals("chrome", back.tls?.utls)
        assertEquals("xLc3P1sR7v9oPg==", back.tls?.reality?.publicKey)
        assertEquals("abcd", back.tls?.reality?.shortId)

        assertEquals("ws", back.transport?.type)
        assertEquals("/ws", back.transport?.path)
        assertEquals("cdn.example.com", back.transport?.headers?.get("Host"))

        assertEquals(true, back.multiplex?.enabled)
        assertEquals(8, back.multiplex?.maxConnections)
        assertEquals(true, back.multiplex?.padding)

    }

    @Test
    fun trojanWithTlsAndNoTransport() {
        val node = Node(
            name = "trojan-1",
            type = Protocol.TROJAN,
            server = "trojan.example.com",
            serverPort = 8443,
            password = "p@ss word",
            tls = TlsConfig(enabled = true, serverName = "trojan.example.com")
        )

        val link = ShareLinkEncoder.encode(node)
        assertTrue(link.startsWith("trojan://p%40ss%20word@trojan.example.com:8443?"))
        assertTrue(link.contains("type=tcp"))

        val back = ShareLinkParser.parse(link)
        assertEquals(Protocol.TROJAN, back.type)
        assertEquals("p@ss word", back.password)
        assertEquals("trojan.example.com", back.server)
        assertEquals(8443, back.serverPort)
        assertEquals(true, back.tls?.enabled)
        assertNull(back.transport)
    }

    @Test
    fun shadowsocksWithPluginRestoresCredentials() {
        val node = Node(
            name = "ss-1",
            type = Protocol.SHADOWSOCKS,
            server = "ss.example.com",
            serverPort = 8388,
            method = "aes-128-gcm",
            password = "secret",
            plugin = "obfs-local",
            pluginOpts = "obfs=http;obfs-host=example.com",
            network = listOf("tcp", "udp")
        )

        val link = ShareLinkEncoder.encode(node)
        assertTrue(link.startsWith("ss://"))
        assertTrue(link.contains("plugin=obfs-local"))
        assertTrue(link.contains("#ss-1"))

        val back = ShareLinkParser.parse(link)
        assertEquals(Protocol.SHADOWSOCKS, back.type)
        assertEquals("aes-128-gcm", back.method)
        assertEquals("secret", back.password)
        assertEquals("obfs-local", back.plugin)
        assertEquals(listOf("tcp", "udp"), back.network)
    }

    @Test
    fun vmessJsonPayloadIsBase64AndRebuildsNode() {
        val node = Node(
            name = "vmess-ws",
            type = Protocol.VMESS,
            server = "vmess.example.com",
            serverPort = 443,
            uuid = "9c1e1f95-3e0c-4b4e-9a4b-3f52bb35cbcb",
            security = "auto",
            tls = TlsConfig(enabled = true, serverName = "vmess.example.com"),
            transport = TransportConfig(
                type = "ws",
                host = listOf("vmess.example.com"),
                path = "/vm",
                headers = mapOf("Host" to "vmess.example.com")
            )
        )

        val link = ShareLinkEncoder.encode(node)
        assertTrue(link.startsWith("vmess://"))

        val back = ShareLinkParser.parse(link)
        assertEquals(Protocol.VMESS, back.type)
        assertEquals(node.uuid, back.uuid)
        assertEquals(node.server, back.server)
        assertEquals(443, back.serverPort)
        assertEquals("ws", back.transport?.type)
        assertEquals("/vm", back.transport?.path)
        assertEquals("vmess.example.com", back.transport?.headers?.get("Host"))
        assertEquals("tls", if (back.tls?.enabled == true) "tls" else "none")
    }

    @Test
    fun wholeProfileEncodesOneLinkPerNode() {
        val profile = Profile(
            id = "p1",
            name = "sub",
            type = ProfileType.SUBSCRIPTION,
            nodes = listOf(
                Node(name = "a", type = Protocol.VLESS, server = "1.1.1.1", serverPort = 443, uuid = "u1"),
                Node(name = "b", type = Protocol.TROJAN, server = "2.2.2.2", serverPort = 443, password = "pw")
            )
        )

        val lines = ShareLinkEncoder.encode(profile).split("\n")
        assertEquals(2, lines.size)
        assertEquals(Protocol.VLESS, ShareLinkParser.parse(lines[0]).type)
        assertEquals(Protocol.TROJAN, ShareLinkParser.parse(lines[1]).type)
    }

    @Test(expected = IllegalArgumentException::class)
    fun encoderRejectsBadPort() {
        ShareLinkEncoder.encode(Node(name = "x", type = Protocol.VLESS, server = "1.1.1.1", serverPort = 70000, uuid = "u"))
    }
}
