package app.happ.vpn.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Builds Xray-core 26.9.30 JSON from the app's portable profile/settings model. */
object ConfigBuilder {
    const val GROUP_TAG = "happ-selector"
    const val TUN_TAG = "tun-in"
    const val HTTP_SHARE_TAG = "http-in"
    const val SOCKS_SHARE_TAG = "socks-in"
    const val DNS_IN_TAG = "dns-in"
    const val DNS_OUT_TAG = Routing.DNS_TAG

    fun build(
        profile: Profile,
        settings: Settings,
        selectedNodeTag: String? = null,
        selectedNodeKey: String? = null,
        delayOf: ((Node) -> Int?)? = null,
        tunFd: Int? = null,
        assetDirectory: String? = null,
        errorLogPath: String? = null,
        metricsPort: Int = DEFAULT_METRICS_PORT,
        packageUids: Map<String, Int> = emptyMap()
    ): String = JSON.encodeToString(
        JsonObject.serializer(),
        buildConfigJson(profile, settings, selectedNodeTag, selectedNodeKey, delayOf, tunFd, assetDirectory, errorLogPath, metricsPort, packageUids)
    )

    fun buildConfigJson(
        profile: Profile,
        settings: Settings,
        selectedNodeTag: String? = null,
        selectedNodeKey: String? = null,
        delayOf: ((Node) -> Int?)? = null,
        tunFd: Int? = null,
        assetDirectory: String? = null,
        errorLogPath: String? = null,
        metricsPort: Int = DEFAULT_METRICS_PORT,
        packageUids: Map<String, Int> = emptyMap()
    ): JsonObject {
        val runtimeSettings = IPv4Only.runtimeSettings(settings)
        IPv4Only.validate(runtimeSettings, profile)
        require(profile.nodes.isNotEmpty()) { "В профиле нет серверов для подключения" }
        // Same-name nodes share a tag, so the active address is resolved by its
        // exact identity key (or min ping) — never by name alone.
        val activeNode = resolveSelectedNode(profile.nodes, selectedNodeTag, selectedNodeKey, delayOf)
            ?: profile.nodes.first()
        IPv4Only.rejectIPv6Endpoint(activeNode.server, "Выбранный сервер")
        val activeIndex = profile.nodes.indexOf(activeNode)
        val eligibleIndices = profile.nodes.indices.filterNot { IPv4Only.isIPv6Endpoint(profile.nodes[it].server) }

        val useUrlBalancer = runtimeSettings.groupMode == GroupMode.URLTEST && profile.nodes.size > 1
        // Xray outbound tags are index-based: node names/tags may repeat
        // (same-name grouping), so they cannot key this map.
        val xrayTags = eligibleIndices.map { index -> index to urlTestOutboundTag(index) }.toMap()
        val orderedIndices = (if (useUrlBalancer) eligibleIndices else orderedIndices(profile.nodes.size, activeIndex)).filter { it in eligibleIndices }
        val proxyTag = if (useUrlBalancer) GROUP_TAG else xrayTags.getValue(activeIndex)
        val inboundTags = buildList {
            add(TUN_TAG)
            if (runtimeSettings.httpShareEnabled) add(HTTP_SHARE_TAG)
            if (runtimeSettings.socksShareEnabled) add(SOCKS_SHARE_TAG)
        }
        val hasAppRules = runtimeSettings.splitTunnelEnabled && runtimeSettings.packageMode != PackageMode.ALL &&
            runtimeSettings.packages.any { it.isNotBlank() }
        require(!hasAppRules || !runtimeSettings.fakeIpEnabled) {
            "Правила приложений требуют выключить Fake-IP: это ядро теряет исходный адрес при FakeDNS."
        }
        val hasSiteRules = runtimeSettings.splitTunnelEnabled && runtimeSettings.routeRules.any {
            it.enabled && (it.domain.isNotEmpty() || it.domainSuffix.isNotEmpty() || it.domainKeyword.isNotEmpty())
        }
        val sniffers = (if (runtimeSettings.sniffEnabled || hasSiteRules) runtimeSettings.sniffers +
            (if (hasSiteRules) listOf("http", "tls") else emptyList()) else emptyList())
            .map { it.lowercase() }
            .filter { it in setOf("http", "tls", "quic") }
            .distinct()
            .toMutableList()
        if (runtimeSettings.fakeIpEnabled && "fakedns" !in sniffers) sniffers.add("fakedns")

        return buildJsonObject {
            put("log", buildJsonObject {
                put("loglevel", xrayLogLevel(runtimeSettings.logLevel))
                if (!errorLogPath.isNullOrBlank()) put("error", errorLogPath)
            })

            if (tunFd != null || !assetDirectory.isNullOrBlank()) {
                put("env", buildJsonObject {
                    // libXray applies this root Xray env object before constructing the core.
                    tunFd?.let { put("xray.tun.fd", it.toString()) }
                    if (!assetDirectory.isNullOrBlank()) put("XRAY_LOCATION_ASSET", assetDirectory)
                })
            }

            put("dns", dnsConfig(runtimeSettings, profile, activeNode.type == Protocol.HTTP || (useUrlBalancer && eligibleIndices.any { profile.nodes[it].type == Protocol.HTTP })))
            if (runtimeSettings.fakeIpEnabled) put("fakedns", fakeDnsConfig(runtimeSettings))

            put("inbounds", buildJsonArray {
                add(tunInbound(runtimeSettings, sniffers))
                shareInbounds(runtimeSettings).forEach { add(it) }
            })

            put("outbounds", buildJsonArray {
                val useHappResolver = profile.serverAddressResolveEnabled &&
                    profile.serverAddressResolveDnsDomain.startsWith("https://", true) &&
                    DnsInput.isIpLiteral(profile.serverAddressResolveDnsIp)
                orderedIndices.forEach { index ->
                    add(outboundFor(profile.nodes[index], xrayTags.getValue(index), useHappResolver))
                }
                add(buildJsonObject {
                    put("tag", Routing.DIRECT_TAG)
                    put("protocol", "freedom")
                    put("settings", buildJsonObject { put("domainStrategy", "ForceIPv4") })
                })
                add(buildJsonObject {
                    put("tag", Routing.BLOCK_TAG)
                    put("protocol", "blackhole")
                    put("settings", buildJsonObject {})
                })
                add(buildJsonObject {
                    put("tag", DNS_OUT_TAG)
                    put("protocol", "dns")
                    put("settings", buildJsonObject {
                        put("rules", buildJsonArray {
                            add(buildJsonObject { put("action", "return"); put("qType", "28"); put("rCode", 0) })
                            add(buildJsonObject { put("action", "hijack"); put("qType", "1") })
                            add(buildJsonObject { put("action", "return"); put("rCode", 0) })
                        })
                    })
                })
            })

            put("routing", buildJsonObject {
                put("domainStrategy", "IPIfNonMatch")
                put("rules", Routing.rules(runtimeSettings, proxyTag, inboundTags, useUrlBalancer, packageUids))
                if (useUrlBalancer) {
                    put("balancers", buildJsonArray {
                        add(buildJsonObject {
                            put("tag", GROUP_TAG)
                            put("selector", stringArray(xrayTags.values.toList()))
                            put("fallbackTag", xrayTags.getValue(activeIndex))
                            put("strategy", buildJsonObject { put("type", "leastPing") })
                        })
                    })
                }
            })

            if (useUrlBalancer) {
                put("observatory", buildJsonObject {
                    put("subjectSelector", stringArray(xrayTags.values.toList()))
                    put("probeURL", runtimeSettings.urlTestUrl.trim().ifBlank { DEFAULT_URL_TEST_URL })
                    put("probeInterval", "${runtimeSettings.urlTestIntervalSeconds.coerceIn(5, 86_400)}s")
                    put("enableConcurrency", true)
                })
            }

            put("stats", buildJsonObject {})
            put("policy", buildJsonObject {
                put("system", buildJsonObject {
                    put("statsInboundUplink", true)
                    put("statsInboundDownlink", true)
                    put("statsOutboundUplink", true)
                    put("statsOutboundDownlink", true)
                })
            })
            if (metricsPort in 1..65535) {
                put("metrics", buildJsonObject { put("listen", "127.0.0.1:$metricsPort") })
            }
        }
    }

