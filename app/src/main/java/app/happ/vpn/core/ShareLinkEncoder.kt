package app.happ.vpn.core

import java.net.URLEncoder
import java.util.Base64
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * Inverse of [ShareLinkParser]: renders a [Node] (or a whole [Profile]) back into a share link
 * in the formats understood by v2rayN / v2rayNG / Shadowrocket / Streisand:
 *
 *  * `vless://uuid@host:port?...#name`
 *  * `vmess://<base64 json>`
 *  * `trojan://password@host:port?...#name`
 *  * `ss://<base64(method:password)>@host:port#name`
 */
object ShareLinkEncoder {

    fun encode(profile: Profile): String = profile.nodes.joinToString("\n") { encode(it) }

    fun encode(profiles: List<Profile>): String = profiles.joinToString("\n\n") { encode(it) }.trim()

    fun encode(node: Node): String {
        require(node.server.isNotBlank()) { "Server host must not be empty" }
        require(node.serverPort in 1..65535) { "Port must be in 1..65535" }
        return when (node.type) {
            Protocol.VLESS -> encodeUriCredentials("vless", node.uuid, node)
            Protocol.TROJAN -> encodeUriCredentials("trojan", node.password, node)
            Protocol.VMESS -> encodeVmess(node)
            Protocol.SHADOWSOCKS -> encodeShadowsocks(node)
            Protocol.HYSTERIA2 -> encodeUriCredentials("hy2", node.password, node)
            Protocol.HTTP, Protocol.SOCKS -> {
                val scheme = if (node.type == Protocol.SOCKS) "socks5" else if (node.tls?.enabled == true) "https" else "http"
                val sb = StringBuilder("$scheme://")
                if (node.username.isNotEmpty()) sb.append(component(node.username)).append(':').append(component(node.password)).append('@')
                sb.append(authority(node))
                val query = mutableListOf<Pair<String, String>>()
                addTlsQuery(query, node.tls)
                appendQuery(sb, query)
                sb.append('#').append(component(node.name))
                sb.toString()
            }
        }
    }

    // ---------------------------------------------------------------- vless / trojan

    private fun encodeUriCredentials(scheme: String, credential: String, node: Node): String {
        require(credential.isNotEmpty()) { "$scheme credential must not be empty" }

        val query = mutableListOf<Pair<String, String>>()
        val encryption = if (node.type == Protocol.VLESS) node.encryption.ifBlank { "none" } else ""
        query.add("encryption" to encryption)
        query.add("security" to securityName(node.tls))
        addTlsQuery(query, node.tls)
        if (node.type == Protocol.HYSTERIA2 && node.finalMask.isNotBlank()) {
            val mask = runCatching { ConfigBuilder.JSON.parseToJsonElement(node.finalMask) as? JsonObject }.getOrNull()
            val udp = (mask?.get("udp") as? JsonArray)?.firstOrNull() as? JsonObject
            val password = ((udp?.get("settings") as? JsonObject)?.get("password") as? JsonPrimitive)?.content
            if ((udp?.get("type") as? JsonPrimitive)?.content == "salamander" && !password.isNullOrEmpty()) {
                query.add("obfs" to "salamander")
                query.add("obfs-password" to password)
            }
        }
        if (node.type == Protocol.VLESS && node.flow.isNotBlank()) {
            query.add("flow" to node.flow)
        }
        addTransportQuery(query, node.transport)
        addMultiplexQuery(query, node.multiplex)

        val sb = StringBuilder()
        sb.append(scheme).append("://").append(component(credential)).append('@').append(authority(node))
        appendQuery(sb, query)
        sb.append('#').append(component(node.name.ifBlank { "$scheme ${node.server}:${node.serverPort}" }))
        return sb.toString()
    }

    // ---------------------------------------------------------------- vmess

