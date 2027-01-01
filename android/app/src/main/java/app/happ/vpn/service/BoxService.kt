package app.happ.vpn.service

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Binder
import android.os.Build
import android.os.Debug
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.OsConstants
import android.util.Log
import androidx.core.app.ServiceCompat
import app.happ.vpn.R
import app.happ.vpn.core.ConfigBuilder
import app.happ.vpn.core.GroupMode
import app.happ.vpn.core.Node
import app.happ.vpn.core.resolveSelectedNode
import app.happ.vpn.core.PackageMode
import app.happ.vpn.core.Profile
import app.happ.vpn.core.Settings
import app.happ.vpn.data.AppSettings
import app.happ.vpn.data.ProfileStore
import app.happ.vpn.ui.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import libXray.ProcessFinder
import libXray.DialerController
import libXray.LibXray
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/** Android VpnService that owns the system TUN and runs the Xray core through libXray. */
class BoxService : VpnService(), DialerController, ProcessFinder {

    @Volatile private var ownerLookupWarning = false

    override fun findProcessByConnection(network: String, srcIP: String, srcPort: Long, destIP: String, destPort: Long): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1L // libXray uses /proc on older Android.
        val protocol = when {
            network.startsWith("tcp") -> OsConstants.IPPROTO_TCP
            network.startsWith("udp") -> OsConstants.IPPROTO_UDP
            else -> return -1L
        }
        return runCatching {
            getSystemService(ConnectivityManager::class.java).getConnectionOwnerUid(
                protocol, InetSocketAddress(InetAddress.getByName(srcIP), srcPort.toInt()),
                InetSocketAddress(InetAddress.getByName(destIP), destPort.toInt())
            ).toLong()
        }.onFailure {
            if (!ownerLookupWarning) {
                ownerLookupWarning = true
                appendLog("Не удалось определить UID соединения: применяются правила сайтов и маршрут по умолчанию. ${it.message}")
            }
        }.getOrDefault(-1L)
    }

    private fun resolvePackageUids(settings: Settings): Map<String, Int> {
        if (!settings.splitTunnelEnabled || settings.packageMode == PackageMode.ALL) return emptyMap()
        val names = settings.packages.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (names.isEmpty()) return emptyMap()
        val resolved = names.mapNotNull { name ->
            runCatching { name to packageManager.getApplicationInfo(name, 0).uid }
                .onFailure { appendLog("Приложение не установлено: $name") }.getOrNull()
        }.toMap()
        check(resolved.isNotEmpty()) { "Ни одно выбранное приложение не установлено. Обновите список приложений." }
        if (resolved.values.distinct().size < resolved.size) appendLog("Некоторые выбранные приложения имеют общий UID; их сетевые правила общие.")
        ownerLookupWarning = false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) appendLog("На Android ниже 10 UID определяется через /proc; прошивка может ограничивать доступ.")
        return resolved
    }


    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lifecycleMutex = Mutex()
    private val localBinder = LocalBinder()

    /**
     * The system TUN from [Builder.establish]. The app keeps ownership and
     * closes it on stop: libXray does not reliably close the detached fd, so
     * relying on the core to tear the interface down leaves Android showing
     * the VPN as still connected after the user disconnects.
     */
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var currentProfileId: String? = null
    @Volatile private var activeProfile: Profile? = null
    @Volatile private var activeSettings: Settings? = null
    @Volatile private var activeNodeTag: String? = null
    @Volatile private var stopping = false
    @Volatile private var metricsJob: Job? = null
    @Volatile private var logJob: Job? = null

    /** Set when the Xray instance actually starts; cleared on stop/failure. Drives the session timer. */
    @Volatile var connectedSince: Long? = null
        private set

    val activeProfileId: String? get() = currentProfileId

    private val _status = MutableStateFlow(ConnectionStatus.STOPPED)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _traffic = MutableStateFlow(Traffic())
    val traffic: StateFlow<Traffic> = _traffic.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _groups = MutableStateFlow<List<GroupState>>(emptyList())
    val groups: StateFlow<List<GroupState>> = _groups.asStateFlow()

    inner class LocalBinder : Binder() {
        val service: BoxService get() = this@BoxService
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        runCatching { XrayRuntime.initialize(applicationContext, this) }
            .onFailure { error ->
                Log.e(TAG, "libXray initialization failed", error)
                appendLog("libXray initialization failed: ${error.message}")
            }
        publishStatus(ConnectionStatus.STOPPED)
    }

    override fun protectFd(fd: Long): Boolean = runCatching { protect(fd.toInt()) }.getOrDefault(false)

    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == ACTION_BIND_UI) localBinder else super.onBind(intent)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            ACTION_TEST_ALL -> {
                urlTestAll()
                return START_STICKY
            }
        }

        val profileId = intent?.getStringExtra(EXTRA_PROFILE_ID) ?: currentProfileId
        val profile = ProfileStore.get(this).byId(profileId)
        if (profile == null || profile.nodes.isEmpty()) {
            publishStatus(ConnectionStatus.STOPPED)
            publishActiveProfile(null)
            stopSelf()
            return START_NOT_STICKY
        }
        if (VpnService.prepare(this) != null) {
            publishStatus(ConnectionStatus.FAILED)
            ServiceBus.publishError("Нет разрешения на VPN")
            appendLog("VPN permission has not been granted")
            stopSelf()
            return START_NOT_STICKY
        }

        scope.launch { startVpn(profile) }
        return START_STICKY
    }

    private suspend fun startVpn(profile: Profile) {
        lifecycleMutex.withLock {
            stopping = false
            publishActiveProfile(profile.id)
            publishStatus(ConnectionStatus.STARTING)
            var failure: Throwable? = null
            for (attempt in 0..1) {
                val result = runCatching { bringUp(profile) }
                if (result.isSuccess) {
                    publishStatus(ConnectionStatus.CONNECTED)
                    ServiceBus.publishError(null)
                    return@withLock
                }
                failure = result.exceptionOrNull()
                Log.e(TAG, "Xray start attempt ${attempt + 1} failed", failure)
                appendLog("запуск Xray не удался${failure?.message?.let { ": $it" }.orEmpty()}")
                withContext(Dispatchers.IO) { cleanupCore() }
                if (attempt == 0) delay(450)
            }
            val reason = failure?.message?.lineSequence()?.firstOrNull()?.take(180)
                ?: "неизвестная ошибка Xray"
            ServiceBus.publishError(reason)
            publishStatus(ConnectionStatus.FAILED)
            publishActiveProfile(null)
            withContext(Dispatchers.IO) { cleanupCore() }
            stopSelf()
        }
    }

    /** Must be called with [lifecycleMutex] held. */
    private suspend fun bringUp(
        profile: Profile,
        selectedTagOverride: String? = null,
        runInitialUrlTest: Boolean = true
    ) = withContext(Dispatchers.IO) {
        cleanupCore()
        Notifications.ensureChannel(this@BoxService)
        startForegroundCompat()

        val settings = app.happ.vpn.core.IPv4Only.runtimeSettings(AppSettings.get(this@BoxService).value)
        val store = ProfileStore.get(this@BoxService)
        // Exact address wins: same-name nodes share a tag, so resolve by the
        // stored identity key instead of the first node with that name.
        val storedNode = resolveSelectedNode(
            profile.nodes,
            selectedTagOverride ?: store.selectedNodeTag(profile.id),
            store.selectedNodeKey(profile.id)
        ) ?: profile.nodes.first()
        val storedTag = storedNode.tag

        runCatching { XrayRuntime.configureBootstrapDns(this@BoxService, settings) }
            .onFailure { appendLog("bootstrap DNS не настроен: ${it.message}") }

        var initialProbes = emptyList<XrayRuntime.Ping>()
        var selectedTag = storedTag
        var probeDelayOf: ((Node) -> Int?)? = null
        if (runInitialUrlTest && settings.groupMode == GroupMode.URLTEST && profile.nodes.size > 1) {
            initialProbes = runCatching { XrayRuntime.pingBatch(profile.nodes, settings) }
                .onFailure { appendLog("предварительная проверка Xray: ${it.message}") }
                .getOrDefault(emptyList())
            selectedTag = chooseInitialNode(profile.nodes, storedTag, initialProbes, settings.urlTestToleranceMs)
            if (selectedTag != storedTag) {
                profile.nodes.firstOrNull { it.tag == selectedTag }?.let { store.selectNode(profile.id, it) }
            }
            val byTag = initialProbes.associate { it.tag to if (it.success) it.delayMs else -1 }
            probeDelayOf = { node -> byTag[node.tag] }
        }

        val assetDirectory = stageXrayAssets()
        val errorLog = File(assetDirectory, "error.log").absolutePath
        val packageUids = resolvePackageUids(settings)
        val fd = establishVpnTun(settings)
        val config = try {
            ConfigBuilder.build(
                profile = profile,
                settings = settings,
                selectedNodeTag = selectedTag,
                selectedNodeKey = store.selectedNodeKey(profile.id),
                delayOf = probeDelayOf,
                tunFd = fd,
                assetDirectory = assetDirectory,
                errorLogPath = errorLog,
                metricsPort = ConfigBuilder.DEFAULT_METRICS_PORT,
                packageUids = packageUids
            )
        } catch (error: Throwable) {
            closeTun()
            throw error
        }

        Log.i(TAG, "start Xray: ${profile.name}, nodes=${profile.nodes.size}, selected=$selectedTag")
        try {
            XrayRuntime.start(config)
            // The app keeps the TUN ParcelFileDescriptor and closes it on stop;
            // the core only borrows the fd number while it runs.
        } catch (error: Throwable) {
            closeTun()
            throw error
        }

        activeProfile = profile
        activeSettings = settings
        activeNodeTag = selectedTag
        publishGroupState(profile, settings, selectedTag, initialProbes.associateBy { it.tag })
        publishStatus(ConnectionStatus.CONNECTED)
        startMetricsPolling(profile, settings, selectedTag)
        startLogPolling(File(errorLog))
        Log.i(TAG, "Xray is running / IPv4-only")
    }

    private fun chooseInitialNode(
        nodes: List<Node>,
        currentTag: String,
        probes: List<XrayRuntime.Ping>,
        toleranceMs: Int
    ): String {
        val current = probes.firstOrNull { it.tag == currentTag }
        val fastest = probes.filter { it.success }.minByOrNull { it.delayMs } ?: return currentTag
        if (current?.success != true) return fastest.tag
        return if (fastest.tag != currentTag && fastest.delayMs + toleranceMs.coerceAtLeast(0) < current.delayMs) {
            fastest.tag
        } else currentTag
    }

    private fun establishVpnTun(settings: Settings): Int {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(settings.mtu.coerceIn(1280, 1500))
            .setBlocking(false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        builder.allowFamily(OsConstants.AF_INET)
        // Do NOT allowFamily(AF_INET6): Android blocks the unconfigured family.
        // Allowing it here would permit IPv6 to bypass this IPv4-only VPN.
        runCatching {
            val network = getSystemService(ConnectivityManager::class.java).activeNetwork
            if (network != null) builder.setUnderlyingNetworks(arrayOf(network))
        }

        val ipv4 = app.happ.vpn.core.IPv4Only.tunAddress(settings.tunAddress4)
        builder.addAddress(ipv4.first, ipv4.second)
        builder.addRoute("0.0.0.0", 0)

        val dns = settings.remoteDns.trim().takeIf {
            app.happ.vpn.core.DnsInput.isIpLiteral(it) && ':' !in it
        } ?: "1.1.1.1"
        runCatching { builder.addDnsServer(dns) }
        if (dns != "1.1.1.1") runCatching { builder.addDnsServer("1.1.1.1") }

        // Capture all apps: process rules inside Xray have priority over site rules.
        // Excluding apps here would prevent site rules from ever seeing their traffic.
        builder.addDisallowedApplication(packageName)

        val established = builder.establish() ?: error("система не выдала VPN-интерфейс")
        tun = established
        return established.fd
    }

    private fun parseAddress(value: String, defaultPrefix: Int): Pair<String, Int> {
        val raw = value.trim()
        val address = raw.substringBefore('/')
        require(runCatching { InetAddress.getByName(address) }.isSuccess) { "Некорректный адрес TUN: $value" }
        val maxPrefix = if (':' in address) 128 else 32
        val prefix = raw.substringAfter('/', defaultPrefix.toString()).toIntOrNull()?.coerceIn(1, maxPrefix)
            ?: defaultPrefix
        return address to prefix
    }

    private fun stageXrayAssets(): String {
        val directory = File(filesDir, "xray").apply { mkdirs() }
        val names = assets.list("xray").orEmpty()
        require(names.isNotEmpty()) { "В APK отсутствуют Xray geodata" }
        names.forEach { name ->
            val target = File(directory, name)
            if (!target.exists() || target.length() == 0L) {
                assets.open("xray/$name").use { input -> target.outputStream().use(input::copyTo) }
            }
        }
        return directory.absolutePath
    }

    private fun startMetricsPolling(profile: Profile, settings: Settings, initialTag: String) {
        metricsJob?.cancel()
        metricsJob = scope.launch(Dispatchers.IO) {
            var previousUp = 0L
            var previousDown = 0L
            var previousAt = 0L
            var lastObservationSignature = ""
            while (isActive && !stopping) {
                val now = SystemClock.elapsedRealtime()
                val metrics = XrayRuntime.readMetrics(ConfigBuilder.DEFAULT_METRICS_PORT)
                if (metrics != null) {
                    val elapsed = (now - previousAt).coerceAtLeast(1L)
                    val speedUp = if (previousAt == 0L) 0L else ((metrics.uplink - previousUp).coerceAtLeast(0L) * 1000L / elapsed)
                    val speedDown = if (previousAt == 0L) 0L else ((metrics.downlink - previousDown).coerceAtLeast(0L) * 1000L / elapsed)
                    previousUp = metrics.uplink
                    previousDown = metrics.downlink
                    previousAt = now
                    publishTraffic(
                        Traffic(
                            uplink = speedUp,
                            downlink = speedDown,
                            uplinkTotal = metrics.uplink,
                            downlinkTotal = metrics.downlink,
                            memory = Debug.getNativeHeapAllocatedSize()
                        )
                    )
                    if (settings.groupMode == GroupMode.URLTEST && profile.nodes.size > 1 && metrics.observations.isNotEmpty()) {
                        val tagMap = profile.nodes.mapIndexed { index, node ->
                            ConfigBuilder.urlTestOutboundTag(index) to node.tag
                        }.toMap()
                        val byNode = metrics.observations.mapNotNull { (coreTag, observation) ->
                            tagMap[coreTag]?.let { nodeTag ->
                                nodeTag to if (observation.alive) observation.delayMs else -1
                            }
                        }.toMap()
                        val best = metrics.observations.entries
                            .filter { it.value.alive && it.key in tagMap }
                            .minByOrNull { it.value.delayMs }
                            ?.key?.let(tagMap::get)
                        if (best != null) activeNodeTag = best
                        publishGroupState(profile, settings, activeNodeTag ?: initialTag, byNode.mapValues { (tag, ms) ->
                            XrayRuntime.Ping(tag, ms, ms >= 0)
                        })
                        val signature = byNode.toSortedMap().entries.joinToString("|") { "${it.key}:${it.value}" }
                        if (signature != lastObservationSignature) {
                            lastObservationSignature = signature
                            if (best != null && ProfileStore.get(this@BoxService).selectedNodeTag(profile.id) != best) {
                                ProfileStore.get(this@BoxService).selectNode(profile.id, best)
                            }
                        }
                    }
                    if (AppSettings.get(this@BoxService).value.showTrafficInNotification) {
                        Notifications.updateTraffic(this@BoxService, _traffic.value)
                    }
                }
                delay(METRICS_POLL_MS)
            }
        }
    }

    private fun startLogPolling(file: File) {
        logJob?.cancel()
        logJob = scope.launch(Dispatchers.IO) {
            var offset = 0L
            while (isActive && !stopping) {
                if (file.isFile) {
                    runCatching {
                        RandomAccessFile(file, "r").use { input ->
                            if (input.length() < offset) offset = 0L
                            input.seek(offset)
                            while (true) {
                                val line = input.readLine() ?: break
                                appendLog(String(line.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8))
                            }
                            offset = input.filePointer
                        }
                    }
                }
                delay(LOG_POLL_MS)
            }
        }
    }

    private fun publishGroupState(
        profile: Profile,
        settings: Settings,
        selectedTag: String,
        pings: Map<String, XrayRuntime.Ping>
    ) {
        val type = if (settings.groupMode == GroupMode.URLTEST && profile.nodes.size > 1) "urltest" else "selector"
        val items = profile.nodes.map { node ->
            val ping = pings[node.tag]
            NodeState(node.tag, if (ping == null) 0 else if (ping.success) ping.delayMs else -1)
        }
        publishGroups(listOf(GroupState(ConfigBuilder.GROUP_TAG, type, selectedTag, items)))
    }

    fun urlTestAll() {
        scope.launch(Dispatchers.IO) {
            val profile = currentProfileId?.let { ProfileStore.get(this@BoxService).byId(it) }
                ?: ProfileStore.get(this@BoxService).selected()
                ?: return@launch
            if (profile.nodes.isEmpty()) return@launch
            val settings = activeSettings ?: AppSettings.get(this@BoxService).value

            if (status.value == ConnectionStatus.CONNECTED && settings.groupMode == GroupMode.URLTEST && profile.nodes.size > 1) {
                // Xray's native observatory is already probing continuously; managed libXray rejects
                // pingBatch while runXray is alive. Refresh the UI from its live observations.
                val metrics = XrayRuntime.readMetrics(ConfigBuilder.DEFAULT_METRICS_PORT)
                val tagMap = profile.nodes.mapIndexed { index, node ->
                    ConfigBuilder.urlTestOutboundTag(index) to node.tag
                }.toMap()
                val pings = metrics?.observations?.mapNotNull { (tag, result) ->
                    tagMap[tag]?.let { nodeTag ->
                        nodeTag to XrayRuntime.Ping(nodeTag, result.delayMs, result.alive, result.toString())
                    }
                }?.toMap().orEmpty()
                if (pings.isNotEmpty()) {
                    val selected = pings.filterValues { it.success }.minByOrNull { it.value.delayMs }?.key
                        ?: activeNodeTag ?: profile.nodes.first().tag
                    activeNodeTag = selected
                    publishGroupState(profile, settings, selected, pings)
                } else {
                    runTcpTestAndPublish(profile, settings)
                }
                return@launch
            }
            if (settings.groupMode == GroupMode.URLTEST) {
                runCatching { XrayRuntime.configureBootstrapDns(this@BoxService, settings) }
                val probes = runCatching { XrayRuntime.pingBatch(profile.nodes, settings) }
                    .onFailure { appendLog("Xray pingBatch: ${it.message}") }
                    .getOrDefault(emptyList())
                val current = ProfileStore.get(this@BoxService).selectedNodeTag(profile.id)
                    ?: profile.nodes.first().tag
                val selected = chooseInitialNode(profile.nodes, current, probes, settings.urlTestToleranceMs)
                if (probes.isNotEmpty()) publishGroupState(profile, settings, selected, probes.associateBy { it.tag })
                if (status.value != ConnectionStatus.CONNECTED && selected != current) {
                    ProfileStore.get(this@BoxService).selectNode(profile.id, selected)
                }
            } else {
                runTcpTestAndPublish(profile, settings)
            }
        }
    }

    private suspend fun runTcpTestAndPublish(profile: Profile, settings: Settings) {
        val pings = withContext(Dispatchers.IO) {
            profile.nodes.map { node ->
                node.tag to (tcpPing(node) ?: -1)
            }.toMap()
        }
        val selected = activeNodeTag ?: ProfileStore.get(this@BoxService).selectedNodeTag(profile.id)
            ?: profile.nodes.first().tag
        publishGroupState(profile, settings, selected, pings.mapValues { (tag, delay) ->
            XrayRuntime.Ping(tag, delay, delay >= 0)
        })
    }

    private fun tcpPing(node: Node): Int? = runCatching {
        val start = System.nanoTime()
        Socket().use { socket ->
            socket.connect(InetSocketAddress(node.server, node.serverPort), TCP_PING_TIMEOUT_MS)
        }
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }.getOrNull()

    fun selectOutbound(groupTag: String, outboundTag: String) {
        if (groupTag != ConfigBuilder.GROUP_TAG) return
        val profileId = currentProfileId ?: return
        val profile = ProfileStore.get(this).byId(profileId) ?: return
        if (profile.nodes.none { it.tag == outboundTag }) return
        ProfileStore.get(this).selectNode(profileId, outboundTag)
        activeNodeTag = outboundTag
        if (status.value != ConnectionStatus.CONNECTED) return

        scope.launch(Dispatchers.IO) {
            lifecycleMutex.withLock {
                val currentProfile = ProfileStore.get(this@BoxService).byId(profileId) ?: return@withLock
                val currentSettings = AppSettings.get(this@BoxService).value.copy(groupMode = GroupMode.SELECTOR)
                publishStatus(ConnectionStatus.STARTING)
                try {
                    cleanupCore()
                    XrayRuntime.configureBootstrapDns(this@BoxService, currentSettings)
                    bringUp(currentProfile, outboundTag, runInitialUrlTest = false)
                    publishStatus(ConnectionStatus.CONNECTED)
                    ServiceBus.publishError(null)
                } catch (error: Throwable) {
                    Log.e(TAG, "select outbound failed", error)
                    val reason = error.message?.lineSequence()?.firstOrNull()?.take(180) ?: "ошибка запуска Xray"
                    appendLog("смена сервера не удалась: $reason")
                    ServiceBus.publishError(reason)
                    publishStatus(ConnectionStatus.FAILED)
                    publishActiveProfile(null)
                    cleanupCore()
                    stopSelf()
                }
            }
        }
    }

    fun clearLogBuffer() = publishLogs(emptyList())

    private fun startForegroundCompat() {
        val notification = Notifications.build(this, getString(R.string.notification_connected))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this, Notifications.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(Notifications.ID, notification)
        }
    }

    fun stopVpn() {
        if (stopping) return
        stopping = true
        publishStatus(ConnectionStatus.STOPPING)
        metricsJob?.cancel()
        logJob?.cancel()
        scope.launch(Dispatchers.IO) {
            lifecycleMutex.withLock {
                cleanupCore()
                activeProfile = null
                activeSettings = null
                activeNodeTag = null
                publishStatus(ConnectionStatus.STOPPED)
                publishTraffic(Traffic())
                publishGroups(emptyList())
                publishActiveProfile(null)
                stopSelf()
            }
        }
    }

    /**
     * Stops libXray first, then closes the TUN ourselves. Closing the
     * [ParcelFileDescriptor] is what makes Android drop the VPN from the
     * system network list; if the core already closed the fd this is a no-op.
     */
    private fun cleanupCore() {
        metricsJob?.cancel()
        logJob?.cancel()
        runCatching {
            if (XrayRuntime.isRunning()) XrayRuntime.stop() else LibXray.resetDNS()
        }.onFailure { Log.w(TAG, "Xray stop/reset failed: ${it.message}") }
        closeTun()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    private fun closeTun() {
        val descriptor = tun
        tun = null
        runCatching { descriptor?.close() }
    }

    override fun onRevoke() = stopVpn()

    override fun onDestroy() {
        stopping = true
        cleanupCore()
        publishStatus(ConnectionStatus.STOPPED)
        publishTraffic(Traffic())
        publishGroups(emptyList())
        publishActiveProfile(null)
        currentProfileId = null
        ServiceBus.detach(this)
        scope.cancel()
        instance = null
        super.onDestroy()
    }

    private fun appendLog(line: String) {
        val cleaned = line.trimEnd()
        if (cleaned.isEmpty()) return
        publishLogs((_logs.value + cleaned).takeLast(1000))
        Log.i(TAG, cleaned)
    }

    fun publishStatus(value: ConnectionStatus) {
        when (value) {
            ConnectionStatus.CONNECTED -> if (connectedSince == null) connectedSince = System.currentTimeMillis()
            ConnectionStatus.STOPPED, ConnectionStatus.FAILED -> connectedSince = null
            else -> Unit
        }
        _status.value = value
        ServiceBus.publishStatus(value)
        ServiceBus.publishConnectedSince(connectedSince)
    }

    fun publishTraffic(value: Traffic) {
        _traffic.value = value
        ServiceBus.publishTraffic(value)
    }

    fun publishGroups(value: List<GroupState>) {
        _groups.value = value
        ServiceBus.publishGroups(value)
    }

    fun publishLogs(value: List<String>) {
        _logs.value = value
        ServiceBus.publishLogs(value)
    }

    fun publishActiveProfile(id: String?) {
        currentProfileId = id
        ServiceBus.publishActiveProfile(id)
    }

    data class Traffic(
        val uplink: Long = 0,
        val downlink: Long = 0,
        val uplinkTotal: Long = 0,
        val downlinkTotal: Long = 0,
        val memory: Long = 0
    )

    data class NodeState(val tag: String, val delayMs: Int)
    data class GroupState(val tag: String, val type: String, val selected: String, val items: List<NodeState>)
    enum class ConnectionStatus { STOPPED, STARTING, CONNECTED, STOPPING, FAILED }

    companion object {
        private const val TAG = "HappVpn"
        private const val METRICS_POLL_MS = 2_000L
        private const val LOG_POLL_MS = 900L
        private const val TCP_PING_TIMEOUT_MS = 2_000
        const val ACTION_BIND_UI = "app.configvpn.com.action.BIND_UI"
        const val ACTION_STOP = "app.configvpn.com.action.STOP"
        const val ACTION_TEST_ALL = "app.configvpn.com.action.TEST_ALL"
        const val EXTRA_PROFILE_ID = "profile_id"

        @Volatile var instance: BoxService? = null
            private set

        fun isRunning(): Boolean = instance?.status?.value == ConnectionStatus.CONNECTED
    }
}