    /** Minimal config accepted by libXray.pingBatch; that API consumes only the outbounds array. */
    fun buildProbe(node: Node): String = JSON.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("outbounds", buildJsonArray { add(outboundFor(node)) })
        }
    )

    fun outboundFor(node: Node, outboundTag: String = node.tag, resolveServerAddress: Boolean = false): JsonObject {
        IPv4Only.rejectIPv6Endpoint(node.server, "Сервер ${node.name}")
        require(node.server.isNotBlank()) { "${node.name}: не указан сервер" }
        require(node.serverPort in 1..65535) { "${node.name}: некорректный порт" }
        val transport = node.transport
        val method = if (node.type == Protocol.HYSTERIA2) "hysteria" else transportMethod(transport?.type)
        if (node.type == Protocol.HYSTERIA2) {
            require(node.password.isNotBlank()) { "${node.name}: отсутствует пароль Hysteria2" }
            require(node.tls?.enabled == true && node.tls.reality?.enabled != true) { "Hysteria2 требует TLS" }
        }
        if (node.plugin.isNotBlank() && node.type == Protocol.SHADOWSOCKS) {
            throw IllegalArgumentException("Xray не поддерживает плагины Shadowsocks (${node.plugin})")
        }
        val reality = node.tls?.takeIf { it.enabled }?.reality?.takeIf { it.enabled }
        if (reality != null && method !in setOf("raw", "xhttp", "grpc")) {
            throw IllegalArgumentException("REALITY в Xray доступен только с RAW, XHTTP или gRPC")
        }

        return buildJsonObject {
            put("tag", outboundTag)
            put("protocol", node.type.wireName())
            put("targetStrategy", "ForceIPv4")
            put("settings", buildJsonObject {
                put("address", node.server)
                put("port", node.serverPort)
                when (node.type) {
                    Protocol.VLESS -> {
                        require(node.uuid.isNotBlank()) { "${node.name}: не указан UUID" }
                        put("id", node.uuid)
                        // Panels may require ML-KEM post-quantum encryption; "none"
                        // is only the fallback for plain VLESS nodes.
                        put("encryption", node.encryption.ifBlank { "none" })
                        if (node.flow.isNotBlank()) put("flow", node.flow)
                    }
                    Protocol.VMESS -> {
                        require(node.uuid.isNotBlank()) { "${node.name}: не указан UUID" }
                        put("id", node.uuid)
                        put("security", node.security.ifBlank { "auto" })
                        val experiments = buildList {
                            if (node.authenticatedLength) add("AuthenticatedLength")
                        }
                        if (experiments.isNotEmpty()) put("experiments", experiments.joinToString("|"))
                    }
                    Protocol.TROJAN -> {
                        require(node.password.isNotBlank()) { "${node.name}: не указан пароль" }
                        put("password", node.password)
                    }
                    Protocol.HYSTERIA2 -> put("version", 2)
                    Protocol.HTTP, Protocol.SOCKS -> {
                        if (node.username.isNotEmpty()) {
                            put("user", node.username)
                            put("pass", node.password)
                        }
                    }
                    Protocol.SHADOWSOCKS -> {
                        require(node.method.isNotBlank()) { "${node.name}: не указан метод Shadowsocks" }
                        require(node.password.isNotBlank()) { "${node.name}: не указан пароль Shadowsocks" }
                        put("method", node.method)
                        put("password", node.password)
                    }
                }
            })
            put("streamSettings", streamSettings(node, method, resolveServerAddress))
            node.multiplex?.takeIf { it.enabled && node.type != Protocol.HYSTERIA2 }?.let { mux ->
                put("mux", buildJsonObject {
                    put("enabled", true)
                    put("concurrency", mux.maxConnections.takeIf { it > 0 }?.coerceIn(1, 128) ?: 8)
                })
            }
        }
    }

    private fun streamSettings(node: Node, method: String, resolveServerAddress: Boolean = false): JsonObject = buildJsonObject {
        put("method", method)
        // Sudoku finalmask from the panel must reach the core verbatim.
        if (node.finalMask.isNotBlank()) {
            val mask = runCatching { JSON.parseToJsonElement(node.finalMask) }.getOrNull()
            if (mask != null) put("finalmask", mask)
        }
        val tls = node.tls?.takeIf { it.enabled }
        val reality = tls?.reality?.takeIf { it.enabled }
        val security = when {
            reality != null -> "reality"
            tls != null -> "tls"
            else -> "none"
        }
        put("security", security)

        when (method) {
            "websocket" -> put("wsSettings", webSocketSettings(node.transport))
            "httpupgrade" -> put("httpupgradeSettings", httpUpgradeSettings(node.transport))
            "grpc" -> put("grpcSettings", grpcSettings(node.transport))
            "xhttp" -> put("xhttpSettings", xhttpSettings(node.transport))
            "hysteria" -> put("hysteriaSettings", buildJsonObject {
                put("version", 2)
                put("auth", node.password)
            })
        }

        if (reality != null) {
            put("realitySettings", buildJsonObject {
                put("serverName", tls.serverName.ifBlank { node.server })
                put("fingerprint", tls.utls.ifBlank { "chrome" })
                if (reality.publicKey.isNotBlank()) put("password", reality.publicKey)
                if (reality.shortId.isNotBlank()) put("shortId", reality.shortId)
                if (reality.spiderX.isNotBlank()) put("spiderX", reality.spiderX)
                if (reality.postQuantumVerify.isNotBlank()) put("mldsa65Verify", reality.postQuantumVerify)
            })
        } else if (tls != null) {
            put("tlsSettings", buildJsonObject {
                put("serverName", tls.serverName.ifBlank { node.server })
                if (tls.insecure) put("allowInsecure", true)
                if (tls.alpn.isNotEmpty()) put("alpn", stringArray(tls.alpn))
                if (tls.utls.isNotBlank()) put("fingerprint", tls.utls)
                if (tls.ech.isNotEmpty()) put("echConfigList", tls.ech.first())
                if (tls.pinnedPeerCertSha256.isNotBlank()) put("pinnedPeerCertSha256", tls.pinnedPeerCertSha256)
            })
        }

        put("sockopt", buildJsonObject {
            if (node.tcpFastOpen) put("tcpFastOpen", true)
            put("domainStrategy", "ForceIPv4")
        })
    }

    private fun transportMethod(type: String?): String = when (type?.lowercase()) {
        null, "", "tcp", "raw" -> "raw"
        "ws", "websocket" -> "websocket"
        // Xray removed the legacy HTTP/2 transport. Stream-one is the compatible XHTTP mapping.
        "http", "h2" -> "xhttp"
        "xhttp", "splithttp", "httpx" -> "xhttp"
        "grpc", "gun" -> "grpc"
        "httpupgrade" -> "httpupgrade"
        "quic" -> throw IllegalArgumentException("Xray 26.9.30 не поддерживает удалённый QUIC-транспорт")
        else -> throw IllegalArgumentException("Неподдерживаемый Xray-транспорт: $type")
    }

    private fun webSocketSettings(transport: TransportConfig?): JsonObject = buildJsonObject {
        if (transport == null) return@buildJsonObject
        put("path", transport.path.ifBlank { "/" })
        val headers = transport.headers.toMutableMap()
        val host = headers.remove("Host") ?: transport.host.firstOrNull().orEmpty()
        if (host.isNotBlank()) put("host", host)
        if (headers.isNotEmpty()) put("headers", stringMap(headers))
        if (transport.maxEarlyData > 0) put("maxEarlyData", transport.maxEarlyData)
        if (transport.earlyDataHeaderName.isNotBlank()) put("earlyDataHeaderName", transport.earlyDataHeaderName)
    }

    private fun httpUpgradeSettings(transport: TransportConfig?): JsonObject = buildJsonObject {
        if (transport == null) return@buildJsonObject
        put("path", transport.path.ifBlank { "/" })
        val headers = transport.headers.toMutableMap()
        val host = headers.remove("Host") ?: transport.host.firstOrNull().orEmpty()
        if (host.isNotBlank()) put("host", host)
        if (headers.isNotEmpty()) put("headers", stringMap(headers))
    }

    private fun grpcSettings(transport: TransportConfig?): JsonObject = buildJsonObject {
        if (transport == null) return@buildJsonObject
        if (transport.serviceName.isNotBlank()) put("serviceName", transport.serviceName)
    }

    private fun xhttpSettings(transport: TransportConfig?): JsonObject = buildJsonObject {
        if (transport == null) {
            put("mode", "auto")
            return@buildJsonObject
        }
        val legacyHttp = transport.type.lowercase() in setOf("http", "h2")
        if (transport.path.isNotBlank()) put("path", transport.path)
        val host = transport.host.firstOrNull()
        if (!host.isNullOrBlank()) put("host", host)
        put("mode", transport.mode.takeIf { it.isNotBlank() } ?: if (legacyHttp) "stream-one" else "auto")
        if (transport.extra.isNotBlank()) {
            val extra = runCatching { JSON.parseToJsonElement(transport.extra) }
                .getOrElse { throw IllegalArgumentException("Некорректный XHTTP extra JSON") }
            put("extra", extra)
        }
    }

    private fun dnsConfig(settings: Settings, profile: Profile, tcpOnlyProxy: Boolean): JsonObject = buildJsonObject {
        val metaDoh = profile.takeIf { it.serverAddressResolveEnabled }
            ?.serverAddressResolveDnsDomain?.trim()?.takeIf { it.startsWith("https://", true) }
        val bootstrapIp = profile.serverAddressResolveDnsIp.trim()
        val nodeDomains = profile.nodes.map { it.server.trim().trim('[', ']') }
            .filter { !DnsInput.isIpLiteral(it) }.distinct()
        val resolverDomains = listOfNotNull(
            runCatching { java.net.URI(settings.remoteDns).host }.getOrNull(),
            metaDoh?.let { runCatching { java.net.URI(it).host }.getOrNull() }
        ).filter { !DnsInput.isIpLiteral(it.trim('[', ']')) }.distinct()
        fun bootstrap(address: String, domains: List<String>) = buildJsonObject {
            put("address", address)
            put("domains", stringArray(domains.map { "full:$it" }))
            put("skipFallback", true)
            put("finalQuery", true)
            put("tag", "dns-bootstrap")
        }
        put("servers", buildJsonArray {
            // Break server-name/DoH-name resolution loops before the proxy exists.
            if (resolverDomains.isNotEmpty()) add(bootstrap(settings.bootstrapDns, resolverDomains))
            if (nodeDomains.isNotEmpty()) add(bootstrap(
                if (metaDoh != null && DnsInput.isIpLiteral(bootstrapIp)) metaDoh else settings.bootstrapDns,
                nodeDomains))
            if (settings.fakeIpEnabled) add(JsonPrimitive("fakedns"))
            if (metaDoh != null && DnsInput.isIpLiteral(bootstrapIp)) add(JsonPrimitive(metaDoh))
            val remote = settings.remoteDns.trim().ifBlank { DEFAULT_REMOTE_DNS }
            // HTTP CONNECT cannot carry UDP DNS; use the same resolver over TCP.
            add(JsonPrimitive(if (tcpOnlyProxy && DnsInput.isIpLiteral(remote)) "tcp://$remote" else remote))
        })
        if (metaDoh != null && DnsInput.isIpLiteral(bootstrapIp)) {
            val dohHost = runCatching { java.net.URI(metaDoh).host }.getOrNull()
            if (!dohHost.isNullOrBlank()) put("hosts", buildJsonObject { put(dohHost, bootstrapIp) })
        }
        // Do not ask Xray to issue AAAA-only queries when Android's VPN TUN has IPv6 disabled.
        // FakeDNS has an IPv4 pool in this mode, so the DNS policy must remain IPv4 as well.
        put("queryStrategy", if (settings.enableIPv6) "UseIP" else "UseIPv4")
        put("tag", DNS_IN_TAG)
    }

    private fun fakeDnsConfig(settings: Settings): JsonElement {
        val ipv4Range = settings.fakeIp4Range.trim().ifBlank { Routing.DEFAULT_FAKEIP4 }
        val pools = buildJsonArray {
            add(buildJsonObject {
                put("ipPool", ipv4Range)
                put("poolSize", fakeIpPoolSize(ipv4Range))
            })
            if (settings.enableIPv6) {
                add(buildJsonObject {
                    put("ipPool", "fc00::/18")
                    put("poolSize", 16384)
                })
            }
        }
        return if (settings.enableIPv6) pools else pools.first()
    }

    private fun fakeIpPoolSize(cidr: String): Int {
        val prefix = cidr.substringAfter('/', "32").toIntOrNull()?.coerceIn(0, 32) ?: 32
        val count = if (prefix == 0) 65_535L else (1L shl (32 - prefix)).coerceAtMost(65_535L)
        return count.coerceAtLeast(1).toInt()
    }

    private fun tunInbound(settings: Settings, sniffers: List<String>): JsonObject = buildJsonObject {
        put("tag", TUN_TAG)
        put("protocol", "tun")
        put("settings", buildJsonObject {
            put("name", "happvpn")
            put("mtu", settings.mtu.coerceIn(1280, 1500))
            put("strictRoute", settings.strictRoute)
            // Endpoint-independent NAT makes UDP (QUIC/HTTP3) flows survive
            // CGNAT on mobile networks; without it YouTube video stalls.
            put("endpointIndependentNat", settings.endpointIndependentNat)
            put("gateway", buildJsonArray {
                add(JsonPrimitive(settings.tunAddress4))
                if (settings.enableIPv6) add(JsonPrimitive(settings.tunAddress6))
            })
        })
        if (sniffers.isNotEmpty()) {
            put("sniffing", buildJsonObject {
                put("enabled", true)
                put("destOverride", stringArray(sniffers))
                // Keep the original destination IP so Android can identify the socket owner.
                put("routeOnly", settings.splitTunnelEnabled && settings.packageMode != PackageMode.ALL &&
                    settings.packages.any { it.isNotBlank() })
            })
        }
    }

    private fun shareInbounds(settings: Settings): List<JsonObject> {
        val listen = if (settings.shareBindAllInterfaces) "0.0.0.0" else "127.0.0.1"
        val users = settings.shareUser.trim().takeIf { it.isNotEmpty() }?.let { user ->
            buildJsonArray {
                add(buildJsonObject {
                    put("user", user)
                    put("pass", settings.sharePassword)
                })
            }
        }
        return buildList {
            if (settings.httpShareEnabled) {
                add(buildJsonObject {
                    put("tag", HTTP_SHARE_TAG)
                    put("listen", listen)
                    put("port", settings.httpSharePort.coerceIn(1, 65535))
                    put("protocol", "http")
                    put("settings", buildJsonObject { if (users != null) put("users", users) })
                })
            }
            if (settings.socksShareEnabled) {
                add(buildJsonObject {
                    put("tag", SOCKS_SHARE_TAG)
                    put("listen", listen)
                    put("port", settings.socksSharePort.coerceIn(1, 65535))
                    put("protocol", "socks")
                    put("settings", buildJsonObject {
                        put("auth", if (users != null) "password" else "noauth")
                        put("udp", true)
                        if (users != null) put("users", users)
                    })
                })
            }
        }
    }

    private fun orderedIndices(size: Int, activeIndex: Int): List<Int> =
        listOf(activeIndex) + (0 until size).filter { it != activeIndex }

    /** Fixed-width tags avoid Xray's prefix-selector matching two nodes accidentally. */
    fun urlTestOutboundTag(index: Int): String = "happ-node-${index.toString().padStart(6, '0')}"

    private fun xrayLogLevel(level: LogLevel): String = when (level) {
        LogLevel.TRACE, LogLevel.DEBUG -> "debug"
        LogLevel.INFO -> "info"
        LogLevel.WARNING -> "warning"
        LogLevel.ERROR, LogLevel.FATAL, LogLevel.PANIC -> "error"
    }

    private fun stringMap(values: Map<String, String>): JsonObject = buildJsonObject {
        values.forEach { (key, value) -> put(key, value) }
    }

    fun unsupportedRuleSetTags(settings: Settings): List<String> = settings.ruleSets
        .filter { it.isUsable && it.tag !in setOf(Routing.GEOIP_CN_TAG, Routing.GEOSITE_CN_TAG) &&
            !it.tag.startsWith("geoip:") && !it.tag.startsWith("geosite:") }
        .map { it.tag.trim() }
        .distinct()

    val JSON: Json = Json {
        prettyPrint = true
        encodeDefaults = false
        explicitNulls = false
    }

    const val DEFAULT_METRICS_PORT = 49_227
    const val DEFAULT_URL_TEST_URL = "http://cp.cloudflare.com/generate_204"
}

/** JSON names used by Xray for proxy protocols. */
fun Protocol.wireName(): String = when (this) {
    Protocol.VLESS -> "vless"
    Protocol.VMESS -> "vmess"
    Protocol.TROJAN -> "trojan"
    Protocol.SHADOWSOCKS -> "shadowsocks"
    Protocol.HYSTERIA2 -> "hysteria"
    Protocol.HTTP -> "http"
    Protocol.SOCKS -> "socks"
}

/** Convenience accessors used by tests. */
fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
