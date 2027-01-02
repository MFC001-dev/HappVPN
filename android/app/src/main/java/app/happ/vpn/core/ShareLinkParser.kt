package app.happ.vpn.core

import java.net.URLDecoder
import java.util.Base64
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put

/**
 * Parses proxy share links (the formats used by v2rayN / v2rayNG / Shadowrocket / Streisand):
 *
 *  * `vless://uuid@host:port?...#name`
 *  * `vmess://<base64 json>`
 *  * `trojan://password@host:port?...#name`
 *  * `ss://<base64(method:password)>@host:port#name`   (SIP002)
 *  * `ss://method:password@host:port#name`             (plain)
 */
object ShareLinkParser {

    class ParseException(message: String) : IllegalArgumentException(message)

    /** Parses one link. Returns null when the scheme is not a supported proxy link. */
    fun tryParse(link: String): Node? = try {
        parse(link)
    } catch (e: Exception) {
        null
    }

    fun parse(link: String): Node {
        val raw = link.trim()
        val schemeEnd = raw.indexOf("://")
        if (schemeEnd <= 0) throw ParseException("not a share link: $raw")
        val scheme = raw.substring(0, schemeEnd).lowercase()
        val protocol = Protocol.fromScheme(scheme) ?: throw ParseException("unsupported scheme: $scheme")
        return when (protocol) {
            Protocol.VMESS -> parseVmess(raw.substring(schemeEnd + 3))
            else -> parseUri(protocol, raw)
        }
    }

    // ---------------------------------------------------------------- vless / trojan / ss

