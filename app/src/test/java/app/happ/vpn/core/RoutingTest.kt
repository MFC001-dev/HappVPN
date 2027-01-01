package app.happ.vpn.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val nodes = listOf(
        Node("nl", Protocol.VLESS, "203.0.113.7", 443, uuid = "uuid-nl"),
        Node("de", Protocol.VLESS, "203.0.113.8", 443, uuid = "uuid-de")
    )
    private val profile = Profile("p1", "test", ProfileType.LOCAL, nodes)

    private fun config(settings: Settings, useGroup: Boolean = false): JsonObject =
        json.parseToJsonElement(ConfigBuilder.build(profile, settings)).jsonObject

    private fun rules(settings: Settings, useGroup: Boolean = false): List<JsonObject> =
        config(settings, useGroup).getValue("routing").jsonObject.getValue("rules").jsonArray.map { it.jsonObject }
            .filterNot { it["inboundTag"]?.jsonArray?.any { tag -> tag.jsonPrimitive.content == "dns-bootstrap" } == true }

    @Test
    fun globalModeDoesNotCreateDirectBypassRules() {
        val routingRules = rules(Settings(routingMode = RoutingMode.GLOBAL))
        assertFalse(routingRules.any { it["outboundTag"]?.jsonPrimitive?.content == Routing.DIRECT_TAG })
    }

    @Test
    fun bypassPrivateUsesExplicitXrayIpMatchers() {
        val rule = rules(Settings(routingMode = RoutingMode.BYPASS_PRIVATE))
            .first { it["ip"] != null && it["outboundTag"]?.jsonPrimitive?.content == "direct" }
        assertEquals("direct", rule.getValue("outboundTag").jsonPrimitive.content)
        assertTrue(rule.getValue("ip").jsonArray.map { it.jsonPrimitive.content }
            .containsAll(listOf("10.0.0.0/8", "127.0.0.0/8", "192.168.0.0/16", "fc00::/7")))
    }

    @Test
    fun bypassLanUsesBroadLanCidrs() {
        val rule = rules(Settings(routingMode = RoutingMode.BYPASS_LAN)).first { it["ip"] != null && it["outboundTag"]?.jsonPrimitive?.content == "direct" }
        val cidrs = rule.getValue("ip").jsonArray.map { it.jsonPrimitive.content }
        assertTrue(cidrs.containsAll(listOf("100.64.0.0/10", "224.0.0.0/4", "ff00::/8")))
    }

    @Test
    fun bypassCnAddsNativeGeositeAndGeoipMatches() {
        val settings = Settings(routingMode = RoutingMode.BYPASS_CN)
        val rule = rules(settings).first { rule ->
            rule["domain"]?.jsonArray?.any { it.jsonPrimitive.content == "geosite:cn" } == true
        }
        assertEquals("direct", rule.getValue("outboundTag").jsonPrimitive.content)
        assertEquals(listOf("geosite:cn"), rule.getValue("domain").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("geoip:cn"), rule.getValue("ip").jsonArray.map { it.jsonPrimitive.content })
        assertTrue(Routing.requiresGeoData(settings))
        assertFalse(config(settings).getValue("routing").jsonObject.containsKey("rule_set"))
    }

    @Test
    fun legacyBypassFlagStillMapsToGlobal() {
        assertEquals(RoutingMode.GLOBAL, Settings(bypassLan = false).effectiveRoutingMode)
        assertEquals(RoutingMode.BYPASS_PRIVATE, Settings(bypassLan = true).effectiveRoutingMode)
        assertFalse(rules(Settings(bypassLan = false)).any { it["outboundTag"]?.jsonPrimitive?.content == "direct" })
    }

    @Test
    fun dnsPacketRulesCoverUdpTcpAndEnabledInbounds() {
        val settings = Settings(httpShareEnabled = true, socksShareEnabled = true)
        val dnsRules = rules(settings).filter { it["port"]?.jsonPrimitive?.content == "53" }
        assertEquals(6, dnsRules.size)
        assertTrue(dnsRules.all { it["outboundTag"]?.jsonPrimitive?.content == Routing.DNS_TAG })
        assertEquals(setOf("tun-in", "http-in", "socks-in"), dnsRules.mapNotNull {
            it["inboundTag"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content
        }.toSet())
        assertEquals(setOf("tcp", "udp"), dnsRules.mapNotNull { it["network"]?.jsonPrimitive?.content }.toSet())
    }

    @Test
    fun xrayDnsUpstreamUsesSelectedProxyOrBalancer() {
        val selected = ConfigBuilder.buildConfigJson(profile, Settings(groupMode = GroupMode.SELECTOR), "de")
            .getValue("routing").jsonObject.getValue("rules").jsonArray.map { it.jsonObject }
            .first { it["inboundTag"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content == ConfigBuilder.DNS_IN_TAG }
        assertEquals("happ-node-000001", selected.getValue("outboundTag").jsonPrimitive.content)

        val automatic = ConfigBuilder.buildConfigJson(profile, Settings(groupMode = GroupMode.URLTEST))
            .getValue("routing").jsonObject.getValue("rules").jsonArray.map { it.jsonObject }
            .first { it["inboundTag"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content == ConfigBuilder.DNS_IN_TAG }
        assertEquals(ConfigBuilder.GROUP_TAG, automatic.getValue("balancerTag").jsonPrimitive.content)
        assertFalse(automatic.containsKey("outboundTag"))
    }

    @Test
    fun userRulesComeBeforeBuiltinBypassRules() {
        val routingRules = rules(Settings(
            routingMode = RoutingMode.BYPASS_PRIVATE,
            routeRules = listOf(RouteRule(name = "ads", domainKeyword = listOf("ads"), target = RuleTarget.REJECT))
        ))
        val userIndex = routingRules.indexOfFirst { it["ruleTag"]?.jsonPrimitive?.content == "ads" }
        val bypassIndex = routingRules.indexOfFirst { it["ip"] != null && it["outboundTag"]?.jsonPrimitive?.content == "direct" }
        assertTrue(userIndex >= 0)
        assertTrue(bypassIndex > userIndex)
        assertEquals("keyword:ads", routingRules[userIndex].getValue("domain").jsonArray.first().jsonPrimitive.content)
        assertEquals("block", routingRules[userIndex].getValue("outboundTag").jsonPrimitive.content)
    }

    @Test
    fun portRangesUseXrayCommaSeparatedPortString() {
        val rule = RouteRule(port = listOf("443", "8000-8999", "bad", "70000", "65535-1"), target = RuleTarget.DIRECT).toJson("proxy")!!
        assertEquals("443,8000-8999", rule.getValue("port").jsonPrimitive.content)
        assertEquals("direct", rule.getValue("outboundTag").jsonPrimitive.content)
    }

    @Test
    fun emptyInvalidOrUnsupportedInverseRulesAreDropped() {
        assertNull(RouteRule(name = "empty", target = RuleTarget.REJECT).toJson("proxy"))
        assertNull(RouteRule(port = listOf("nonsense"), target = RuleTarget.REJECT).toJson("proxy"))
        assertNull(RouteRule(domain = listOf("example.com"), enabled = false).toJson("proxy"))
        assertNull(RouteRule(domainSuffix = listOf("example.com"), invert = true).toJson("proxy"))
        assertNull(RouteRule(port = listOf("443"), invert = true).toJson("proxy"))
    }

    @Test
    fun singleIpInverseUsesXraysSupportedNegation() {
        val rule = RouteRule(ipCidr = listOf("10.0.0.0/8"), invert = true, target = RuleTarget.REJECT).toJson("proxy")!!
        assertEquals(listOf("!10.0.0.0/8"), rule.getValue("ip").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun customGeodataTagsAreConvertedToXrayGeositeAndGeoip() {
        val rule = RouteRule(
            ruleSet = listOf("geosite:category-ads-all", "geoip:private"), target = RuleTarget.REJECT
        ).toJson("proxy")!!
        assertEquals(listOf("geosite:category-ads-all"), rule.getValue("domain").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("geoip:private"), rule.getValue("ip").jsonArray.map { it.jsonPrimitive.content })
        assertTrue(Routing.requiresGeoData(Settings(routeRules = listOf(RouteRule(ruleSet = listOf("geosite:category-ads-all"))))))
    }

    @Test
    fun oldSrsRuleSetsAreNotSilentlyTreatedAsXrayGeodata() {
        val settings = Settings(
            ruleSets = listOf(RuleSet(tag = "ads", url = "https://example.com/ads.srs")),
            routeRules = listOf(RouteRule(ruleSet = listOf("ads"), target = RuleTarget.REJECT))
        )
        assertTrue(ConfigBuilder.unsupportedRuleSetTags(settings).contains("ads"))
        assertNull(settings.routeRules.single().toJson("proxy"))
    }
}
