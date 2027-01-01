package app.happ.vpn.core

/** Bootstrap resolvers must be literal addresses: validating never performs a DNS lookup. */
object DnsInput {
    fun isIpLiteral(value: String): Boolean {
        if (value.isEmpty() || value.any { it.isWhitespace() }) return false
        if (':' in value) {
            if (!value.all { it in "0123456789abcdefABCDEF:." }) return false
            return runCatching { java.net.InetAddress.getByName(value) is java.net.Inet6Address }.getOrDefault(false)
        }
        val parts = value.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' } &&
                (part.toIntOrNull() ?: -1) in 0..255
        }
    }
}
