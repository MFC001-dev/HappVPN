package app.happ.vpn.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Happ-style proxy mode: what is allowed to skip the tunnel. */
enum class RoutingMode {
    @SerialName("global") GLOBAL,
    @SerialName("bypass_private") BYPASS_PRIVATE,
    @SerialName("bypass_lan") BYPASS_LAN,
    @SerialName("bypass_cn") BYPASS_CN;

    val usesCnRuleSets: Boolean get() = this == BYPASS_CN
}

/** Which apps go through the Android VpnService TUN. */
enum class PackageMode {
    @SerialName("all") ALL,
    @SerialName("proxy_only") PROXY_ONLY,
    @SerialName("bypass_only") BYPASS_ONLY
}

/** How a multi-node profile picks a server. */
enum class GroupMode {
    @SerialName("urltest") URLTEST,
    @SerialName("selector") SELECTOR
}

/** Where a custom routing rule sends traffic. */
enum class RuleTarget {
    @SerialName("proxy") PROXY,
    @SerialName("direct") DIRECT,
    @SerialName("reject") REJECT
}

/** A user-defined Xray routing rule, matched before the built-in bypass rules. */
@Serializable
data class RouteRule(
    val name: String = "",
    val domain: List<String> = emptyList(),
    val domainSuffix: List<String> = emptyList(),
    val domainKeyword: List<String> = emptyList(),
    val ipCidr: List<String> = emptyList(),
    /** Exact ports and/or ranges such as `["443", "8000-8999"]`. */
    val port: List<String> = emptyList(),
    val protocol: List<String> = emptyList(),
    /** Xray geodata tags such as `geosite:cn` or `geoip:private`. */
    val ruleSet: List<String> = emptyList(),
    val invert: Boolean = false,
    val target: RuleTarget = RuleTarget.DIRECT,
    val enabled: Boolean = true
) {
    val isEmpty: Boolean
        get() = domain.isEmpty() && domainSuffix.isEmpty() && domainKeyword.isEmpty() &&
            ipCidr.isEmpty() && port.isEmpty() && protocol.isEmpty() && ruleSet.isEmpty()

    fun summary(): String = buildString {
        fun part(label: String, values: List<String>) {
            if (values.isEmpty()) return
            if (isNotEmpty()) append(" · ")
            append(label).append(' ').append(values.joinToString(","))
        }
        part("domain", domain)
        part("suffix", domainSuffix)
        part("keyword", domainKeyword)
        part("cidr", ipCidr)
        part("port", port)
        part("proto", protocol)
        part("geo", ruleSet)
        if (isEmpty) append("пустое правило")
        if (invert) append(" · инвертировать")
    }

    /** Xray `routing.rules` JSON. Unsupported `.srs`-only rules are omitted, never misrouted. */
    fun toJson(proxyTag: String, proxyUsesBalancer: Boolean = false): JsonObject? {
        if (!enabled) return null
        val fields = linkedMapOf<String, List<String>>()
        val domains = buildList {
            domain.mapTo(this) { xrayDomain(it, "full") }
            domainSuffix.mapTo(this) { xrayDomain(it, "domain") }
            domainKeyword.mapTo(this) { xrayDomain(it, "keyword") }
            ruleSet.mapNotNullTo(this) { xrayGeoTag(it) }
        }.filter { it.isNotBlank() }.distinct()
        if (domains.isNotEmpty()) fields["domain"] = domains

        val ips = buildList {
            ipCidr.mapTo(this) { it.trim() }
            ruleSet.mapNotNullTo(this) { xrayGeoIpTag(it) }
        }.filter { it.isNotBlank() }.distinct()
        if (ips.isNotEmpty()) fields["ip"] = ips

        val (exactPorts, ranges) = splitPorts(port)
        val ports = (exactPorts.map(Int::toString) + ranges.map { it.replace(':', '-') }).distinct()
        val portExpression = ports.takeIf { it.isNotEmpty() }?.joinToString(",")
        val protocols = protocol.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
        if (protocols.isNotEmpty()) fields["protocol"] = protocols
        if (fields.isEmpty() && portExpression == null) return null

        // Xray's inverse form is defined for IP matchers only. Skip unsupported inversions
        // rather than changing their meaning silently.
        if (invert) {
            if (portExpression != null) return null
            val onlyField = fields.entries.singleOrNull()
            if (onlyField == null || onlyField.key != "ip" || onlyField.value.size != 1) return null
            fields[onlyField.key] = listOf("!${onlyField.value.single()}")
        }

        return buildJsonObject {
            fields.forEach { (key, values) -> put(key, stringArray(values)) }
            if (portExpression != null) put("port", portExpression)
            when (target) {
                RuleTarget.PROXY -> if (proxyUsesBalancer) put("balancerTag", proxyTag) else put("outboundTag", proxyTag)
                RuleTarget.DIRECT -> put("outboundTag", Routing.DIRECT_TAG)
                RuleTarget.REJECT -> put("outboundTag", Routing.BLOCK_TAG)
            }
            if (name.isNotBlank()) put("ruleTag", name.trim())
        }
    }

    private fun xrayDomain(value: String, kind: String): String {
        val text = value.trim()
        if (text.isEmpty()) return ""
        if (text.startsWith("geosite:") || text.startsWith("regexp:") || text.startsWith("keyword:") ||
            text.startsWith("domain:") || text.startsWith("full:") || text.startsWith("dotless:")) return text
        return "$kind:$text"
    }

    private fun xrayGeoTag(tag: String): String? = when (val value = tag.trim()) {
        Routing.GEOSITE_CN_TAG -> "geosite:cn"
        else -> value.takeIf { it.startsWith("geosite:") }
    }

    private fun xrayGeoIpTag(tag: String): String? = when (val value = tag.trim()) {
        Routing.GEOIP_CN_TAG -> "geoip:cn"
        else -> value.takeIf { it.startsWith("geoip:") }
    }
}

