package app.happ.vpn.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Imports supported proxy outbounds from an Xray JSON config. */
object XrayConfigAdapter {
    private val json = Json { ignoreUnknownKeys = true }
    private val reservedTags = setOf("direct", "block", "dns-out", "dns-in", "freedom", "blackhole")

    fun decode(text: String): List<Node> {
        val root = json.parseToJsonElement(text) as? JsonObject
            ?: throw IllegalArgumentException("Xray config root must be a JSON object")
        return decode(root)
    }

    fun decode(root: JsonObject): List<Node> {
        val outbounds = root["outbounds"] as? JsonArray
            ?: throw IllegalArgumentException("Xray config has no outbounds array")
        // Panels put the human-readable server name in the config-level
        // `remarks` field (the Windows client reads it the same way). Without
        // it every outbound falls back to its tag — usually the generic
        // "proxy" — and the list shows meaningless names.
        val remarks = (root.string("remarks") ?: root.string("remark") ?: "").trim()
        val nodes = outbounds.mapNotNull { item -> (item as? JsonObject)?.let { parseOutbound(it, remarks) } }
        if (nodes.isEmpty()) throw IllegalArgumentException("Xray config contains no supported proxy outbounds")
        return uniquifyNames(nodes)
    }

    /**
     * Generic tags ("proxy", "out", …) are useless as display names and used to
     * render as "proxy #2", "proxy #3". They fall back to `server:port`.
     * Real names are kept verbatim even when duplicated: same-name nodes are
     * grouped into one card by the UI, so renaming them would break grouping.
     */
    private fun uniquifyNames(nodes: List<Node>): List<Node> =
        nodes.map { node ->
            val base = node.name.trim()
            if (base.isEmpty() || base.lowercase() in GENERIC_TAGS) {
                node.copy(name = "${node.server}:${node.serverPort}")
            } else {
                node
            }
        }

    private val GENERIC_TAGS = setOf("proxy", "out", "outbound", "main")

