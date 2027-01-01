package app.happ.vpn.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * App-wide tunables. Everything here ends up in the generated Xray config, in the
 * Android VpnService builder, or in the subscription request ([DeviceId]).
 *
 * Every field has a default, so a settings blob written by an older build still loads.
 */
const val DEFAULT_REMOTE_DNS = "https://1.1.1.1/dns-query"

@Serializable
data class Settings(
    val enableIPv6: Boolean = false,
    val strictRoute: Boolean = false,
    val endpointIndependentNat: Boolean = true,
    val tunAddress4: String = "172.19.0.1/30",
    val tunAddress6: String = "fdfe:dcba:9876::1/126",
    val mtu: Int = 1400,
    val tunStack: TunStack = TunStack.SYSTEM,
    /** Remote resolver for app/system DNS; DoH avoids UDP/53 transport failures through some nodes. */
    val remoteDns: String = DEFAULT_REMOTE_DNS,

    /**
     * Plain-UDP resolver used by libXray's Android-aware Go resolver to look up proxy and
     * DoH/DoT server hostnames without routing the bootstrap query back into the VPN.
     */
    val bootstrapDns: String = "1.1.1.1",
    val logLevel: LogLevel = LogLevel.WARNING,

    /** Legacy switch kept only so old blobs still load; [routingMode] is what counts now. */
    val bypassLan: Boolean = true,

    /** What skips the tunnel: nothing, private networks, LAN only, or LAN + mainland China. */
    val routingMode: RoutingMode = RoutingMode.BYPASS_PRIVATE,

    val sniffEnabled: Boolean = true,
    val sniffers: List<String> = Routing.SNIFFERS,
    val sniffTimeoutSeconds: Int = 5,

    val fakeIpEnabled: Boolean = false,
    val fakeIp4Range: String = Routing.DEFAULT_FAKEIP4,

    /** Multi-node profile behaviour: pick the fastest or let the user choose. */
    val groupMode: GroupMode = GroupMode.SELECTOR,
    val urlTestUrl: String = "http://cp.cloudflare.com/generate_204",
    val urlTestIntervalSeconds: Int = 180,
    val urlTestToleranceMs: Int = 50,

    /** Legacy settings blobs had no master switch: keep their rules enabled on upgrade. */
    val splitTunnelEnabled: Boolean = true,
    val splitTunnelDefault: RuleTarget = RuleTarget.PROXY,

    /** Per-app routing inside Xray (UID process matcher), not VpnService allow/deny lists. */
    val packageMode: PackageMode = PackageMode.ALL,
    val packages: List<String> = emptyList(),

    /** User rules, evaluated before the [routingMode] bypass rules. */
    val routeRules: List<RouteRule> = emptyList(),

    /** Legacy sing-box `.srs` sets kept when reading old backups; Xray uses bundled `.dat` geodata. */
    val ruleSets: List<RuleSet> = emptyList(),

    /** How the node list is ordered on the home screen. */
    val nodeSortOrder: NodeSortOrder = NodeSortOrder.DEFAULT,

    // ------------------------------------------------------------------ proxy sharing
    // Same idea as Happ's "HTTP / SOCKS proxy": an extra Xray inbound on the phone, so other
    // devices on the network (or a desktop browser) can use this tunnel through a plain proxy.

    val httpShareEnabled: Boolean = false,
    val httpSharePort: Int = 8888,
    val socksShareEnabled: Boolean = false,
    val socksSharePort: Int = 1080,
    /** Optional auth for both inbounds. Empty user means "open on the local network". */
    val shareUser: String = "",
    val sharePassword: String = "",
    /** Listen on 0.0.0.0 (other devices) instead of 127.0.0.1 (this device only). */
    val shareBindAllInterfaces: Boolean = true,

    val autoConnect: Boolean = false,
    val autoConnectOnBoot: Boolean = false,
    val showTrafficInNotification: Boolean = true,

    /**
     * The one device identity sent with every subscription request — see [DeviceId].
     * Defaults to [DeviceId.SHARED], the same constant on every install, so a panel that counts
     * devices by identifier counts one device. Empty string means: do not identify at all.
     */
    val deviceId: String = DeviceId.SHARED
) {
    /**
     * Routing mode with the old switch folded in: a blob that only knows `bypassLan = false`
     * meant "proxy everything", and that is what it still means after [routingMode] appeared.
     */
    val effectiveRoutingMode: RoutingMode
        get() = if (routingMode == RoutingMode.BYPASS_PRIVATE && !bypassLan) RoutingMode.GLOBAL else routingMode

    companion object {
        val DNS_PRESETS = listOf(
            DEFAULT_REMOTE_DNS,
            "https://8.8.8.8/dns-query",
            "1.1.1.1",
            "8.8.8.8",
            "9.9.9.9",
            "tls://1.1.1.1",
            "tls://8.8.8.8"
        )
    }
}

/** Upgrades the old factory-default UDP resolver without overriding other user DNS choices. */
fun Settings.withDnsTransportUpgrade(): Settings =
    if (remoteDns.trim() == "1.1.1.1") copy(remoteDns = DEFAULT_REMOTE_DNS) else this

enum class TunStack(val wire: String) {
    @SerialName("system") SYSTEM("system"),

    @SerialName("gvisor") GVISOR("gvisor"),

    @SerialName("mixed") MIXED("mixed")
}

enum class LogLevel(val wire: String) {
    @SerialName("trace") TRACE("trace"),

    @SerialName("debug") DEBUG("debug"),

    @SerialName("info") INFO("info"),

    @SerialName("warning") WARNING("warning"),

    @SerialName("error") ERROR("error"),

    @SerialName("fatal") FATAL("fatal"),

    @SerialName("panic") PANIC("panic")
}
