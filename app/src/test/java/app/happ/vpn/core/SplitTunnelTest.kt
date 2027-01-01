package app.happ.vpn.core

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SplitTunnelTest {
    private val node = Node("edge", Protocol.VLESS, "203.0.113.1", 443, uuid = "11111111-1111-1111-1111-111111111111")
    private val profile = Profile("p", "p", ProfileType.LOCAL, listOf(node))
    private val uids = mapOf("app.one" to 10123, "app.two" to 10124)
    private fun config(settings: Settings) = ConfigBuilder.buildConfigJson(profile, settings, packageUids = uids)
    private fun rules(settings: Settings) = config(settings)["routing"]!!.jsonObject["rules"]!!.jsonArray.map { it.jsonObject }
            .filterNot { it["inboundTag"]?.jsonArray?.any { tag -> tag.jsonPrimitive.content == "dns-bootstrap" } == true }
    private fun settings() = Settings(splitTunnelEnabled = true, routingMode = RoutingMode.GLOBAL,
        packageMode = PackageMode.PROXY_ONLY, packages = listOf("app.one"),
        routeRules = listOf(RouteRule(domainSuffix = listOf("example.com"), target = RuleTarget.PROXY)))

    @Test fun appsBeforeSitesAndFinalDirect() {
        val rules = rules(settings())
        val appIndex = rules.indexOfFirst { "process" in it }
        val siteIndex = rules.indexOfFirst { "domain" in it }
        assertTrue(appIndex > rules.indexOfLast { it["port"]?.jsonPrimitive?.content == "53" })
        assertTrue(appIndex < siteIndex)
        assertEquals(listOf("10123"), rules[appIndex]["process"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("direct", rules.last()["outboundTag"]!!.jsonPrimitive.content)
        assertEquals(listOf("tun-in"), rules[appIndex]["inboundTag"]!!.jsonArray.map { it.jsonPrimitive.content })
    }
    @Test fun bypassAppsAndDefaultProxy() {
        val rules = rules(settings().copy(packageMode = PackageMode.BYPASS_ONLY))
        assertEquals("direct", rules.first { "process" in it }["outboundTag"]!!.jsonPrimitive.content)
        assertFalse(rules.last()["outboundTag"]?.jsonPrimitive?.content == "direct")
    }
    @Test fun disabledPreservesButDoesNotApplyPolicies() {
        val s = settings().copy(splitTunnelEnabled = false, splitTunnelDefault = RuleTarget.DIRECT)
        assertTrue(s.routeRules.isNotEmpty())
        assertFalse(rules(s).any { "process" in it || "domain" in it || it["outboundTag"]?.jsonPrimitive?.content == "direct" })
    }
    @Test fun defaultDirectWorksWithoutAppList() {
        val r = rules(settings().copy(packageMode = PackageMode.ALL, splitTunnelDefault = RuleTarget.DIRECT))
        assertFalse(r.any { "process" in it })
        assertEquals("direct", r.last()["outboundTag"]!!.jsonPrimitive.content)
    }
    @Test fun sharedUidsAreDeduplicated() {
        val s = settings().copy(packages = listOf("app.one", "app.one", "app.same"))
        val r = Routing.rules(s,"proxy",listOf("tun-in"),packageUids=mapOf("app.one" to 10123,"app.same" to 10123))
        assertEquals(1,r.first { "process" in it.jsonObject }.jsonObject["process"]!!.jsonArray.size)
    }
    @Test fun invalidUidNeverMatches() {
        val r = Routing.rules(settings(),"proxy",listOf("tun-in"),packageUids=mapOf("app.one" to -1))
        assertFalse(r.any { "process" in it.jsonObject })
    }
    @Test fun emptyAppListDoesNotTurnEverythingDirect() {
        val r = rules(settings().copy(packages=emptyList(),routeRules=emptyList()))
        assertFalse(r.any { "process" in it || it["outboundTag"]?.jsonPrimitive?.content == "direct" })
    }
    @Test fun routeOnlyRetainsDestinationForOwnerLookup() {
        val inbound = config(settings())["inbounds"]!!.jsonArray.first().jsonObject
        assertTrue(inbound["sniffing"]!!.jsonObject["routeOnly"]!!.jsonPrimitive.boolean)
    }
    @Test fun siteRulesEnableHttpTlsDetectionEvenIfOldSniffSettingOff() {
        val inbound = config(settings().copy(sniffEnabled=false))["inbounds"]!!.jsonArray.first().jsonObject
        val protocols = inbound["sniffing"]!!.jsonObject["destOverride"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue(protocols.containsAll(listOf("http","tls")))
    }
    @Test(expected = IllegalArgumentException::class) fun fakeDnsAndAppRulesAreRejectedRatherThanSilentlyMisrouted() {
        config(settings().copy(fakeIpEnabled=true))
    }
    @Test fun fakeDnsWithSitesOnlyStillSupported() {
        assertTrue(config(settings().copy(fakeIpEnabled=true,packageMode=PackageMode.ALL)).containsKey("fakedns"))
    }
    @Test fun proxyOnlyDefaultsDirectWithBalancerToo() {
        val r = Routing.rules(settings(),"group",listOf("tun-in"),true,uids).map { it.jsonObject }
        assertEquals("group", r.first { "process" in it }["balancerTag"]!!.jsonPrimitive.content)
        assertEquals("direct",r.last()["outboundTag"]!!.jsonPrimitive.content)
    }
    @Test fun inputNormalizesDomainsAndPorts() {
        assertEquals(listOf("example.com"),SiteRuleInput.domains("https://Example.com/path, *.example.com"))
        assertEquals("xn--e1afmkfd.xn--p1ai",SiteRuleInput.domain("пример.рф"))
        assertEquals(listOf("443","8000-8999"),SiteRuleInput.ports("443,8000:8999"))
        assertEquals(listOf("192.168.0.0/16"),SiteRuleInput.cidrs("192.168.0.0/16"))
    }
    @Test(expected = IllegalArgumentException::class) fun invalidPortRejected() { SiteRuleInput.ports("65536") }
    @Test(expected = IllegalArgumentException::class) fun invalidCidrRejected() { SiteRuleInput.cidrs("1.2.3.4/99") }
    @Test fun oldSettingsRemainEnabledAfterDecodeAndRoundTrip() {
        val json = Json { encodeDefaults=true }
        val s = json.decodeFromString<Settings>("""{"packageMode":"proxy_only","packages":["app.one"]}""")
        assertTrue(s.splitTunnelEnabled)
        assertEquals(s,json.decodeFromString<Settings>(json.encodeToString(Settings.serializer(),s)))
    }
}