/** Legacy sing-box `.srs` metadata retained for backup compatibility; not loaded by Xray. */
@Serializable
data class RuleSet(
    val tag: String = "",
    val url: String = "",
    val format: String = "binary",
    val updateIntervalHours: Int = 168
) {
    val isUsable: Boolean get() = tag.isNotBlank() && url.isNotBlank()
}

/** Xray routing and platform-TUN helper rules. */
object Routing {
    const val DEFAULT_FAKEIP4 = "198.18.0.0/15"
    const val DIRECT_TAG = "direct"
    const val BLOCK_TAG = "block"
    const val DNS_TAG = "dns-out"
    const val GEOIP_CN_TAG = "geoip-cn"
    const val GEOSITE_CN_TAG = "geosite-cn"

    /** CIDRs kept out of the VPN's Android routing table while proxy sharing is enabled. */
    val SHARE_EXCLUDE_CIDRS: List<String> = listOf(
        "10.0.0.0/8", "127.0.0.0/8", "100.64.0.0/10", "169.254.0.0/16",
        "172.16.0.0/12", "192.168.0.0/16", "fc00::/7", "fe80::/10"
    )

    /** RFC1918, loopback, link-local and IPv6 ULA. */
    val PRIVATE_CIDRS: List<String> = listOf(
        "10.0.0.0/8", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12",
        "192.168.0.0/16", "fc00::/7", "fe80::/10"
    )

    /** Broader LAN/reserved ranges used by the explicit LAN bypass mode. */
    val LAN_CIDRS: List<String> = listOf(
        "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8",
        "169.254.0.0/16", "172.16.0.0/12", "192.0.0.0/24", "192.168.0.0/16",
        "224.0.0.0/4", "240.0.0.0/4", "fc00::/7", "fe80::/10", "ff00::/8"
    )

    /** Sniffers understood by the Xray core. BitTorrent sniffing is not in Xray's set. */
    /** Protocol sniffers for the TUN inbound. QUIC sniffing is off by default:
     *  it breaks HTTP/3 flows (YouTube is the classic case) in several Xray
     *  builds; domain routing still works via TLS/HTTP sniffing. */
    val SNIFFERS: List<String> = listOf("http", "tls")

    fun isSharingEnabled(settings: Settings): Boolean =
        settings.httpShareEnabled || settings.socksShareEnabled

    fun tunPackageFilter(settings: Settings): Pair<String, List<String>>? {
        val packages = settings.packages.map { it.trim() }.filter { it.isNotEmpty() }
        if (settings.packageMode == PackageMode.ALL || packages.isEmpty()) return null
        val key = if (settings.packageMode == PackageMode.PROXY_ONLY) "include_package" else "exclude_package"
        return key to packages
    }

    fun requiresGeoData(settings: Settings): Boolean =
        settings.effectiveRoutingMode == RoutingMode.BYPASS_CN ||
            settings.routeRules.any { rule ->
                rule.enabled && (rule.ruleSet.any { it.startsWith("geosite:") || it.startsWith("geoip:") || it in setOf(GEOIP_CN_TAG, GEOSITE_CN_TAG) } ||
                    rule.domain.any { it.startsWith("geosite:") } || rule.domainSuffix.any { it.startsWith("geosite:") } ||
                    rule.domainKeyword.any { it.startsWith("geosite:") } || rule.ipCidr.any { it.startsWith("geoip:") })
            }

