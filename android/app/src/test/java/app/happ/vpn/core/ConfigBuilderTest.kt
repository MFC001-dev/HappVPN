package app.happ.vpn.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigBuilderTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun node(name: String, server: String, port: Int = 443) = Node(
        name = name,
        type = Protocol.VLESS,
        server = server,
        serverPort = port,
        uuid = "b831381d-6324-4d53-ad4f-8cda48b30811",
        flow = "xtls-rprx-vision",
        transport = TransportConfig(
            type = "xhttp", path = "/edge", mode = "packet-up",
            extra = "{\"scMaxEachPostBytes\":1000000}"
        ),
        tls = TlsConfig(
            enabled = true,
            serverName = "example.com",
            utls = "chrome",
            reality = RealityConfig(
                enabled = true,
                publicKey = "public-key",
                shortId = "abcd",
                spiderX = "/",
                postQuantumVerify = "pq-value"
            )
        )
    )

    private fun profile(nodes: List<Node>) = Profile("p1", "test", ProfileType.LOCAL, nodes)

    private fun config(settings: Settings, nodes: List<Node> = listOf(node("nl", "203.0.113.7"))): JsonObject =
        json.parseToJsonElement(ConfigBuilder.build(profile(nodes), settings)).jsonObject

    private fun outbounds(root: JsonObject): List<JsonObject> =
        root.getValue("outbounds").jsonArray.map { it.jsonObject }

    private fun rules(root: JsonObject): List<JsonObject> =
        root.getValue("routing").jsonObject.getValue("rules").jsonArray.map { it.jsonObject }

    @Test
    fun oneNodeBuildsValidXrayProtocolOutboundsAndCoreHelpers() {
        val root = config(Settings())
        assertEquals("warning", root.getValue("log").jsonObject.getValue("loglevel").jsonPrimitive.content)
        assertEquals(listOf("tun-in"), root.getValue("inbounds").jsonArray.map { it.jsonObject.getValue("tag").jsonPrimitive.content })
        assertEquals(listOf("happ-node-000000", "direct", "block", "dns-out"),
            outbounds(root).map { it.getValue("tag").jsonPrimitive.content })
        assertEquals("vless", outbounds(root).first().getValue("protocol").jsonPrimitive.content)
        assertEquals("freedom", outbounds(root)[1].getValue("protocol").jsonPrimitive.content)
        assertEquals("blackhole", outbounds(root)[2].getValue("protocol").jsonPrimitive.content)
        assertEquals("dns", outbounds(root)[3].getValue("protocol").jsonPrimitive.content)
        assertEquals("203.0.113.7", outbounds(root).first().getValue("settings").jsonObject.getValue("address").jsonPrimitive.content)
        assertEquals("b831381d-6324-4d53-ad4f-8cda48b30811", outbounds(root).first().getValue("settings").jsonObject.getValue("id").jsonPrimitive.content)
        assertEquals("xtls-rprx-vision", outbounds(root).first().getValue("settings").jsonObject.getValue("flow").jsonPrimitive.content)
        assertEquals("xhttp", outbounds(root).first().getValue("streamSettings").jsonObject.getValue("method").jsonPrimitive.content)
    }

    @Test
    fun realityXhttpAndTlsFieldsAreMappedToXraySchema() {
        val stream = outbounds(config(Settings())).first().getValue("streamSettings").jsonObject
        assertEquals("reality", stream.getValue("security").jsonPrimitive.content)
        val reality = stream.getValue("realitySettings").jsonObject
        assertEquals("example.com", reality.getValue("serverName").jsonPrimitive.content)
        assertEquals("public-key", reality.getValue("password").jsonPrimitive.content)
        assertEquals("abcd", reality.getValue("shortId").jsonPrimitive.content)
        assertEquals("/", reality.getValue("spiderX").jsonPrimitive.content)
        assertEquals("pq-value", reality.getValue("mldsa65Verify").jsonPrimitive.content)
        assertEquals("chrome", reality.getValue("fingerprint").jsonPrimitive.content)

        val xhttp = stream.getValue("xhttpSettings").jsonObject
        assertEquals("packet-up", xhttp.getValue("mode").jsonPrimitive.content)
        assertEquals("/edge", xhttp.getValue("path").jsonPrimitive.content)
        assertEquals(1_000_000, xhttp.getValue("extra").jsonObject.getValue("scMaxEachPostBytes").jsonPrimitive.content.toInt())
    }

    @Test
    fun runtimeTunFdAndAssetPathArePlacedInXrayRootEnv() {
        val root = ConfigBuilder.buildConfigJson(
            profile(listOf(node("nl", "203.0.113.7"))), Settings(),
            tunFd = 37, assetDirectory = "/data/user/0/app/files/xray", errorLogPath = "/data/user/0/app/files/xray/error.log"
        )
        val env = root.getValue("env").jsonObject
        assertEquals("37", env.getValue("xray.tun.fd").jsonPrimitive.content)
        assertEquals("/data/user/0/app/files/xray", env.getValue("XRAY_LOCATION_ASSET").jsonPrimitive.content)
        assertEquals("/data/user/0/app/files/xray/error.log", root.getValue("log").jsonObject.getValue("error").jsonPrimitive.content)
        val tun = root.getValue("inbounds").jsonArray.first().jsonObject
        assertEquals("tun", tun.getValue("protocol").jsonPrimitive.content)
        assertFalse(tun.containsKey("listen"))
        assertEquals("happvpn", tun.getValue("settings").jsonObject.getValue("name").jsonPrimitive.content)
    }

    @Test
    fun defaultBrowserDnsUsesDohAndIpv4OnlyWhenIpv6IsOff() {
        val root = config(Settings())
        val dns = root.getValue("dns").jsonObject
        assertEquals(listOf(DEFAULT_REMOTE_DNS), dns.getValue("servers").jsonArray.filterIsInstance<kotlinx.serialization.json.JsonPrimitive>().map { it.content })
        assertEquals("UseIPv4", dns.getValue("queryStrategy").jsonPrimitive.content)
    }

    @Test
    fun happDoHMetadataAddsResolverAndBootstrapHostOnlyWhenValid() {
        val p = profile(listOf(node("nl", "server.example"))).copy(
            type = ProfileType.SUBSCRIPTION,
            serverAddressResolveEnabled = true,
            serverAddressResolveDnsDomain = "https://common.dot.dns.yandex.net/dns-query",
            serverAddressResolveDnsIp = "77.88.8.8"
        )
        val dns = ConfigBuilder.buildConfigJson(p, Settings()).getValue("dns").jsonObject
        assertEquals(listOf("https://common.dot.dns.yandex.net/dns-query", DEFAULT_REMOTE_DNS),
            dns.getValue("servers").jsonArray.filterIsInstance<kotlinx.serialization.json.JsonPrimitive>().map { it.content })
        assertEquals("77.88.8.8", dns.getValue("hosts").jsonObject.getValue("common.dot.dns.yandex.net").jsonPrimitive.content)
        val outbound = ConfigBuilder.buildConfigJson(p, Settings()).getValue("outbounds").jsonArray.first().jsonObject
        assertEquals("ForceIPv4", outbound.getValue("streamSettings").jsonObject.getValue("sockopt").jsonObject.getValue("domainStrategy").jsonPrimitive.content)
    }

    @Test
    fun dnsAndStatsUseXrayStructure() {
        val root = config(Settings(remoteDns = "https://1.1.1.1/dns-query", enableIPv6 = true))
        val dns = root.getValue("dns").jsonObject
        assertEquals(listOf("https://1.1.1.1/dns-query"), dns.getValue("servers").jsonArray.filterIsInstance<kotlinx.serialization.json.JsonPrimitive>().map { it.content })
        assertEquals("UseIPv4", dns.getValue("queryStrategy").jsonPrimitive.content)
        assertEquals(ConfigBuilder.DNS_IN_TAG, dns.getValue("tag").jsonPrimitive.content)
        assertNotNull(root.getValue("stats").jsonObject)
        assertTrue(root.getValue("policy").jsonObject.getValue("system").jsonObject.getValue("statsOutboundUplink").jsonPrimitive.content.toBoolean())
        assertTrue(root.containsKey("metrics"))
        assertTrue(rules(root).any { it["inboundTag"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content == ConfigBuilder.DNS_IN_TAG })
    }

    @Test
    fun ipv4OnlyFakeDnsUsesAnIpv4OnlyQueryStrategy() {
        val root = config(Settings(fakeIpEnabled = true, enableIPv6 = false))
        assertEquals("UseIPv4", root.getValue("dns").jsonObject.getValue("queryStrategy").jsonPrimitive.content)
        assertTrue(root.getValue("fakedns") is JsonObject)
    }

    @Test
    fun fakeDnsIsAddedAndSniffingIncludesFakeDns() {
        val root = config(Settings(fakeIpEnabled = true, enableIPv6 = true, fakeIp4Range = "198.19.0.0/16"))
        assertTrue(root.getValue("fakedns") is JsonObject)
        assertEquals("198.19.0.0/16", root.getValue("fakedns").jsonObject.getValue("ipPool").jsonPrimitive.content)
        assertEquals(listOf("fakedns", DEFAULT_REMOTE_DNS), root.getValue("dns").jsonObject.getValue("servers").jsonArray.filterIsInstance<kotlinx.serialization.json.JsonPrimitive>().map { it.content })
        val sniffers = root.getValue("inbounds").jsonArray.first().jsonObject.getValue("sniffing").jsonObject
            .getValue("destOverride").jsonArray.map { it.jsonPrimitive.content }
        assertTrue(sniffers.contains("fakedns"))
        assertTrue(sniffers.contains("tls"))
    }

    @Test
    fun selectorModeKeepsARealSelectedOutboundFirst() {
        val nodes = listOf(node("nl", "203.0.113.7"), node("de", "203.0.113.8"))
        val root = ConfigBuilder.buildConfigJson(profile(nodes), Settings(groupMode = GroupMode.SELECTOR), "de")
        assertEquals("happ-node-000001", outbounds(root).first().getValue("tag").jsonPrimitive.content)
        assertFalse(root.getValue("routing").jsonObject.containsKey("balancers"))
        assertFalse(root.containsKey("observatory"))
        assertEquals("happ-node-000001", rules(root).first { it["inboundTag"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content == ConfigBuilder.DNS_IN_TAG }
            .getValue("outboundTag").jsonPrimitive.content)
    }

    @Test
    fun urlTestUsesXrayLeastPingBalancerAndObservatory() {
        val nodes = listOf(node("nl", "203.0.113.7"), node("de", "203.0.113.8"))
        val root = ConfigBuilder.buildConfigJson(
            profile(nodes), Settings(groupMode = GroupMode.URLTEST, urlTestIntervalSeconds = 60, urlTestUrl = "https://example.com/ping"), "de"
        )
        val routing = root.getValue("routing").jsonObject
        val balancer = routing.getValue("balancers").jsonArray.first().jsonObject
        assertEquals(ConfigBuilder.GROUP_TAG, balancer.getValue("tag").jsonPrimitive.content)
        assertEquals(listOf("happ-node-000000", "happ-node-000001"), balancer.getValue("selector").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("happ-node-000001", balancer.getValue("fallbackTag").jsonPrimitive.content)
        assertEquals("leastPing", balancer.getValue("strategy").jsonObject.getValue("type").jsonPrimitive.content)
        val observatory = root.getValue("observatory").jsonObject
        assertEquals("https://example.com/ping", observatory.getValue("probeURL").jsonPrimitive.content)
        assertEquals("60s", observatory.getValue("probeInterval").jsonPrimitive.content)
        assertTrue(rules(root).any { it["balancerTag"]?.jsonPrimitive?.content == ConfigBuilder.GROUP_TAG })
        assertFalse(outbounds(root).any { it["tag"]?.jsonPrimitive?.content == ConfigBuilder.GROUP_TAG })
    }

    @Test
    fun dnsPortRulesAndRoutingModesKeepTheirTargets() {
        val root = config(Settings(routingMode = RoutingMode.BYPASS_PRIVATE))
        val dnsRules = rules(root).filter { it["port"]?.jsonPrimitive?.content == "53" }
        assertEquals(2, dnsRules.size)
        assertTrue(dnsRules.all { it["outboundTag"]?.jsonPrimitive?.content == Routing.DNS_TAG })
        val privateRule = rules(root).first { it["ip"] != null && it["outboundTag"]?.jsonPrimitive?.content == "direct" }
        assertEquals("direct", privateRule.getValue("outboundTag").jsonPrimitive.content)
        assertTrue(privateRule.getValue("ip").jsonArray.map { it.jsonPrimitive.content }.contains("192.168.0.0/16"))

        val global = rules(config(Settings(routingMode = RoutingMode.GLOBAL)))
        assertFalse(global.any { it["outboundTag"]?.jsonPrimitive?.content == Routing.DIRECT_TAG && it["inboundTag"]?.jsonArray?.any { tag -> tag.jsonPrimitive.content == "dns-bootstrap" } != true })
    }

    @Test
    fun bypassCnUsesXrayBuiltinGeodataNotSingBoxRuleSets() {
        val root = config(Settings(routingMode = RoutingMode.BYPASS_CN))
        val rule = rules(root).first { it["domain"] != null || it["ip"]?.jsonArray?.any { item -> item.jsonPrimitive.content == "geoip:cn" } == true }
        assertTrue(rule.getValue("ip").jsonArray.map { it.jsonPrimitive.content }.contains("geoip:cn"))
        assertTrue(rule.getValue("domain").jsonArray.map { it.jsonPrimitive.content }.contains("geosite:cn"))
        assertFalse(root.getValue("routing").jsonObject.containsKey("rule_set"))
        assertTrue(Routing.requiresGeoData(Settings(routingMode = RoutingMode.BYPASS_CN)))
    }

    @Test
    fun customRulesAreXrayFieldRulesAndProxyCanTargetBalancer() {
        val rule = RouteRule(
            name = "custom", domainSuffix = listOf("example.com"), port = listOf("443", "8000-8999"),
            target = RuleTarget.PROXY
        ).toJson("happ-selector", proxyUsesBalancer = true)!!
        assertEquals(listOf("domain:example.com"), rule.getValue("domain").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("443,8000-8999", rule.getValue("port").jsonPrimitive.content)
        assertEquals(ConfigBuilder.GROUP_TAG, rule.getValue("balancerTag").jsonPrimitive.content)
        assertFalse(rule.containsKey("outboundTag"))
        assertEquals("custom", rule.getValue("ruleTag").jsonPrimitive.content)
    }

    @Test
    fun shareInboundsUseXrayHttpAndSocksSchemas() {
        val root = config(Settings(httpShareEnabled = true, socksShareEnabled = true, shareUser = "happ", sharePassword = "pw"))
        val inbounds = root.getValue("inbounds").jsonArray.map { it.jsonObject }
        assertEquals(listOf("tun-in", "http-in", "socks-in"), inbounds.map { it.getValue("tag").jsonPrimitive.content })
        val http = inbounds[1]
        assertEquals("http", http.getValue("protocol").jsonPrimitive.content)
        val httpUser = http.getValue("settings").jsonObject.getValue("users").jsonArray.first().jsonObject
        assertEquals("happ", httpUser.getValue("user").jsonPrimitive.content)
        assertEquals("pw", httpUser.getValue("pass").jsonPrimitive.content)
        val socks = inbounds[2].getValue("settings").jsonObject
        assertEquals("password", socks.getValue("auth").jsonPrimitive.content)
        assertTrue(socks.getValue("udp").jsonPrimitive.content.toBoolean())
        assertEquals("socks", inbounds[2].getValue("protocol").jsonPrimitive.content)
    }

    @Test
    fun transportValidationRejectsObsoleteQuicAndMalformedXhttpExtra() {
        val base = node("test", "203.0.113.1")
        assertTrue(runCatching { ConfigBuilder.outboundFor(base.copy(transport = TransportConfig(type = "quic"))) }.isFailure)
        assertTrue(runCatching { ConfigBuilder.outboundFor(base.copy(transport = TransportConfig(type = "xhttp", extra = "{"))) }.isFailure)
    }
}
