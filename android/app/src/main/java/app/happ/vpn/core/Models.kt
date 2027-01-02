package app.happ.vpn.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * One proxy node. This is the single source of truth for a server entry; the Xray JSON config
 * is derived from it by [ConfigBuilder].
 */
@Serializable
data class Node(
    val name: String,
    val type: Protocol,
    val server: String,
    val serverPort: Int,

    // VLESS
    val uuid: String = "",
    val flow: String = "",
    /** VLESS encryption string from the panel ("none" or ML-KEM "mlkem768x25519plus..."). */
    val encryption: String = "",

    // VMess
    val security: String = "auto",
    val alterId: Int = 0,
    val globalPadding: Boolean = false,
    val authenticatedLength: Boolean = false,

    // Trojan / Shadowsocks
    val password: String = "",
    val method: String = "",
    val plugin: String = "",
    val pluginOpts: String = "",

    // network
    val network: List<String> = emptyList(),

    // TLS
    val tls: TlsConfig? = null,

    // transport
    val transport: TransportConfig? = null,

    /** Raw JSON of Xray streamSettings.finalmask (e.g. Sudoku mask); passed through verbatim. */
    val finalMask: String = "",

    // multiplex
    val multiplex: MultiplexConfig? = null,

    // dialer options (mapped to Xray streamSettings.sockopt where supported)
    val tcpFastOpen: Boolean = false,
    val udpFragment: Boolean = false,
    val connectTimeoutSeconds: Int = 0,
    val username: String = ""
) {
    /** Stable tag used for this node in generated Xray configs and UI state. */
    val tag: String
        get() = name.ifBlank { server }
}

/** Stable cross-platform key for remembering an individually removed subscription server. */
fun nodeRemovalKey(node: Node): String = listOf(
    node.name.trim().lowercase(Locale.ROOT),
    node.server.trim().lowercase(Locale.ROOT),
    node.serverPort.toString(),
    node.type.name.lowercase(Locale.ROOT)
).joinToString("\u001f")

enum class Protocol {
    @SerialName("vless") VLESS,

    @SerialName("vmess") VMESS,

    @SerialName("trojan") TROJAN,

    @SerialName("shadowsocks") SHADOWSOCKS,
    @SerialName("hysteria2") HYSTERIA2,
    @SerialName("http") HTTP,
    @SerialName("socks") SOCKS;

    companion object {
        fun fromScheme(scheme: String): Protocol? = when (scheme.lowercase()) {
            "vless" -> VLESS
            "vmess" -> VMESS
            "trojan" -> TROJAN
            "ss" -> SHADOWSOCKS
            "hy2", "hysteria2" -> HYSTERIA2
            "http", "https" -> HTTP
            "socks", "socks5" -> SOCKS
            else -> null
        }

        fun fromName(name: String): Protocol? = when (name.lowercase()) {
            "vless" -> VLESS
            "vmess" -> VMESS
            "trojan" -> TROJAN
            "shadowsocks", "ss" -> SHADOWSOCKS
            "hysteria", "hy2", "hysteria2" -> HYSTERIA2
            "http", "https" -> HTTP
            "socks", "socks5" -> SOCKS
            else -> null
        }
    }
}

@Serializable
data class TlsConfig(
    val enabled: Boolean = true,
    val serverName: String = "",
    val insecure: Boolean = false,
    val alpn: List<String> = emptyList(),
    val utls: String = "",
    /** ECH configs, base64 (`ech` extension), as handed out by `--ech` tooling or a share link. */
    val ech: List<String> = emptyList(),
    /** Hex SHA-256 of the pinned peer certificate; bypasses CA verification. */
    val pinnedPeerCertSha256: String = "",
    val reality: RealityConfig? = null
)

@Serializable
data class RealityConfig(
    val enabled: Boolean = true,
    val publicKey: String = "",
    val shortId: String = "",
    val spiderX: String = "",
    val postQuantumVerify: String = ""
)

@Serializable
data class TransportConfig(
    val type: String,
    // http / httpupgrade
    val host: List<String> = emptyList(),
    val path: String = "",
    val method: String = "",
    val headers: Map<String, String> = emptyMap(),
    // websocket
    val maxEarlyData: Int = 0,
    val earlyDataHeaderName: String = "",
    // grpc / XHTTP
    val serviceName: String = "",
    /** XHTTP mode: auto, packet-up, stream-up, or stream-one. */
    val mode: String = "",
    /** Opaque XHTTP extra JSON from modern Xray share links. */
    val extra: String = ""
)

@Serializable
data class MultiplexConfig(
    val enabled: Boolean = true,
    val protocol: String = "h2mux",
    val maxConnections: Int = 0,
    val padding: Boolean = false
)

/**
 * A saved profile: either a single manually added node or a subscription holding many nodes.
 */
@Serializable
data class Profile(
    val id: String,
    val name: String,
    val type: ProfileType,
    val nodes: List<Node>,
    /** Node identities explicitly removed from this subscription; kept across refreshes. */
    val excludedNodeKeys: List<String> = emptyList(),
    /** Set when the profile came from a subscription URL. */
    val subscriptionUrl: String = "",
    val serverAddressResolveEnabled: Boolean = false,
    val serverAddressResolveDnsDomain: String = "",
    val serverAddressResolveDnsIp: String = "",
    val autoUpdate: Boolean = false,
    val autoUpdateIntervalMinutes: Int = 1440,
    val lastUpdated: Long = 0L,
    /** Raw body of the last subscription fetch, kept for re-parse / debugging. */
    val rawContent: String = "",
    /** Bytes reported by the panel header `subscription-userinfo`. */
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L,
    /** Unix seconds, 0 when the panel did not send an expiry. */
    val expireAt: Long = 0L
) {
    val nodeCount: Int get() = nodes.size

    /** True when the generated config wraps the nodes in a selector/urltest group. */
    val isGroup: Boolean get() = nodes.size > 1
}

enum class ProfileType {
    @SerialName("local") LOCAL,

    @SerialName("subscription") SUBSCRIPTION
}
