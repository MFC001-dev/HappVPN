package app.happ.vpn.data

import android.content.Context
import app.happ.vpn.core.GroupMode
import app.happ.vpn.core.Settings
import app.happ.vpn.core.withDnsTransportUpgrade
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

class AppSettings private constructor(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("happ-settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _current = MutableStateFlow(read())
    val current: StateFlow<Settings> = _current.asStateFlow()

    private fun read(): Settings {
        val raw = prefs.getString(KEY, null) ?: return Settings(splitTunnelEnabled = false)
        val parsed = runCatching { json.decodeFromString(Settings.serializer(), raw) }.getOrDefault(Settings())
        val migrateConnection = !prefs.getBoolean(KEY_CONNECTION_FIX, false)
        val migrateDns = !prefs.getBoolean(KEY_DNS_DOH_FIX, false)
        if (!migrateConnection && !migrateDns) return parsed

        var fixed = parsed
        if (migrateConnection) {
            // 1.0.5: selected server immediately, no url-test wait, less strict TUN.
            fixed = fixed.copy(groupMode = GroupMode.SELECTOR, strictRoute = false)
        }
        if (migrateDns) {
            // Keep the same resolver, but use DoH through the proxy instead of UDP/53, which
            // some Xray nodes/networks do not carry reliably for browser DNS.
            fixed = fixed.withDnsTransportUpgrade()
        }

        val editor = prefs.edit().putString(KEY, json.encodeToString(Settings.serializer(), fixed))
        if (migrateConnection) editor.putBoolean(KEY_CONNECTION_FIX, true)
        if (migrateDns) editor.putBoolean(KEY_DNS_DOH_FIX, true)
        editor.apply()
        return fixed
    }

    fun update(transform: (Settings) -> Settings) {
        val next = transform(_current.value)
        _current.value = next
        prefs.edit().putString(KEY, json.encodeToString(Settings.serializer(), next)).apply()
    }

    val value: Settings get() = _current.value

    companion object {
        private const val KEY = "settings"
        private const val KEY_CONNECTION_FIX = "connection_fix_1_0_5"
        private const val KEY_DNS_DOH_FIX = "dns_doh_1_0_7"

        @Volatile
        private var instance: AppSettings? = null

        fun get(context: Context): AppSettings =
            instance ?: synchronized(this) { instance ?: AppSettings(context).also { instance = it } }
    }
}