    private fun parseOutbound(outbound: JsonObject, remarks: String = ""): Node? {
        val protocol = Protocol.fromName(outbound.string("protocol") ?: return null) ?: return null
        val tag = outbound.string("tag").orEmpty()
        if (tag.lowercase() in reservedTags) return null
        val settings = outbound.objectValue("settings") ?: return null
        val stream = outbound.objectValue("streamSettings") ?: JsonObject(emptyMap())
        // Current Xray uses `method`; accept legacy `network` configs as an alias.
        val method = (stream.string("method") ?: stream.string("network") ?: "raw").lowercase()
        val transport = parseTransport(method, stream) ?: if (method in setOf("raw", "tcp", "") || (method == "hysteria" && protocol == Protocol.HYSTERIA2)) null else return null
        val security = stream.string("security").orEmpty().lowercase()
        val tlsSettings = stream.objectValue("tlsSettings")
        val realitySettings = stream.objectValue("realitySettings")
        val tls = parseTls(security, tlsSettings, realitySettings)
        val sockopt = stream.objectValue("sockopt")
        val muxObject = outbound.objectValue("mux")
        val multiplex = muxObject?.takeIf { it.boolean("enabled") == true }?.let {
            MultiplexConfig(
                enabled = true,
                protocol = "xray-mux",
                maxConnections = it.int("concurrency") ?: 0
            )
        }

        val address: String
        val port: Int
        val user: JsonObject?
        val serverObject: JsonObject?
        val legacyVnext = settings.arrayValue("vnext")?.firstOrNull() as? JsonObject
        val legacyServers = settings.arrayValue("servers")?.firstOrNull() as? JsonObject
        when (protocol) {
            Protocol.VLESS, Protocol.VMESS -> {
                val endpoint = legacyVnext
                address = settings.string("address") ?: endpoint?.string("address") ?: return null
                port = settings.int("port") ?: endpoint?.int("port") ?: return null
                user = (endpoint?.arrayValue("users")?.firstOrNull() as? JsonObject) ?: settings
                serverObject = null
            }
            Protocol.TROJAN, Protocol.SHADOWSOCKS, Protocol.HTTP, Protocol.SOCKS, Protocol.HYSTERIA2 -> {
                address = settings.string("address") ?: legacyServers?.string("address") ?: return null
                port = settings.int("port") ?: legacyServers?.int("port") ?: return null
                user = null
                serverObject = legacyServers
            }
        }
        if (port !in 1..65535 || address.isBlank()) return null

        // Name priority mirrors the Windows client: config remarks, then the
        // outbound's own remarks (bare outbounds carry their name there), then
        // the tag, then "protocol address:port".
        val outboundRemarks = (outbound.string("remarks") ?: outbound.string("remark") ?: "").trim()
        val name = remarks.ifBlank { outboundRemarks }.ifBlank { tag }.ifBlank { "$protocol $address:$port" }
        val uuid = user?.string("id") ?: user?.string("uuid").orEmpty()
        // Sudoku finalmask (new Xray transport obfuscation) must be passed
        // through verbatim or the server does not recognize the traffic.
        val finalMask = stream["finalmask"]?.let {
            ConfigBuilder.JSON.encodeToString(JsonElement.serializer(), it)
        }.orEmpty()
        return when (protocol) {
            Protocol.VLESS -> Node(
                name = name,
                type = Protocol.VLESS,
                server = address,
                serverPort = port,
                uuid = uuid,
                flow = user?.string("flow").orEmpty(),
                // Panels may use ML-KEM post-quantum VLESS encryption; the
                // builder must not hardcode "none" for such nodes.
                encryption = user?.string("encryption").orEmpty(),
                tls = tls,
                transport = transport,
                finalMask = finalMask,
                multiplex = multiplex,
                tcpFastOpen = sockopt?.boolean("tcpFastOpen") == true
            )
            Protocol.VMESS -> Node(
                name = name,
                type = Protocol.VMESS,
                server = address,
                serverPort = port,
                uuid = uuid,
                security = user?.string("security") ?: settings.string("security") ?: "auto",
                alterId = user?.int("alterId") ?: settings.int("alterId") ?: 0,
                authenticatedLength = (user?.string("experiments") ?: settings.string("experiments"))
                    ?.contains("AuthenticatedLength") == true,
                tls = tls,
                transport = transport,
                finalMask = finalMask,
                multiplex = multiplex,
                tcpFastOpen = sockopt?.boolean("tcpFastOpen") == true
            )
            Protocol.TROJAN -> Node(
                name = name,
                type = Protocol.TROJAN,
                server = address,
                serverPort = port,
                password = settings.string("password") ?: serverObject?.string("password").orEmpty(),
                tls = tls,
                transport = transport,
                finalMask = finalMask,
                multiplex = multiplex,
                tcpFastOpen = sockopt?.boolean("tcpFastOpen") == true
            )
            Protocol.HYSTERIA2 -> {
                if (settings.int("version") != 2 || method != "hysteria" || tls?.enabled != true) return null
                val auth = stream.objectValue("hysteriaSettings")?.string("auth").orEmpty()
                if (auth.isBlank()) return null
                Node(name, protocol, address, port, password = auth, tls = tls, finalMask = finalMask)
            }
            Protocol.HTTP, Protocol.SOCKS -> {
                val account = serverObject?.arrayValue("users")?.firstOrNull() as? JsonObject
                Node(name, protocol, address, port,
                    username = settings.string("user") ?: account?.string("user").orEmpty(),
                    password = settings.string("pass") ?: account?.string("pass").orEmpty(),
                    tls = tls, transport = transport, finalMask = finalMask)
            }
            Protocol.SHADOWSOCKS -> Node(
                name = name,
                type = Protocol.SHADOWSOCKS,
                server = address,
                serverPort = port,
                method = settings.string("method") ?: serverObject?.string("method").orEmpty(),
                password = settings.string("password") ?: serverObject?.string("password").orEmpty(),
                tls = tls,
                transport = transport,
                finalMask = finalMask,
                multiplex = multiplex,
                tcpFastOpen = sockopt?.boolean("tcpFastOpen") == true
            )
        }
    }

