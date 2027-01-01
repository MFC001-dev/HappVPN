package app.happ.vpn.core

import java.net.IDN
import java.net.URI

/** Validated user input; never resolves names over the network. */
object SiteRuleInput {
    fun tokens(text: String): List<String> = text.split(Regex("[\\s,;]+")).filter { it.isNotBlank() }.distinct()

    fun domain(value: String): String {
        val text = value.trim()
        val host = if (text.contains("://")) URI(text).host ?: error("Некорректный адрес: $text")
            else text.removePrefix("*.").removePrefix(".").trimEnd('.')
        val ascii = IDN.toASCII(host.trimEnd('.'), IDN.USE_STD3_ASCII_RULES).lowercase()
        require(ascii.length in 1..253 && ascii.split('.').all { it.length in 1..63 }) { "Некорректный домен: $text" }
        return ascii
    }

    fun domains(text: String): List<String> = tokens(text).map(::domain).distinct()
    fun ports(text: String): List<String> = tokens(text).onEach { token ->
        val parts = token.replace(':', '-').split('-')
        require(parts.size in 1..2) { "Некорректный порт: $token" }
        val values = parts.map { it.toIntOrNull() ?: error("Некорректный порт: $token") }
        require(values.all { it in 1..65535 } && values.first() <= values.last()) { "Некорректный порт: $token" }
    }.map { it.replace(':', '-') }

    fun cidrs(text: String): List<String> = tokens(text).onEach { token ->
        val ip = token.substringBefore('/')
        require(DnsInput.isIpLiteral(ip)) { "Некорректный IP: $token" }
        if ('/' in token) {
            val prefix = token.substringAfter('/').toIntOrNull() ?: error("Некорректная маска: $token")
            require(prefix in 0..if (':' in ip) 128 else 32) { "Некорректная маска: $token" }
        }
    }
}
