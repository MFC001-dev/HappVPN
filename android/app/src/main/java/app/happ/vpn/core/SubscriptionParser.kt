package app.happ.vpn.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Turns whatever the user pasted / downloaded into a list of nodes.
 *
 * Handles:
 *  * a single share link
 *  * many share links separated by newlines
 *  * a base64 blob that decodes to the above (how most subscription panels answer)
 *  * an Xray JSON subscription (array of configs, one config, or bare outbounds)
 */
object SubscriptionParser {

    data class Result(
        val nodes: List<Node>,
        val decodedText: String,
        val serverAddressResolveEnabled: Boolean = false,
        val serverAddressResolveDnsDomain: String = "",
        val serverAddressResolveDnsIp: String = ""
    )

    /** Traffic and expiry from a Happ / 3X-UI / Marzban `subscription-userinfo` header. */
    data class Quota(
        val upload: Long = 0L,
        val download: Long = 0L,
        val total: Long = 0L,
        val expire: Long = 0L,
        val title: String? = null
    ) {
        val used: Long get() = upload + download
    }

    fun quota(headers: Map<String, List<String>>, body: String): Quota {
        val lowered = headers.mapKeys { it.key.lowercase() }
        val fromHeader = lowered["subscription-userinfo"]?.firstOrNull()
        val fromBody = body.lineSequence()
            .map { it.trim().removePrefix("#").trim() }
            .firstOrNull { it.startsWith("subscription-userinfo", ignoreCase = true) }
            ?.substringAfter(":", "")
            ?.trim()
        val raw = fromHeader ?: fromBody
        val parts = raw.orEmpty()
            .split(";")
            .mapNotNull { piece ->
                val idx = piece.indexOf("=")
                if (idx <= 0) null else piece.substring(0, idx).trim().lowercase() to piece.substring(idx + 1).trim()
            }
            .toMap()
        val title = lowered["profile-title"]?.firstOrNull()?.let(::decodeTitle)
        return Quota(
            upload = parts["upload"]?.toLongOrNull() ?: 0L,
            download = parts["download"]?.toLongOrNull() ?: 0L,
            total = parts["total"]?.toLongOrNull() ?: 0L,
            expire = parts["expire"]?.toLongOrNull() ?: 0L,
            title = title?.takeIf { it.isNotBlank() }
        )
    }

    private fun decodeTitle(raw: String): String {
        val value = raw.trim().trim('"')
        if (value.startsWith("base64:", ignoreCase = true)) {
            return runCatching {
                String(java.util.Base64.getDecoder().decode(value.substringAfter(":")), Charsets.UTF_8)
            }.getOrDefault(value)
        }
        return value
    }

    fun parse(text: String, headers: Map<String, List<String>> = emptyMap()): Result {
        val trimmed = text.trim()
        require(trimmed.isNotEmpty()) { "empty content" }

        // Xray JSON subscriptions (array of configs, one config, or bare outbounds).
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val jsonNodes = nodesFromXrayJson(trimmed)
            if (jsonNodes.isNotEmpty()) {
                val meta = happDnsMetadata(trimmed, headers)
                return Result(jsonNodes, trimmed, meta.enabled, meta.dohUrl, meta.bootstrapIp)
            }
        }

        val candidates = listOf(trimmed, maybeDecodeBase64(trimmed))
        for (candidate in candidates) {
            val nodes = parseLines(candidate)
            if (nodes.isNotEmpty()) {
                val meta = happDnsMetadata(candidate, headers)
                return Result(nodes, candidate, meta.enabled, meta.dohUrl, meta.bootstrapIp)
            }
        }
        throw IllegalArgumentException("no supported proxy links found")
    }

    /**
     * Parses an Xray JSON subscription: an array of configs, a single config object with
     * `outbounds`, or a bare `outbounds` array. Non-proxy outbounds (direct/freedom,
     * blackhole, dns) are skipped by [XrayConfigAdapter]. Names are kept verbatim —
     * same-name nodes are grouped by the UI, so no `#N` suffixing here.
     */
    fun nodesFromXrayJson(text: String): List<Node> {
        val trimmed = text.trim()
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return emptyList()
        val element = runCatching {
            Json.parseToJsonElement(trimmed)
        }.getOrNull() ?: return emptyList()
        val nodes = ArrayList<Node>()
        when (element) {
            is JsonArray -> {
                for (item in element) {
                    when (item) {
                        is JsonObject ->
                            if (item["outbounds"] is JsonArray || item["protocol"] == null) {
                                nodes += runCatching { XrayConfigAdapter.decode(item) }.getOrDefault(emptyList())
                            } else {
                                // A bare outbound object inside the array. It may carry
                                // its own remarks, which parseOutbound picks up.
                                nodes += runCatching {
                                    XrayConfigAdapter.decode(JsonObject(mapOf("outbounds" to JsonArray(listOf(item)))))
                                }.getOrDefault(emptyList())
                            }
                        is JsonArray ->
                            nodes += runCatching { XrayConfigAdapter.decode(JsonObject(mapOf("outbounds" to item))) }
                                .getOrDefault(emptyList())
                        else -> Unit
                    }
                }
            }
            is JsonObject -> {
                if (element["outbounds"] is JsonArray) {
                    nodes += runCatching { XrayConfigAdapter.decode(element) }.getOrDefault(emptyList())
                } else {
                    // A single outbound object.
                    nodes += runCatching {
                        XrayConfigAdapter.decode(JsonObject(mapOf("outbounds" to JsonArray(listOf(element)))))
                    }.getOrDefault(emptyList())
                }
            }
            else -> Unit
        }
        return nodes
    }

    private data class HappDnsMetadata(val enabled: Boolean, val dohUrl: String, val bootstrapIp: String)

    private fun happDnsMetadata(body: String, headers: Map<String, List<String>>): HappDnsMetadata {
        val values = headers.entries.associate { it.key.lowercase() to it.value.firstOrNull().orEmpty().trim() }.toMutableMap()
        body.lineSequence().forEach { raw ->
            val line = raw.trim().removePrefix("#").trim()
            val sep = line.indexOf(':')
            if (sep > 0) values.putIfAbsent(line.substring(0, sep).trim().lowercase(), line.substring(sep + 1).trim())
        }
        val enabled = values["server-address-resolve-enable"]?.let { it.equals("true", true) || it == "1" } == true
        val doh = values["server-address-resolve-dns-domain"].orEmpty()
        val ip = values["server-address-resolve-dns-ip"].orEmpty()
        return HappDnsMetadata(enabled && doh.startsWith("https://", true) && DnsInput.isIpLiteral(ip), doh, ip)
    }

    private fun parseLines(text: String): List<Node> {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        val nodes = ArrayList<Node>(lines.size)
        for (line in lines) {
            if (!line.contains("://")) continue
            val node = ShareLinkParser.tryParse(line) ?: continue
            // Names are kept verbatim: same-name nodes are grouped by the UI.
            nodes.add(node)
        }
        return nodes
    }

    private fun maybeDecodeBase64(value: String): String {
        val compact = value.replace("\n", "").replace("\r", "").trim()
        if (compact.length < 16) return value
        if (!compact.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' || it == '-' || it == '_' }) {
            return value
        }
        val decoded = ShareLinkParser.decodeBase64(compact)
        return if (decoded.contains("://")) decoded else value
    }
}