    private fun parseTls(
        security: String,
        tlsSettings: JsonObject?,
        realitySettings: JsonObject?
    ): TlsConfig? {
        if (security !in setOf("tls", "reality") && tlsSettings == null && realitySettings == null) return null
        val realityEnabled = security == "reality" || realitySettings != null
        val tls = tlsSettings ?: JsonObject(emptyMap())
        val reality = realitySettings
        val ech = tls.string("echConfigList")?.takeIf { it.isNotBlank() }?.let(::listOf) ?: emptyList()
        return TlsConfig(
            enabled = security != "none",
            serverName = (reality?.string("serverName") ?: tls.string("serverName")).orEmpty(),
            insecure = tls.boolean("allowInsecure") == true,
            alpn = tls.arrayValue("alpn")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
            utls = (reality?.string("fingerprint") ?: tls.string("fingerprint")).orEmpty(),
            ech = ech,
            // Panels pin the server certificate; without it verification fails
            // against the panel's private CA ("certificate signed by unknown authority").
            pinnedPeerCertSha256 = tls.string("pinnedPeerCertSha256").orEmpty(),
            reality = if (realityEnabled) RealityConfig(
                enabled = true,
                publicKey = (reality?.string("password") ?: reality?.string("publicKey")).orEmpty(),
                shortId = reality?.string("shortId").orEmpty(),
                spiderX = reality?.string("spiderX").orEmpty(),
                postQuantumVerify = reality?.string("mldsa65Verify").orEmpty()
            ) else null
        )
    }

    private fun parseTransport(method: String, stream: JsonObject): TransportConfig? {
        fun settings(vararg keys: String): JsonObject? = keys.firstNotNullOfOrNull { key -> stream.objectValue(key) }
        fun headers(obj: JsonObject?): Map<String, String> = obj?.objectValue("headers")?.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }?.toMap().orEmpty()

        return when (method) {
            "raw", "tcp", "" -> null
            "websocket", "ws" -> {
                val value = settings("wsSettings", "websocketSettings") ?: JsonObject(emptyMap())
                val headerMap = headers(value)
                val host = value.string("host").orEmpty().ifBlank { headerMap["Host"].orEmpty() }
                TransportConfig(
                    type = "ws", host = listOf(host).filter { it.isNotBlank() },
                    path = value.string("path").orEmpty(), headers = headerMap,
                    maxEarlyData = value.int("maxEarlyData") ?: 0,
                    earlyDataHeaderName = value.string("earlyDataHeaderName").orEmpty()
                )
            }
            "xhttp", "splithttp", "httpx", "http", "h2" -> {
                val legacy = method in setOf("http", "h2")
                val value = settings("xhttpSettings", "splithttpSettings", "httpSettings") ?: JsonObject(emptyMap())
                val extra = value["extra"]?.let { ConfigBuilder.JSON.encodeToString(JsonElement.serializer(), it) }.orEmpty()
                TransportConfig(
                    type = if (legacy) "http" else "xhttp",
                    host = listOf(value.string("host").orEmpty()).filter { it.isNotBlank() },
                    path = value.string("path").orEmpty(),
                    mode = value.string("mode").orEmpty(),
                    extra = extra
                )
            }
            "grpc" -> {
                val value = settings("grpcSettings") ?: JsonObject(emptyMap())
                TransportConfig(type = "grpc", serviceName = value.string("serviceName").orEmpty())
            }
            "httpupgrade" -> {
                val value = settings("httpupgradeSettings") ?: JsonObject(emptyMap())
                val headerMap = headers(value)
                val host = value.string("host").orEmpty().ifBlank { headerMap["Host"].orEmpty() }
                TransportConfig(
                    type = "httpupgrade", host = listOf(host).filter { it.isNotBlank() },
                    path = value.string("path").orEmpty(), headers = headerMap
                )
            }
            else -> null
        }
    }

    private fun JsonObject.objectValue(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arrayValue(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}
