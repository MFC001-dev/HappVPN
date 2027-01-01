package app.happ.vpn.core

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class IPv4OnlyTest {
    private val node = Node(name="fixture",type=Protocol.VLESS,server="edge.example.test",serverPort=443,
        uuid="b831381d-6324-4d53-ad4f-8cda48b30811",tls=TlsConfig(enabled=true,serverName="example.test"))
    private val profile=Profile(id="ipv4",name="fixture",type=ProfileType.LOCAL,nodes=listOf(node))
    private fun config(settings:Settings=Settings())=ConfigBuilder.buildConfigJson(profile,settings)
    private fun outbound(c:JsonObject,tag:String)=c["outbounds"]!!.jsonArray.map { it.jsonObject }.first { it["tag"]!!.jsonPrimitive.content==tag }
    @Test fun legacyPreferenceDoesNotReactivateIPv6OrModifyStoredSettings() {
        val old=Settings(enableIPv6=true,tunAddress6="invalid-unused")
        assertFalse(IPv4Only.runtimeSettings(old).enableIPv6);assertTrue(old.enableIPv6)
        assertEquals(listOf(old.tunAddress4),config(old)["inbounds"]!!.jsonArray.first().jsonObject["settings"]!!.jsonObject["gateway"]!!.jsonArray.map { it.jsonPrimitive.content })
    }
    @Test fun allProxyNodesForceServerAndTargetIPv4() {
        config()["outbounds"]!!.jsonArray.map { it.jsonObject }.filter { it["protocol"]!!.jsonPrimitive.content=="vless" }.forEach {
            assertEquals("ForceIPv4",it["targetStrategy"]!!.jsonPrimitive.content)
            assertEquals("ForceIPv4",it["streamSettings"]!!.jsonObject["sockopt"]!!.jsonObject["domainStrategy"]!!.jsonPrimitive.content)
        }
    }
    @Test fun directForcesIPv4WithoutFallback() { assertEquals("ForceIPv4",outbound(config(),Routing.DIRECT_TAG)["settings"]!!.jsonObject["domainStrategy"]!!.jsonPrimitive.content) }
    @Test fun dnsIsIPv4AndReturnsEmptyAAAA() {
        val c=config(Settings(enableIPv6=true));assertEquals("UseIPv4",c["dns"]!!.jsonObject["queryStrategy"]!!.jsonPrimitive.content)
        val r=outbound(c,ConfigBuilder.DNS_OUT_TAG)["settings"]!!.jsonObject["rules"]!!.jsonArray.first().jsonObject
        assertEquals("28",r["qType"]!!.jsonPrimitive.content);assertEquals("return",r["action"]!!.jsonPrimitive.content);assertEquals(0,r["rCode"]!!.jsonPrimitive.int)
    }
    @Test fun fakeDnsHasOnlyIPv4EvenWithImportedFlag() {
        val fake=config(Settings(enableIPv6=true,fakeIpEnabled=true))["fakedns"]!!.jsonObject
        assertEquals("198.18.0.0/15",fake["ipPool"]!!.jsonPrimitive.content)
    }
    @Test fun explicitIPv6ServersAndDnsAreRejected() {
        for(v in listOf("2001:db8::1","[2001:db8::1]","https://[2001:db8::1]/dns-query")) {
            try { IPv4Only.rejectIPv6Endpoint(v,"fixture");fail("accepted IPv6") } catch(e:IllegalArgumentException) { assertTrue(e.message!!.contains("IPv4-only")) }
        }
        try { ConfigBuilder.outboundFor(node.copy(server="2001:db8::1"));fail() } catch(_:IllegalArgumentException) {}
    }
    @Test fun inactiveIPv6NodeDoesNotBreakSelectedIPv4OrEraseSubscription() {
        val p=profile.copy(nodes=listOf(node,node.copy(name="ipv6",server="2001:db8::1")))
        val c=ConfigBuilder.buildConfigJson(p,Settings())
        assertEquals(1,c["outbounds"]!!.jsonArray.count { it.jsonObject["protocol"]!!.jsonPrimitive.content=="vless" })
        assertEquals(2,p.nodes.size)
    }
    @Test fun invalidTunAndFakePoolDoNotBecomeIPv6Addresses() {
        for(v in listOf("fdfe::1/64","1.2.3.4/64","example.test/30","1.2.3.4/30/1")) {
            try { IPv4Only.tunAddress(v);fail("accepted $v") } catch(_:IllegalArgumentException) {}
        }
    }
    @Test fun ipv6GuardPrecedesUidAndSiteRules() {
        val s=Settings(splitTunnelEnabled=true,packageMode=PackageMode.PROXY_ONLY,packages=listOf("browser"),routeRules=listOf(RouteRule(domainSuffix=listOf("example.test"),target=RuleTarget.PROXY)))
        val c=ConfigBuilder.buildConfigJson(profile,s,packageUids=mapOf("browser" to 12345));val r=c["routing"]!!.jsonObject["rules"]!!.jsonArray
        assertEquals("::/0",r.first().jsonObject["ip"]!!.jsonArray.first().jsonPrimitive.content)
        assertTrue(r.any { "process" in it.jsonObject });assertTrue(r.any { "domain" in it.jsonObject })
    }
    @Test fun bootstrapIsSeparateFromProxiedDnsAndKeepsNamesOutOfFakeDns() {
        val c=config(Settings(remoteDns="https://dns.example.test/dns-query",fakeIpEnabled=true))
        val servers=c["dns"]!!.jsonObject["servers"]!!.jsonArray.filterIsInstance<JsonObject>()
        assertTrue(servers.any { it["domains"]!!.jsonArray.any { d->d.jsonPrimitive.content=="full:edge.example.test" } })
        assertTrue(servers.all { it["tag"]!!.jsonPrimitive.content=="dns-bootstrap" && it["finalQuery"]!!.jsonPrimitive.boolean })
        assertTrue(c["routing"]!!.jsonObject["rules"]!!.jsonArray.any { it.jsonObject["inboundTag"]?.jsonArray?.any { t->t.jsonPrimitive.content=="dns-bootstrap" }==true && it.jsonObject["outboundTag"]?.jsonPrimitive?.content==Routing.DIRECT_TAG })
    }
    @Test fun incompatibleFakeDnsUidRulesStillFailExplicitly() {
        try { config(Settings(fakeIpEnabled=true,splitTunnelEnabled=true,packageMode=PackageMode.PROXY_ONLY,packages=listOf("browser")));fail() } catch(e:IllegalArgumentException) { assertTrue(e.message!!.contains("Fake-IP")) }
    }
    @Test fun vpnServiceDoesNotAllowIpv6BypassOrConfigureIpv6() {
        val source=File("src/main/java/app/happ/vpn/service/BoxService.kt").readText().lineSequence().filterNot { it.trim().startsWith("//") }.joinToString("\n")
        assertFalse(source.contains("builder.allowFamily(OsConstants.AF_INET6)"));assertFalse(source.contains("builder.addRoute(\"::\""))
        assertFalse(source.contains("builder.addAddress(ipv6"));assertTrue(source.contains("IPv4Only.runtimeSettings"))
    }
    @Test fun exportGeneratedNativeValidationFixtures() {
        val out=File("../verification/configs").apply { mkdirs() }
        val cases=linkedMapOf("default" to Settings(),"legacy-ipv6" to Settings(enableIPv6=true),"fake" to Settings(fakeIpEnabled=true),
            "site-direct" to Settings(splitTunnelEnabled=true,routeRules=listOf(RouteRule(domainSuffix=listOf("example.test"),target=RuleTarget.DIRECT))),
            "default-direct" to Settings(splitTunnelEnabled=true,splitTunnelDefault=RuleTarget.DIRECT),
            "uid" to Settings(splitTunnelEnabled=true,packageMode=PackageMode.PROXY_ONLY,packages=listOf("browser")),
            "doh-domain" to Settings(remoteDns="https://dns.example.test/dns-query"),
            "sharing" to Settings(httpShareEnabled=true,socksShareEnabled=true),"cn" to Settings(routingMode=RoutingMode.BYPASS_CN))
        cases.forEach { (name,s)->File(out,"$name.json").writeText(ConfigBuilder.build(profile,s,packageUids=mapOf("browser" to 12345))) }
        for(type in listOf(Protocol.VMESS,Protocol.TROJAN,Protocol.SHADOWSOCKS)) {
            val n=node.copy(type=type,password="fixture",method="aes-128-gcm")
            File(out,"${type.name.lowercase()}.json").writeText(ConfigBuilder.build(profile.copy(nodes=listOf(n)),Settings()))
        }
    }
}