    fun rules(
        settings: Settings,
        proxyTag: String,
        inboundTags: List<String>,
        proxyUsesBalancer: Boolean = false,
        packageUids: Map<String, Int> = emptyMap()
    ): JsonArray = buildJsonArray {
        // Explicit IPv6 destinations must not reach either proxy or direct outbounds.
        add(buildJsonObject {
            put("type", "field")
            put("ip", stringArray(listOf("::/0")))
            put("outboundTag", BLOCK_TAG)
        })
        // Route plaintext DNS packets from TUN / shared proxy clients into Xray's built-in DNS.
        // The DNS outbound's default behavior hijacks A/AAAA queries to the configured resolver.
        inboundTags.forEach { inboundTag ->
            listOf("udp", "tcp").forEach { network ->
                add(buildJsonObject {
                    put("type", "field")
                    put("inboundTag", stringArray(listOf(inboundTag)))
                    put("network", network)
                    put("port", "53")
                    put("outboundTag", DNS_TAG)
                })
            }
        }
        add(buildJsonObject {
            put("type", "field")
            put("inboundTag", stringArray(listOf("dns-bootstrap")))
            put("outboundTag", DIRECT_TAG)
        })
        // Upstream DNS generated by Xray uses this inbound tag; keep it on the selected proxy.
        add(buildJsonObject {
            put("type", "field")
            put("inboundTag", stringArray(listOf(ConfigBuilder.DNS_IN_TAG)))
            if (proxyUsesBalancer) put("balancerTag", proxyTag) else put("outboundTag", proxyTag)
        })

        if (settings.splitTunnelEnabled) {
            val uids = settings.packages.mapNotNull { packageUids[it.trim()] }
                .filter { it >= 0 }.distinct().sorted()
            if (settings.packageMode != PackageMode.ALL && uids.isNotEmpty()) {
                add(buildJsonObject {
                    put("type", "field")
                    put("inboundTag", stringArray(listOf(ConfigBuilder.TUN_TAG)))
                    // libXray's Android process finder exposes UID as decimal process name.
                    put("process", stringArray(uids.map { it.toString() }))
                    if (settings.packageMode == PackageMode.PROXY_ONLY) {
                        if (proxyUsesBalancer) put("balancerTag", proxyTag) else put("outboundTag", proxyTag)
                    } else put("outboundTag", DIRECT_TAG)
                })
            }
            settings.routeRules.forEach { rule -> rule.toJson(proxyTag, proxyUsesBalancer)?.let { add(it) } }
        }

        fun route(ip: List<String>, domain: List<String> = emptyList()) {
            add(buildJsonObject {
                put("type", "field")
                if (ip.isNotEmpty()) put("ip", stringArray(ip))
                if (domain.isNotEmpty()) put("domain", stringArray(domain))
                put("outboundTag", DIRECT_TAG)
            })
        }

        when (settings.effectiveRoutingMode) {
            RoutingMode.GLOBAL -> Unit
            RoutingMode.BYPASS_PRIVATE -> route(PRIVATE_CIDRS)
            RoutingMode.BYPASS_LAN -> route(LAN_CIDRS)
            RoutingMode.BYPASS_CN -> {
                route(PRIVATE_CIDRS)
                route(listOf("geoip:cn"), listOf("geosite:cn"))
            }
        }
        val defaultDirect = settings.splitTunnelEnabled &&
            (settings.splitTunnelDefault == RuleTarget.DIRECT ||
                (settings.packageMode == PackageMode.PROXY_ONLY && settings.packages.any { it.isNotBlank() }))
        if (defaultDirect || proxyUsesBalancer) {
            add(buildJsonObject {
                put("type", "field")
                put("network", "tcp,udp")
                if (defaultDirect) put("outboundTag", DIRECT_TAG) else put("balancerTag", proxyTag)
            })
        }
    }

    fun availableRuleSetTags(settings: Settings): List<String> = buildList {
        if (settings.effectiveRoutingMode == RoutingMode.BYPASS_CN) {
            add(GEOIP_CN_TAG)
            add(GEOSITE_CN_TAG)
        }
        settings.routeRules.filter { it.enabled }.flatMap { it.ruleSet }
            .map { it.trim() }
            .filter { it.startsWith("geoip:") || it.startsWith("geosite:") }
            .forEach { add(it) }
    }.distinct()
}

/** Parse valid exact ports and ranges; malformed entries are ignored. */
internal fun splitPorts(values: List<String>): Pair<List<Int>, List<String>> {
    val exact = linkedSetOf<Int>()
    val ranges = linkedSetOf<String>()
    values.forEach { raw ->
        val value = raw.trim()
        val dash = value.indexOf('-')
        if (dash < 0) {
            value.toIntOrNull()?.let { if (it in 1..65535) exact.add(it) }
        } else {
            val from = value.substring(0, dash).trim().toIntOrNull() ?: return@forEach
            val to = value.substring(dash + 1).trim().toIntOrNull() ?: return@forEach
            if (from in 1..65535 && to in 1..65535 && from <= to) ranges.add("$from:$to")
        }
    }
    return exact.toList() to ranges.toList()
}

internal fun stringArray(values: List<String>): JsonArray = buildJsonArray {
    values.forEach { add(JsonPrimitive(it)) }
}