    private fun encodeVmess(node: Node): String {
        require(node.uuid.isNotEmpty()) { "vmess UUID must not be empty" }

        val transport = node.transport
        val network = when (transport?.let { it.type.lowercase(Locale.ROOT) }) {
            "ws", "websocket" -> "ws"
            "h2", "http" -> "http"
            "grpc" -> "grpc"
            "httpupgrade" -> "httpupgrade"
            "quic" -> "quic"
            "xhttp", "splithttp" -> "xhttp"
            else -> if (node.network.contains("udp")) "quic" else "tcp"
        }

        val tls = node.tls?.takeIf { it.enabled }
        val reality = tls?.reality?.takeIf { it.enabled }
        val host = when (network) {
            "ws" -> transport?.let { it.headers["Host"] ?: it.host.firstOrNull() }.orEmpty()
            "http" -> transport?.host?.firstOrNull().orEmpty()
            else -> ""
        }
        val path = transport?.path.orEmpty()

        val security = when {
            reality != null -> "reality"
            tls != null -> "tls"
            else -> "none"
        }
        val tlsName = if (security == "none") "" else security
        val headers = if (network == "ws" && host.isNotBlank()) "{\"Host\":\"${jsonEscape(host)}\"}" else "{}"

        val fields = linkedMapOf(
            "v" to "2",
            "ps" to node.name.ifBlank { "vmess ${node.server}:${node.serverPort}" },
            "add" to node.server,
            "port" to node.serverPort.toString(),
            "id" to node.uuid,
            "aid" to node.alterId.toString(),
            "scy" to node.security.ifBlank { "auto" },
            "net" to network,
            "type" to "none",
            "host" to host,
            "path" to path,
            "tls" to tlsName,
            "security" to security,
            "sni" to tls?.serverName.orEmpty(),
            "alpn" to tls?.alpn.orEmpty().joinToString(","),
            "fp" to tls?.utls.orEmpty(),
            "pbk" to reality?.publicKey.orEmpty(),
            "sid" to reality?.shortId.orEmpty(),
            "spx" to reality?.spiderX.orEmpty(),
            "pqv" to reality?.postQuantumVerify.orEmpty(),
            "ech" to tls?.ech?.firstOrNull().orEmpty(),
            "serviceName" to transport?.serviceName.orEmpty(),
            "mode" to transport?.mode.orEmpty(),
            "extra" to transport?.extra.orEmpty(),
            "headers" to headers
        )

        val json = fields.entries.joinToString(",", "{", "}") { (key, value) ->
            "\"" + jsonEscape(key) + "\":\"" + jsonEscape(value) + "\""
        }
        return "vmess://" + Base64.getEncoder().withoutPadding().encodeToString(json.toByteArray(Charsets.UTF_8))
    }

    // ---------------------------------------------------------------- shadowsocks

    private fun encodeShadowsocks(node: Node): String {
        require(node.method.isNotBlank()) { "Shadowsocks method must not be empty" }
        require(node.password.isNotEmpty()) { "Shadowsocks password must not be empty" }

        val userInfo = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("${node.method}:${node.password}".toByteArray(Charsets.UTF_8))

        val query = mutableListOf<Pair<String, String>>()
        if (node.plugin.isNotBlank()) {
            val plugin = if (node.pluginOpts.isBlank()) node.plugin else "${node.plugin};${node.pluginOpts}"
            query.add("plugin" to plugin)
        }
        if (node.network.isNotEmpty()) {
            query.add("network" to node.network.joinToString(","))
        }
        addMultiplexQuery(query, node.multiplex)

        val sb = StringBuilder()
        sb.append("ss://").append(userInfo).append('@').append(authority(node))
        appendQuery(sb, query)
        sb.append('#').append(component(node.name.ifBlank { "ss ${node.server}:${node.serverPort}" }))
        return sb.toString()
    }

    // ---------------------------------------------------------------- query pieces

