package app.happ.vpn.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.happ.vpn.core.ConfigBuilder
import app.happ.vpn.core.DeviceId
import app.happ.vpn.core.Node
import app.happ.vpn.core.delayOfFromRecord
import app.happ.vpn.core.Profile
import app.happ.vpn.core.ProfileAdapter
import app.happ.vpn.core.ProfileType
import app.happ.vpn.core.Settings
import app.happ.vpn.core.ShareLinkEncoder
import app.happ.vpn.core.ShareLinkParser
import app.happ.vpn.core.SubscriptionParser
import app.happ.vpn.data.AppSettings
import app.happ.vpn.data.ProfileStore
import app.happ.vpn.service.BoxService
import app.happ.vpn.service.ServiceBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * Holds everything the screens need. State is mirrored out of the singletons so Compose can
 * observe it; all network / file work happens off the main thread.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        /** Stored in [pings] when the handshake failed or timed out. */
        const val PING_FAILED = -1

        fun pingKey(profileId: String, node: Node): String =
            "$profileId|${node.server}|${node.serverPort}|${node.name}"
    }

    private val store = ProfileStore.get(application)
    private val settingsStore = AppSettings.get(application)

    val profiles: StateFlow<List<Profile>> = store.profiles
    val selectedId: StateFlow<String?> = store.selectedId
    val selectedNodeTags: StateFlow<Map<String, String>> = store.selectedNodeTags
    val selectedNodeKeys: StateFlow<Map<String, String>> = store.selectedNodeKeys
    val settings: StateFlow<Settings> = settingsStore.current

    /** Live mirrors of the service state; the service publishes into ServiceBus while it lives. */
    val connectionStatus: StateFlow<BoxService.ConnectionStatus> = ServiceBus.status
    val traffic: StateFlow<BoxService.Traffic> = ServiceBus.traffic
    val groups: StateFlow<List<BoxService.GroupState>> = ServiceBus.groups
    val logs: StateFlow<List<String>> = ServiceBus.logs
    val connectedProfileId: StateFlow<String?> = ServiceBus.activeProfileId
    val connectedSince: StateFlow<Long?> = ServiceBus.connectedSince

    /**
     * TCP handshake delay per node. Key is [pingKey]. Value is milliseconds, or [PING_FAILED]
     * when the server did not answer. Missing key means "not tested yet".
     */
    private val _pings = MutableStateFlow<Map<String, Int>>(emptyMap())
    val pings: StateFlow<Map<String, Int>> = _pings.asStateFlow()

    private val _pingingIds = MutableStateFlow<Set<String>>(emptySet())
    val pingingIds: StateFlow<Set<String>> = _pingingIds.asStateFlow()

    private val _pingingNodeKeys = MutableStateFlow<Set<String>>(emptySet())
    val pingingNodeKeys: StateFlow<Set<String>> = _pingingNodeKeys.asStateFlow()
    private val pingGate = Semaphore(6)

    fun pingNode(profile: Profile, node: Node) {
        val key = pingKey(profile.id, node)
        if (profile.id in _pingingIds.value || key in _pingingNodeKeys.value) return
        _pingingNodeKeys.update { it + key }
        viewModelScope.launch {
            try {
                val delay = withContext(Dispatchers.IO) {
                    pingGate.withPermit { tcpPing(node.server, node.serverPort) ?: PING_FAILED }
                }
                _pings.update { it + (key to delay) }
            } finally {
                _pingingNodeKeys.update { it - key }
            }
        }
    }

    fun chooseNode(profile: Profile, node: Node) {
        if (profile.nodes.none { it.tag == node.tag }) return
        val activeManualGroup = groups.value.any { it.tag == ConfigBuilder.GROUP_TAG && it.type == "selector" }
        store.selectNode(profile.id, node)
        updateSettings { it.copy(groupMode = app.happ.vpn.core.GroupMode.SELECTOR) }
        if (connectedProfileId.value == profile.id && connectionStatus.value == BoxService.ConnectionStatus.CONNECTED) {
            if (activeManualGroup && profile.isGroup) selectOutbound(ConfigBuilder.GROUP_TAG, node.tag)
            else if (!activeManualGroup && profile.isGroup) notify("Сервер выбран. Переподключитесь, чтобы перейти с автовыбора на ручной режим.")
        }
    }

    /** Single-shot messages surfaced as snackbars. */
    val message = MutableStateFlow<String?>(null)

    var busy by mutableStateOf(false)
        private set

    val selectedProfile: Profile? get() = store.selected()

    init {
        // Refresh every saved subscription once on launch and then hourly while this app process lives.
        viewModelScope.launch {
            refreshAllSubscriptions()
            while (isActive) {
                delay(60L * 60L * 1000L)
                refreshAllSubscriptions()
            }
        }
        // When the tunnel is up, a url-test delay from the core is a better number than a raw TCP handshake.
        viewModelScope.launch {
            ServiceBus.groups.collect { groups ->
                val profileId = ServiceBus.activeProfileId.value ?: return@collect
                val profile = store.byId(profileId) ?: return@collect
                val byTag = groups.flatMap { it.items }.associate { it.tag to it.delayMs }
                val updates = HashMap<String, Int>()
                for (node in profile.nodes) {
                    val delay = byTag[node.tag] ?: continue
                    if (delay < 0) updates[pingKey(profileId, node)] = PING_FAILED
                    else if (delay in 1..60_000) updates[pingKey(profileId, node)] = delay
                }
                if (updates.isNotEmpty()) _pings.value = _pings.value + updates
            }
        }
    }

    // ---------------------------------------------------------------- profiles

    fun select(id: String) = store.select(id)

    fun delete(context: Context, id: String) {
        val isActive = connectedProfileId.value == id &&
            connectionStatus.value != BoxService.ConnectionStatus.STOPPED
        if (isActive) disconnect(context)
        store.remove(id)
        _pings.update { current -> current.filterKeys { !it.startsWith("$id|") } }
        notify(if (isActive) "Профиль удалён, VPN отключён" else "Профиль удалён")
    }

    fun deleteNode(context: Context, profileId: String, node: Node) {
        val profile = store.byId(profileId) ?: return
        if (profile.nodes.none { app.happ.vpn.core.nodeRemovalKey(it) == app.happ.vpn.core.nodeRemovalKey(node) }) return
        val activeGroupTag = groups.value.firstOrNull { it.tag == ConfigBuilder.GROUP_TAG }?.selected
        val removesActiveServer = connectedProfileId.value == profileId &&
            connectionStatus.value != BoxService.ConnectionStatus.STOPPED &&
            (activeGroupTag == node.tag || store.selectedNodeTag(profileId) == node.tag)
        if (removesActiveServer) disconnect(context)
        if (store.removeNode(profileId, node)) {
            val key = pingKey(profileId, node)
            _pings.update { it - key }
            notify(if (removesActiveServer) "Сервер удалён, VPN отключён" else "Сервер удалён")
        }
    }

    fun move(from: Int, to: Int) = store.move(from, to)

    // ---------------------------------------------------------------- connect

    fun toggleConnection(context: Context) {
        when (connectionStatus.value) {
            BoxService.ConnectionStatus.CONNECTED -> {
                disconnect(context)
                return
            }

            BoxService.ConnectionStatus.STARTING,
            BoxService.ConnectionStatus.STOPPING -> return

            else -> Unit
        }
        val profile = store.selected()
        if (profile == null || profile.nodes.isEmpty()) {
            notify("Сначала добавьте профиль")
            return
        }
        connect(context, profile.id)
    }

    fun connect(context: Context, profileId: String) {
        store.select(profileId)
        ServiceBus.publishStatus(BoxService.ConnectionStatus.STARTING)
        ServiceBus.publishActiveProfile(profileId)
        Notifications.ensureChannel(context)
        val intent = android.content.Intent(context, BoxService::class.java)
            .putExtra(BoxService.EXTRA_PROFILE_ID, profileId)
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }.onFailure {
            ServiceBus.publishStatus(BoxService.ConnectionStatus.FAILED)
            ServiceBus.publishActiveProfile(null)
            notify("Не удалось запустить сервис: ${it.message}")
        }
    }

    fun disconnect(context: Context) {
        val intent = android.content.Intent(context, BoxService::class.java)
            .setAction(BoxService.ACTION_STOP)
        runCatching { context.startService(intent) }
        ServiceBus.publishStatus(BoxService.ConnectionStatus.STOPPING)
    }

    fun testAll() {
        val service = ServiceBus.boundService.value ?: BoxService.instance
        service?.urlTestAll() ?: notify("Сервис не запущен")
    }

    /**
     * Happ-style ping: measure how long a TCP handshake to each server takes, in parallel.
     * Works with the tunnel off (the app process is excluded from its own VPN). If this
     * profile is the one currently connected, also asks the core for a url-test delay.
     */
    fun pingProfile(profile: Profile) {
        if (profile.nodes.isEmpty()) {
            notify("Нет серверов для проверки")
            return
        }
        if (profile.id in _pingingIds.value || _pingingNodeKeys.value.any { it.startsWith("${profile.id}|") }) return
        viewModelScope.launch {
            _pingingIds.update { it + profile.id }
            try {
                val gate = pingGate
                val results = coroutineScope {
                    profile.nodes.map { node ->
                        async(Dispatchers.IO) {
                            gate.withPermit {
                                pingKey(profile.id, node) to (tcpPing(node.server, node.serverPort) ?: PING_FAILED)
                            }
                        }
                    }.awaitAll()
                }
                _pings.update { it + results.toMap() }
                if (connectionStatus.value == BoxService.ConnectionStatus.CONNECTED &&
                    connectedProfileId.value == profile.id
                ) {
                    (ServiceBus.boundService.value ?: BoxService.instance)?.urlTestAll()
                }
            } finally {
                _pingingIds.update { it - profile.id }
            }
        }
    }

    fun selectOutbound(groupTag: String, tag: String) {
        val service = ServiceBus.boundService.value ?: BoxService.instance
        service?.selectOutbound(groupTag, tag) ?: notify("Сервис не запущен")
    }

    fun clearLogs() {
        ServiceBus.publishLogs(emptyList())
        val service = ServiceBus.boundService.value ?: BoxService.instance
        service?.clearLogBuffer()
    }

    // ---------------------------------------------------------------- + menu actions

    /** 1. Добавить подписку */
    fun addSubscription(context: Context, name: String, url: String) {
        if (url.isBlank()) {
            notify("Введите URL")
            return
        }
        busy = true
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { fetch(url) } }
            result.onSuccess { fetched ->
                runCatching { SubscriptionParser.parse(fetched.body, fetched.headers) }
                    .onSuccess { parsed ->
                        val quota = SubscriptionParser.quota(fetched.headers, fetched.body)
                        store.add(
                            store.newProfile(
                                name = name.ifBlank { quota.title ?: hostOf(url) },
                                nodes = parsed.nodes,
                                type = ProfileType.SUBSCRIPTION,
                                subscriptionUrl = url
                            ).copy(
                                rawContent = parsed.decodedText,
                                lastUpdated = System.currentTimeMillis(),
                                uploadBytes = quota.upload,
                                downloadBytes = quota.download,
                                totalBytes = quota.total,
                                expireAt = quota.expire,
                                serverAddressResolveEnabled = parsed.serverAddressResolveEnabled,
                                serverAddressResolveDnsDomain = parsed.serverAddressResolveDnsDomain,
                                serverAddressResolveDnsIp = parsed.serverAddressResolveDnsIp
                            )
                        )
                        notify("Добавлено узлов: ${parsed.nodes.size}")
                    }
                    .onFailure { notify("Не удалось разобрать подписку: ${it.message}") }
            }.onFailure {
                notify("Ошибка загрузки: ${it.message}")
            }
            busy = false
        }
    }

    private suspend fun refreshAllSubscriptions() = coroutineScope {
        val subscriptions = store.profiles.value.filter {
            it.type == ProfileType.SUBSCRIPTION && it.subscriptionUrl.isNotBlank()
        }
        for (profile in subscriptions) {
            runCatching {
                withContext(Dispatchers.IO) {
                    val fetched = fetch(profile.subscriptionUrl)
                    val parsed = SubscriptionParser.parse(fetched.body, fetched.headers)
                    val quota = SubscriptionParser.quota(fetched.headers, fetched.body)
                    // A refresh that yields no nodes must not wipe the cached list.
                    if (parsed.nodes.isNotEmpty()) {
                        store.refreshSubscription(profile.id, parsed.nodes, parsed.decodedText, quota, parsed)
                    }
                }
            }
        }
    }

    fun refreshSubscription(context: Context, profile: Profile) {
        if (profile.subscriptionUrl.isBlank()) {
            notify("У профиля нет URL")
            return
        }
        busy = true
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { fetch(profile.subscriptionUrl) } }
            result.onSuccess { fetched ->
                runCatching { SubscriptionParser.parse(fetched.body, fetched.headers) }
                    .onSuccess { parsed ->
                        val quota = SubscriptionParser.quota(fetched.headers, fetched.body)
                        // A refresh that yields no nodes must not wipe the cached list.
                        if (parsed.nodes.isNotEmpty()) {
                            store.refreshSubscription(profile.id, parsed.nodes, parsed.decodedText, quota, parsed)
                        }
                        val visibleCount = store.byId(profile.id)?.nodes?.size ?: 0
                        notify("Обновлено узлов: $visibleCount")
                    }
                    .onFailure { notify("Не удалось разобрать подписку: ${it.message}") }
            }.onFailure { notify("Ошибка загрузки: ${it.message}") }
            busy = false
        }
    }

    /** 2. Вставить из буфера обмена */
    fun importFromClipboard(context: Context) {
        val text = readClipboard(context)
        if (text.isNullOrBlank()) {
            notify("Буфер обмена пуст")
            return
        }
        importText(text, sourceName = "Буфер обмена")
    }

    /** Import raw text: share links, a base64 blob or the app's own JSON. */
    fun importText(text: String, sourceName: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            notify("Пустой ввод")
            return
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            runCatching { ProfileAdapter.decode(trimmed) }
                .onSuccess { profiles ->
                    store.addAll(profiles)
                    notify("Импортировано профилей: ${profiles.size} ($sourceName)")
                    return
                }
                .onFailure { notify("JSON не распознан: ${it.message}") }
            return
        }
        runCatching { SubscriptionParser.parse(trimmed) }
            .onSuccess { parsed ->
                val profile = store.newProfile(
                    name = if (parsed.nodes.size == 1) parsed.nodes.first().name else sourceName,
                    nodes = parsed.nodes,
                    type = ProfileType.LOCAL
                )
                store.add(profile)
                notify("Добавлено узлов: ${parsed.nodes.size}")
            }
            .onFailure { notify("Не найдено ни одной ссылки: ${it.message}") }
    }

    /** 3. QR-код */
    fun handleScanned(payload: String) {
        if (payload.isBlank()) return
        importText(payload, sourceName = "QR-код")
    }

    /** 4. Ручной ввод */
    fun addManualNode(node: Node) {
        val profile = store.newProfile(
            name = node.name.ifBlank { "${node.type.name.lowercase()} ${node.server}" },
            nodes = listOf(node),
            type = ProfileType.LOCAL
        )
        store.add(profile)
        notify("Профиль добавлен")
    }

    fun updateNode(profileId: String, node: Node) {
        val profile = store.byId(profileId) ?: return
        store.update(
            profile.copy(
                nodes = profile.nodes.map { if (it === node || it.tag == node.tag) node else it },
                name = if (profile.nodes.size == 1) node.name else profile.name
            )
        )
        notify("Сохранено")
    }

    /** 5. Вставить JSON */
    fun importJson(context: Context, json: String) {
        if (json.isBlank()) {
            notify("Введите JSON")
            return
        }
        if (ProfileAdapter.looksLikeXrayConfig(json)) {
            notify("Из Xray-конфига будут импортированы поддерживаемые proxy outbounds; настройки туннеля создаются приложением.")
        }
        runCatching { ProfileAdapter.decode(json) }
            .onSuccess { profiles ->
                store.addAll(profiles)
                notify("Импортировано профилей: ${profiles.size}")
            }
            .onFailure { notify("JSON не распознан: ${it.message}") }
    }

    fun importJsonFromClipboard(context: Context) {
        val text = readClipboard(context)
        if (text.isNullOrBlank()) {
            notify("Буфер обмена пуст")
            return
        }
        importJson(context, text)
    }

    /** 6. Копировать JSON */
    fun exportSelectedJson(context: Context) {
        val profile = store.selected()
        if (profile == null) {
            notify("Профиль не выбран")
            return
        }
        copyToClipboard(context, ProfileAdapter.encode(listOf(profile)))
        notify("JSON скопирован")
    }

    fun copyText(context: Context, text: String, label: String = "Скопировано") {
        copyToClipboard(context, text)
        notify(label)
    }

    fun generatedConfig(profile: Profile?): String {
        profile ?: return ""
        val delayOf = delayOfFromRecord(_pings.value, profile.id)
        return runCatching {
            ConfigBuilder.build(
                profile, settingsStore.value,
                store.selectedNodeTag(profile.id),
                store.selectedNodeKey(profile.id),
                delayOf,
                packageUids = settingsStore.value.packages.mapNotNull { pkg ->
                    runCatching { pkg to getApplication<Application>().packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()
                }.toMap()
            )
        }.getOrElse { "// ${it.message}" }
    }

    fun shareLinkFor(node: Node): String = ShareLinkEncoder.encode(node)

    // ---------------------------------------------------------------- settings

    fun updateSettings(transform: (Settings) -> Settings) = settingsStore.update(transform)

    // ---------------------------------------------------------------- helpers

    private fun readClipboard(context: Context): String? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0)?.coerceToText(context)?.toString()
    }

    private fun copyToClipboard(context: Context, text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(android.content.ClipData.newPlainText("Happ", text))
    }

    private data class Fetched(val body: String, val headers: Map<String, List<String>>)

    /**
     * Pulls a subscription. Every request carries the same device identity: [DeviceId] rewrites
     * the URL query (`device_name` / `device_id`) and the headers (User-Agent, `X-Device-Id`),
     * so panels that count devices by identifier see one device for all profiles and installs.
     */
    private fun fetch(url: String): Fetched {
        val deviceId = DeviceId.forRequest(settingsStore.value.deviceId)
        val context: Context = getApplication()
        val connection = URL(DeviceId.applyToUrl(url, deviceId)).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        DeviceId.headers(context, deviceId).forEach { (name, value) -> connection.setRequestProperty(name, value) }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val headers = connection.headerFields
                .filterKeys { !it.isNullOrBlank() }
                .mapKeys { it.key.lowercase() }
            val body = connection.inputStream.bufferedReader().use { it.readText() }

            // Detect Remnawave/Happ/INCY rejection responses: they still return
            // HTTP 200 and valid subscription-userinfo (so traffic/expiry show in
            // the UI), but carry x-hwid-* headers and a single VLESS stub at
            // 0.0.0.0:1 named "App not supported".
            val lower: Map<String, String> = headers.mapValues { (_, v) -> (v.firstOrNull() ?: "").trim() }
            if (lower["x-hwid-max-devices-reached"] == "true") {
                throw IllegalStateException(
                    "Провайдер сообщает: достигнут лимит устройств для этой подписки. Отключите другой клиент или используйте тот же HWID."
                )
            }
            if (lower["x-hwid-not-supported"] == "true") {
                throw IllegalStateException(
                    "Провайдер не принял идентификатор устройства (HWID). Попробуйте пересоздать HWID в настройках."
                )
            }
            val probe = SubscriptionParser.parse(body, headers)
            val nodes = probe.nodes
            val stubs = nodes.filter { isStubNode(it) }
            if (stubs.isNotEmpty() && stubs.size == nodes.size) {
                val name = stubs.first().name.ifBlank { "App not supported" }
                throw IllegalStateException(
                    "Сервер подписки вернул заглушку «$name» вместо реальных узлов. Проверьте, что подписка поддерживает Happ/INCY."
                )
            }
            return Fetched(body, headers)
        } finally {
            connection.disconnect()
        }
    }

    private fun isStubNode(node: Node): Boolean {
        val host = node.server.trim()
        val port = node.serverPort
        if ((host == "0.0.0.0" || host == "::" || host == "::1") && (port == 1 || port == 0)) return true
        val name = node.name.lowercase()
        val markers = listOf(
            "app not supported", "приложение не поддерживается",
            "application not supported", "incompatible app",
            "лимит устройств", "device limit", "hwid"
        )
        return name.isNotBlank() && markers.any { name.contains(it) }
    }

    private fun hostOf(url: String): String = runCatching { URL(url).host }.getOrDefault("Подписка")

    private fun tcpPing(host: String, port: Int, timeoutMs: Int = 4_000): Int? {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        if (clean.isEmpty() || port !in 1..65535) return null
        return try {
            val started = System.nanoTime()
            Socket().use { socket ->
                socket.connect(InetSocketAddress(clean, port), timeoutMs)
            }
            ((System.nanoTime() - started) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            null
        }
    }

    fun notify(text: String) {
        message.value = text
    }

    fun clearMessage() {
        message.value = null
    }
}