    private fun parseUri(protocol: Protocol, raw: String): Node {
        val schemeEnd = raw.indexOf("://")
        val rest = raw.substring(schemeEnd + 3)

        var fragment = ""
        val hashIndex = rest.lastIndexOf('#')
        val withoutFragment = if (hashIndex >= 0) {
            fragment = decode(raw.substring(schemeEnd + 3 + hashIndex + 1))
            rest.substring(0, hashIndex)
        } else {
            rest
        }

        val queryIndex = withoutFragment.indexOf('?')
        val query = if (queryIndex >= 0) parseQuery(withoutFragment.substring(queryIndex + 1)) else emptyMap()
        var authority = if (queryIndex >= 0) withoutFragment.substring(0, queryIndex) else withoutFragment
        if (protocol == Protocol.SHADOWSOCKS && '@' !in authority) {
            val legacy = decodeBase64(authority)
            if ('@' in legacy) authority = legacy
        }

        val atIndex = authority.lastIndexOf('@')
        val userInfo = if (atIndex >= 0) authority.substring(0, atIndex) else ""
        val hostPort = (if (atIndex >= 0) authority.substring(atIndex + 1) else authority).removeSuffix("/")

        val defaultPort = when {
            raw.startsWith("http://", true) -> 80
            protocol == Protocol.SOCKS -> 1080
            else -> 443
        }
        val (host, port) = splitHostPort(hostPort, defaultPort)
        require(host.isNotBlank() && host.none { it.isWhitespace() || it in "/?#" } && port in 1..65535) { "invalid server address" }
        val name = fragment.ifBlank { defaultName(protocol, host, port) }

        return when (protocol) {
            Protocol.VLESS -> Node(
                name = name,
                type = Protocol.VLESS,
                server = host,
                serverPort = port,
                uuid = decode(userInfo),
                flow = query["flow"].orEmpty(),
                encryption = query["encryption"].orEmpty().ifBlank { "none" },
                tls = tlsFromQuery(query, host, protocol),
                transport = transportFromQuery(query, protocol),
                multiplex = multiplexFromQuery(query)
            )

            Protocol.TROJAN -> Node(
                name = name,
                type = Protocol.TROJAN,
                server = host,
                serverPort = port,
                password = decode(userInfo),
                tls = tlsFromQuery(query, host, protocol),
                transport = transportFromQuery(query, protocol)
            )

            Protocol.HYSTERIA2 -> {
                require(userInfo.isNotBlank()) { "Hysteria2: missing authentication" }
                val obfs = query["obfs"].orEmpty()
                val maskPassword = query["obfs-password"].orEmpty()
                require(obfs.isEmpty() || (obfs == "salamander" && maskPassword.isNotEmpty())) { "Hysteria2: unsupported obfs or missing password" }
                val mask = if (obfs.isEmpty()) "" else buildJsonObject {
                    put("udp", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "salamander")
                            put("settings", buildJsonObject { put("password", maskPassword) })
                        })
                    })
                }.toString()
                Node(name, protocol, host, port,
                    password = decodeCredential(userInfo), finalMask = mask,
                    tls = tlsFromQuery(query + mapOf("security" to "tls", "allowInsecure" to (query["insecure"] ?: query["allowInsecure"].orEmpty())), host, protocol))
            }
            Protocol.HTTP, Protocol.SOCKS -> {
                val username = decodeCredential(userInfo.substringBefore(':'))
                val password = decodeCredential(userInfo.substringAfter(':', ""))
                Node(name, protocol, host, port, username = username, password = password,
                    tls = if (raw.startsWith("https://", true)) tlsFromQuery(query + ("security" to "tls"), host, protocol) else null)
            }
            Protocol.SHADOWSOCKS -> parseShadowsocks(name, userInfo, host, port, query)
            Protocol.VMESS -> error("unreachable")
        }
    }

    private fun parseShadowsocks(
        name: String,
        userInfo: String,
        host: String,
        port: Int,
        query: Map<String, String>
    ): Node {
        var method = ""
        var password = ""
        if (userInfo.contains(':')) {
            method = decodeCredential(userInfo.substringBefore(':'))
            password = decodeCredential(userInfo.substringAfter(':'))
        } else if (userInfo.isNotEmpty()) {
            val decoded = decodeBase64(decodeCredential(userInfo))
            if (decoded.contains(':')) {
                method = decoded.substringBefore(':')
                password = decoded.substringAfter(':')
            } else {
                password = decoded
            }
        }
        if (method.isEmpty()) method = query["method"].orEmpty()
        if (password.isEmpty()) password = query["password"].orEmpty()
        if (method.isEmpty()) throw ParseException("shadowsocks: no method")

        // v2rayN style links pack "plugin;opts" into a single parameter, while the config
        // needs the two halves separately (plugin / plugin_opts).
        val rawPlugin = query["plugin"].orEmpty()
        var plugin = rawPlugin
        var pluginOpts = query["plugin-opts"].orEmpty()
        if (pluginOpts.isEmpty() && rawPlugin.contains(';')) {
            plugin = rawPlugin.substringBefore(';')
            pluginOpts = rawPlugin.substringAfter(';')
        }
        val network = query["network"]?.takeIf { it.isNotEmpty() }?.split(",") ?: emptyList()

        return Node(
            name = name,
            type = Protocol.SHADOWSOCKS,
            server = host,
            serverPort = port,
            method = method,
            password = password,
            plugin = plugin,
            pluginOpts = pluginOpts,
            network = network,
            multiplex = multiplexFromQuery(query)
        )
    }

    // ---------------------------------------------------------------- vmess

    private fun parseVmess(payload: String): Node {
        val json = decodeBase64(payload.trim())
        if (json.isBlank()) throw ParseException("vmess: empty payload")
        val root = ConfigBuilder.JSON.parseToJsonElement(json) as? kotlinx.serialization.json.JsonObject
            ?: throw ParseException("vmess: not an object")

        fun str(key: String): String =
            (root[key] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()

        fun int(key: String): Int = str(key).toIntOrNull() ?: 0

        val address = str("add").ifBlank { str("host") }
        val port = int("port")
        if (address.isBlank() || port <= 0) throw ParseException("vmess: missing add/port")

        val networkRaw = str("net").lowercase()
        val network = when (networkRaw) {
            "", "tcp" -> emptyList()
            "h2", "http" -> listOf("tcp")
            "ws", "websocket" -> listOf("tcp")
            "grpc", "gun" -> listOf("tcp")
            "quic" -> listOf("udp")
            else -> listOf(networkRaw)
        }

        val security = str("security").lowercase()
        val hostHeader = str("host")
        val tls = when {
            security == "tls" || security == "reality" -> TlsConfig(
                enabled = true,
                serverName = str("sni").ifBlank { hostHeader.ifBlank { address } },
                insecure = false,
                alpn = str("alpn").split(",").filter { it.isNotBlank() }
            )

            else -> null
        }

        val path = str("path")
        val serviceName = str("serviceName").ifBlank { str("path") }
        val transportType = when (networkRaw) {
            "ws", "websocket" -> "ws"
            "h2", "http" -> "http"
            "xhttp", "splithttp", "httpx" -> "xhttp"
            "grpc", "gun" -> "grpc"
            "quic" -> "quic"
            "httpupgrade" -> "httpupgrade"
            else -> ""
        }
        val transport = if (transportType.isEmpty()) null else TransportConfig(
            type = transportType,
            host = listOf(hostHeader).filter { it.isNotBlank() && transportType in setOf("http", "xhttp") },
            path = if (transportType in setOf("ws", "http", "xhttp", "httpupgrade")) path else "",
            serviceName = if (transportType == "grpc") serviceName else "",
            mode = if (transportType == "xhttp") str("mode") else "",
            extra = if (transportType == "xhttp") str("extra") else "",
            headers = parseHeaderJson(str("headers")).let { map ->
                if (transportType == "ws" && map.containsKey("Host")) {
                    mapOf("Host" to map.getValue("Host"))
                } else {
                    emptyMap()
                }
            },
            maxEarlyData = 0
        )

        val uuid = str("id")
        val alterId = int("aid")
        return Node(
            name = str("ps").ifBlank { defaultName(Protocol.VMESS, address, port) },
            type = Protocol.VMESS,
            server = address,
            serverPort = port,
            uuid = uuid,
            security = str("scy").ifBlank { "auto" },
            alterId = alterId,
            globalPadding = alterId == 0,
            authenticatedLength = alterId == 0,
            network = network,
            tls = tls,
            transport = transport
        )
    }

    // ---------------------------------------------------------------- helpers

    private fun tlsFromQuery(query: Map<String, String>, host: String, protocol: Protocol): TlsConfig? {
        val security = query["security"].orEmpty().lowercase()
        if (security != "tls" && security != "reality") return null
        val realityKey = query["pbk"].orEmpty()
        return TlsConfig(
            enabled = true,
            serverName = query["sni"].orEmpty().ifBlank { host },
            insecure = query["allowInsecure"]?.equals("1", true) == true ||
                query["allowInsecure"]?.equals("true", true) == true,
            alpn = query["alpn"].orEmpty().split(",").filter { it.isNotBlank() },
            utls = query["fp"].orEmpty(),
            ech = query["ech"]?.takeIf { it.isNotBlank() }?.let(::listOf) ?: emptyList(),
            reality = if (security == "reality") {
                RealityConfig(
                    enabled = true,
                    publicKey = realityKey,
                    shortId = query["sid"].orEmpty(),
                    spiderX = query["spx"].orEmpty(),
                    postQuantumVerify = query["pqv"].orEmpty()
                )
            } else {
                null
            }
        )
    }

    private fun transportFromQuery(query: Map<String, String>, protocol: Protocol): TransportConfig? {
        val type = query["type"].orEmpty().lowercase()
        if (type.isEmpty() || type == "tcp" || type == "raw") return null
        val normalizedType = when (type) {
            "ws", "websocket" -> "ws"
            "h2", "http" -> "http"
            "xhttp", "splithttp", "httpx" -> "xhttp"
            "grpc", "gun" -> "grpc"
            "httpupgrade" -> "httpupgrade"
            "quic" -> "quic"
            else -> type
        }
        val host = query["host"].orEmpty()
        val serviceName = query["serviceName"].orEmpty().ifBlank { query["path"].orEmpty() }
        return TransportConfig(
            type = normalizedType,
            host = listOf(host).filter { it.isNotBlank() },
            path = query["path"].orEmpty().let { if (normalizedType == "grpc") "" else it },
            serviceName = if (normalizedType == "grpc") serviceName else "",
            maxEarlyData = query["ed"].orEmpty().toIntOrNull() ?: 0,
            earlyDataHeaderName = query["eh"].orEmpty(),
            mode = if (normalizedType == "xhttp") query["mode"].orEmpty() else "",
            extra = if (normalizedType == "xhttp") query["extra"].orEmpty() else "",
            headers = if (normalizedType == "ws" && host.isNotBlank()) mapOf("Host" to host) else emptyMap()
        )
    }

    private fun multiplexFromQuery(query: Map<String, String>): MultiplexConfig? {
        val enabled = query["xmux"] != null || query["mux"]?.equals("1", true) == true ||
            query["multiplex"]?.equals("true", true) == true
        if (!enabled) return null
        return MultiplexConfig(
            enabled = true,
            protocol = query["xmux-protocol"].orEmpty().ifBlank { "h2mux" },
            maxConnections = query["xmux-max"].orEmpty().toIntOrNull() ?: 0,
            padding = query["xmux-padding"]?.equals("true", true) == true
        )
    }

    private fun parseHeaderJson(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return try {
            val element = ConfigBuilder.JSON.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
                ?: return emptyMap()
            element.entries.associate { (key, value) ->
                val text = (value as? kotlinx.serialization.json.JsonArray)
                    ?.firstOrNull()
                    ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                    ?: (value as? kotlinx.serialization.json.JsonPrimitive)?.content
                key to text.orEmpty()
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split('&').mapNotNull { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) return@mapNotNull null
            decode(pair.substring(0, eq)) to decode(pair.substring(eq + 1))
        }.toMap()
    }

    fun splitHostPort(hostPort: String, defaultPort: Int = 443): Pair<String, Int> {
        val trimmed = hostPort.trim()
        if (trimmed.startsWith("[")) {
            val end = trimmed.indexOf(']')
            if (end > 0) {
                val host = trimmed.substring(1, end)
                val rest = trimmed.substring(end + 1)
                val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() else null
                return host to (port ?: defaultPort)
            }
        }
        val idx = trimmed.lastIndexOf(':')
        if (idx <= 0) return trimmed to defaultPort
        val port = trimmed.substring(idx + 1).toIntOrNull() ?: defaultPort
        return trimmed.substring(0, idx) to port
    }

    private fun defaultName(protocol: Protocol, host: String, port: Int) = "${protocol.wireName()} $host:$port"

    private fun decodeCredential(value: String): String = URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")

    fun decode(value: String): String = try {
        URLDecoder.decode(value.replace('+', ' '), "UTF-8")
    } catch (e: Exception) {
        value
    }

    /** Standard or URL-safe base64, padding optional. */
    fun decodeBase64(value: String): String {
        val normalized = value.trim().replace('-', '+').replace('_', '/')
        val padded = when (normalized.length % 4) {
            2 -> "$normalized=="
            3 -> "$normalized="
            else -> normalized
        }
        return try {
            String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
        } catch (e: Exception) {
            try {
                String(java.util.Base64.getUrlDecoder().decode(value.trim()), Charsets.UTF_8)
            } catch (e2: Exception) {
                ""
            }
        }
    }
}
