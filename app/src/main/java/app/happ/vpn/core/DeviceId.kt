package app.happ.vpn.core

import android.content.Context
import java.net.URLEncoder

/**
 * The one common device identifier the app reports to subscription panels.
 *
 * Panels that limit a plan by device count key the counter on whatever the
 * client sends when it pulls the subscription:
 *
 *  1. Legacy Marzban/V2Board/3x-ui panels look at the `device_name` /
 *     `device_id` URL parameters (which is why [SHARED] is appended to every
 *     subscription URL) and at the `X-Device-Id` / `X-Device-Name` headers.
 *
 *  2. Remnawave / Happ / INCY panels look at the `x-hwid` header plus
 *     `x-device-os`, `x-ver-os`, `x-device-model`, `x-device-locale` and a
 *     recognizable `Happ/<semver>` User-Agent. When any of these are missing
 *     they answer HTTP 200 with a single VLESS stub at `0.0.0.0:1` called
 *     "App not supported" (subscription-userinfo still returns traffic and
 *     expiry, which is why the UI shows the quota but the node list is just
 *     that one stub).
 *
 * Both layers are sent so every provider sees a legitimate Happ client.
 */
object DeviceId {

    /** The single shared ID for legacy panels. Same string on every install. */
    const val SHARED: String = "configvpn-shared-device"

    /** Client name in the User-Agent. Capitalized "Happ/" — lowercase "happ/"
     *  is not recognized by Remnawave response rules, which is why builds
     *  before this fix received the "App not supported" stub. */
    const val CLIENT: String = "Happ/${HwId.APP_VERSION}"

    /** Query parameters the legacy id is appended to. */
    val QUERY_PARAMS: List<String> = listOf("device_name", "device_id")

    /** Legacy headers (kept for compatibility with Marzban/V2Board panels). */
    val HEADER_NAMES: List<String> = listOf("X-Device-Id", "X-Device-Name")

    const val MAX_LENGTH: Int = 64

    fun forRequest(settingsValue: String?): String = when {
        settingsValue == null -> SHARED
        else -> sanitize(settingsValue)
    }

    fun sanitize(value: String): String = buildString {
        for (ch in value) {
            if (ch.code < 0x20 || ch.code == 0x7F) continue
            append(ch)
            if (length >= MAX_LENGTH) break
        }
    }.trim()

    fun isShared(id: String): Boolean = sanitize(id).isEmpty() || sanitize(id) == SHARED

    fun userAgent(id: String = SHARED): String {
        val safe = sanitize(id)
        // Real Happ Android UA: Happ/<ver>/Android/<osVersion><marker>67
        val base = "$CLIENT/Android/${HwId.osVersion()}67"
        return if (safe.isEmpty()) base else "$base (device $safe)"
    }

    fun query(id: String = SHARED, params: List<String> = QUERY_PARAMS): String {
        val safe = sanitize(id)
        if (safe.isEmpty() || params.isEmpty()) return ""
        val encoded = encode(safe)
        return params.joinToString("&") { "$it=$encoded" }
    }

    fun applyToUrl(url: String, id: String = SHARED, params: List<String> = QUERY_PARAMS): String {
        if (url.isBlank() || query(id, params).isEmpty()) return url
        val hash = url.indexOf('#')
        val head = if (hash >= 0) url.substring(0, hash) else url
        val fragment = if (hash >= 0) url.substring(hash) else ""
        val question = head.indexOf('?')
        val base = if (question >= 0) head.substring(0, question) else head
        val existing = if (question >= 0) head.substring(question + 1) else ""
        // Panels bake a per-user device_name/device_id into the link; keeping it
        // makes every client count as a separate device. Strip those params and
        // append the shared id instead (other query params are preserved).
        val drop = params.map { it.lowercase() }.toSet()
        val kept = existing.split('&')
            .filter { it.isNotBlank() && it.substringBefore('=').trim().lowercase() !in drop }
        val extra = params.joinToString("&") { "$it=${encode(sanitize(id))}" }
        val query = (kept + extra).joinToString("&")
        return "$base?$query$fragment"
    }

    /**
     * Headers for the subscription request. Requires a [Context] so that
     * [HwId.hwId] can persist the stable identifier to internal storage on
     * first use.
     */
    fun headers(context: Context, id: String = SHARED): Map<String, String> {
        val safe = sanitize(id)
        val result = LinkedHashMap<String, String>()
        result["User-Agent"] = userAgent(safe)
        result["Accept"] = "*/*"
        result["Accept-Language"] = HwId.deviceLocale()
        // Remnawave/Happ/INCY HWID headers — these are what prevent the
        // "App not supported" 0.0.0.0:1 stub response.
        result["x-hwid"] = HwId.hwId(context)
        result["x-client"] = "Happ"
        result["x-app-version"] = HwId.APP_VERSION
        result["x-device-os"] = HwId.deviceOs()
        result["x-ver-os"] = HwId.osVersion()
        result["x-device-model"] = HwId.deviceModel()
        result["x-device-locale"] = HwId.deviceLocale()
        if (safe.isNotEmpty()) {
            for (name in HEADER_NAMES) result[name] = safe
        }
        return result
    }

    /** Backwards-compatible overload used by tests and call sites that do not
     *  have a Context. Uses an empty HWID so at least the UA is correct;
     *  production paths must use the Context overload. */
    @JvmStatic @JvmOverloads
    fun headers(id: String = SHARED): Map<String, String> {
        val safe = sanitize(id)
        val result = LinkedHashMap<String, String>()
        result["User-Agent"] = userAgent(safe)
        result["Accept"] = "*/*"
        if (safe.isNotEmpty()) {
            for (name in HEADER_NAMES) result[name] = safe
        }
        return result
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