    private fun addTlsQuery(query: MutableList<Pair<String, String>>, tlsValue: TlsConfig?) {
        val tls = tlsValue?.takeIf { it.enabled } ?: return
        if (tls.serverName.isNotBlank()) query.add("sni" to tls.serverName)
        if (tls.insecure) query.add("allowInsecure" to "1")
        if (tls.alpn.isNotEmpty()) query.add("alpn" to tls.alpn.joinToString(","))
        if (tls.utls.isNotBlank()) query.add("fp" to tls.utls)
        if (tls.ech.isNotEmpty() && tls.reality?.enabled != true) query.add("ech" to tls.ech.first())

        val reality = tls.reality?.takeIf { it.enabled } ?: return
        if (reality.publicKey.isNotBlank()) query.add("pbk" to reality.publicKey)
        if (reality.shortId.isNotBlank()) query.add("sid" to reality.shortId)
        if (reality.spiderX.isNotBlank()) query.add("spx" to reality.spiderX)
        if (reality.postQuantumVerify.isNotBlank()) query.add("pqv" to reality.postQuantumVerify)
    }

    private fun addTransportQuery(query: MutableList<Pair<String, String>>, transport: TransportConfig?) {
        if (transport == null) {
            query.add("type" to "tcp")
            return
        }
        val type = when (val raw = transport.type.lowercase(Locale.ROOT)) {
            "websocket" -> "ws"
            "h2" -> "http"
            else -> raw
        }
        query.add("type" to type)

        val host = transport.headers["Host"] ?: transport.host.firstOrNull().orEmpty()
        if (host.isNotBlank()) query.add("host" to host)
        if (transport.path.isNotBlank()) query.add("path" to transport.path)
        if (transport.serviceName.isNotBlank()) query.add("serviceName" to transport.serviceName)
        if (transport.maxEarlyData > 0) query.add("ed" to transport.maxEarlyData.toString())
        if (transport.earlyDataHeaderName.isNotBlank()) query.add("eh" to transport.earlyDataHeaderName)
        if (type == "xhttp") {
            if (transport.mode.isNotBlank()) query.add("mode" to transport.mode)
            if (transport.extra.isNotBlank()) query.add("extra" to transport.extra)
        }
        if (transport.method.isNotBlank()) query.add("method" to transport.method)
    }

    private fun addMultiplexQuery(query: MutableList<Pair<String, String>>, multiplexValue: MultiplexConfig?) {
        val multiplex = multiplexValue?.takeIf { it.enabled } ?: return
        query.add("mux" to "1")
        query.add("xmux-protocol" to multiplex.protocol)
        if (multiplex.maxConnections > 0) query.add("xmux-max" to multiplex.maxConnections.toString())
        if (multiplex.padding) query.add("xmux-padding" to "true")
    }

    // ---------------------------------------------------------------- helpers

    private fun securityName(tls: TlsConfig?): String = when {
        tls == null || !tls.enabled -> "none"
        tls.reality?.enabled == true -> "reality"
        else -> "tls"
    }

    private fun authority(node: Node): String {
        var host = node.server.trim().removeSurrounding("[", "]")
        if (host.contains(':')) host = "[$host]"
        return "$host:${node.serverPort}"
    }

    private fun appendQuery(sb: StringBuilder, query: List<Pair<String, String>>) {
        val parts = query.filter { it.second.isNotEmpty() }
        if (parts.isEmpty()) return
        sb.append('?')
        parts.forEachIndexed { index, (key, value) ->
            if (index > 0) sb.append('&')
            sb.append(component(key)).append('=').append(component(value))
        }
    }

    private fun component(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())
            .replace("+", "%20")
            .replace("%7E", "~")

    private fun jsonEscape(value: String): String {
        val sb = StringBuilder()
        for (c in value) {
            when (c) {
                '\u000C' -> sb.append("\\f")
                '\r' -> sb.append("\\r")
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\t' -> sb.append("\\t")
                '\n' -> sb.append("\\n")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }
}
