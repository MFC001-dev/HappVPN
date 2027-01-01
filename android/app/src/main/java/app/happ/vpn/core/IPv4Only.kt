package app.happ.vpn.core

/** Runtime policy of this distribution; stored legacy preferences are not erased. */
object IPv4Only {
    fun runtimeSettings(settings: Settings): Settings = settings.copy(enableIPv6 = false)

    fun isIPv6Endpoint(value: String): Boolean {
        val raw = value.trim()
        val host = runCatching { java.net.URI(raw).host }.getOrNull()?.trim('[', ']')
            ?: raw.trim('[', ']')
        return host.contains(':') && DnsInput.isIpLiteral(host)
    }

    fun rejectIPv6Endpoint(value: String, label: String) {
        require(!isIPv6Endpoint(value)) {
            "IPv4-only: $label использует IPv6. Укажите IPv4 или домен с A-записью."
        }
    }

    fun tunAddress(value: String): Pair<String, Int> {
        val parts = value.trim().split('/')
        val ip = parts.first()
        val prefix = if (parts.size == 1) 30 else parts.getOrNull(1)?.toIntOrNull()
        require(parts.size <= 2 && ':' !in ip && DnsInput.isIpLiteral(ip) && prefix != null && prefix in 1..32) {
            "IPv4-only: некорректный IPv4-адрес TUN: $value"
        }
        return ip to prefix
    }

    fun validate(settings: Settings, profile: Profile) {
        tunAddress(settings.tunAddress4)
        rejectIPv6Endpoint(settings.remoteDns, "DNS")
        rejectIPv6Endpoint(settings.bootstrapDns, "Bootstrap DNS")
        if (settings.fakeIpEnabled) tunAddress(settings.fakeIp4Range.ifBlank { Routing.DEFAULT_FAKEIP4 })
        if (profile.serverAddressResolveEnabled) {
            rejectIPv6Endpoint(profile.serverAddressResolveDnsIp, "DNS metadata")
            rejectIPv6Endpoint(profile.serverAddressResolveDnsDomain, "DNS metadata")
        }
    }
}
