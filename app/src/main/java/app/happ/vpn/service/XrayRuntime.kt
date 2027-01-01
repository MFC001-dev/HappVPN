package app.happ.vpn.service

import android.content.Context
import android.util.Log
import go.Seq
import libXray.ProcessFinder
import libXray.DialerController
import libXray.LibXray
import app.happ.vpn.core.ConfigBuilder
import app.happ.vpn.core.Node
import app.happ.vpn.core.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.booleanOrNull

/** Small Android-facing adapter around libXray's stable Invoke JSON API. */
internal object XrayRuntime {
    private const val TAG = "HappVpn/Xray"
    private const val API_VERSION = 3
    private val json = Json { ignoreUnknownKeys = true }

    data class Ping(val tag: String, val delayMs: Int, val success: Boolean, val error: String = "")
    data class Observation(val delayMs: Int, val alive: Boolean)
    data class Metrics(val uplink: Long, val downlink: Long, val observations: Map<String, Observation>)

    fun initialize(context: Context, controller: DialerController) {
        Seq.setContext(context.applicationContext)
        LibXray.touch()
        LibXray.registerDialerController(controller)
        LibXray.registerListenerController(controller)
        if (controller is ProcessFinder) LibXray.registerProcessFinder(controller, android.os.Build.VERSION.SDK_INT.toLong())
        Log.i(TAG, "libXray initialized (API $API_VERSION)")
    }

    fun configureBootstrapDns(controller: DialerController, settings: Settings) {
        val ip = settings.bootstrapDns.trim().takeIf { app.happ.vpn.core.DnsInput.isIpLiteral(it) }
            ?: "1.1.1.1"
        val endpoint = if (':' in ip) "[$ip]:53" else "$ip:53"
        LibXray.setDNS(controller, endpoint)
    }

    fun start(config: String) {
        invoke("runXray", buildJsonObject { put("xrayJson", config) })
        val state = invoke("getXrayState")
        check(state.boolean("running") == true) { "libXray returned success but Xray is not running" }
    }

    fun stop() {
        invoke("stopXray")
        LibXray.resetDNS()
    }

    fun isRunning(): Boolean = runCatching {
        invoke("getXrayState").boolean("running") == true
    }.getOrDefault(false)

    fun pingBatch(nodes: List<Node>, settings: Settings): List<Ping> {
        if (nodes.isEmpty()) return emptyList()
        val result = ArrayList<Ping>(nodes.size)
        val url = settings.urlTestUrl.trim().ifBlank { "http://cp.cloudflare.com/generate_204" }
        for (batch in nodes.chunked(MAX_PING_BATCH)) {
            val configs = buildJsonArray {
                batch.forEach { node ->
                    add(buildJsonObject {
                        put("xrayJson", ConfigBuilder.buildProbe(node))
                        put("outboundTag", node.tag)
                    })
                }
            }
            val response = invoke("pingBatch", buildJsonObject {
                put("configs", configs)
                put("timeout", PING_TIMEOUT_SECONDS)
                put("url", url)
            })
            val items = response.array("results")
                ?: error("libXray pingBatch returned no results")
            check(items.size == batch.size) { "libXray pingBatch returned an unexpected result count" }
            items.forEachIndexed { index, item ->
                val obj = item as? JsonObject ?: error("libXray pingBatch returned malformed result")
                val ok = obj.boolean("success") == true
                val delay = obj.long("delay")?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
                    ?: if (ok) 0 else FAILED_PING_MS
                result += Ping(
                    tag = batch[index].tag,
                    delayMs = if (ok) delay else FAILED_PING_MS,
                    success = ok,
                    error = obj.string("error").orEmpty()
                )
            }
        }
        return result
    }

    fun readMetrics(port: Int): Metrics? = runCatching {
        val connection = (java.net.URL("http://127.0.0.1:$port/debug/vars").openConnection()
            as java.net.HttpURLConnection).apply {
            connectTimeout = 700
            readTimeout = 700
            requestMethod = "GET"
            useCaches = false
        }
        try {
            if (connection.responseCode !in 200..299) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val root = json.parseToJsonElement(body) as? JsonObject ?: return null
            val outbound = root.objectValue("stats")?.objectValue("outbound")
            val observations = root.objectValue("observatory")?.mapNotNull { (tag, value) ->
                val item = value as? JsonObject ?: return@mapNotNull null
                val alive = item.boolean("alive") ?: false
                val delay = item.long("delay")?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
                    ?: if (alive) 0 else FAILED_PING_MS
                tag to Observation(if (alive) delay else FAILED_PING_MS, alive)
            }?.toMap().orEmpty()
            Metrics(
                uplink = outbound?.let { sumCounter(it, "uplink") } ?: 0L,
                downlink = outbound?.let { sumCounter(it, "downlink") } ?: 0L,
                observations = observations
            )
        } finally {
            connection.disconnect()
        }
    }.onFailure { Log.d(TAG, "metrics unavailable: ${it.message}") }.getOrNull()

    private fun sumCounter(outbounds: JsonObject, key: String): Long = outbounds.values.sumOf { value ->
        (value as? JsonObject)?.long(key) ?: 0L
    }

    private fun invoke(method: String, payload: JsonObject = buildJsonObject {}): JsonObject {
        val request = buildJsonObject {
            put("apiVersion", API_VERSION)
            put("method", method)
            put("payload", payload)
        }.toString()
        val raw = LibXray.invoke(request)
        val response = json.parseToJsonElement(raw) as? JsonObject
            ?: error("libXray returned a malformed response")
        if (response.boolean("success") != true) {
            throw IllegalStateException(response.string("error")?.takeIf { it.isNotBlank() } ?: "libXray call failed")
        }
        return response.objectValue("data") ?: JsonObject(emptyMap())
    }

    private fun JsonObject.objectValue(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    const val MAX_PING_BATCH = 5
    const val PING_TIMEOUT_SECONDS = 5
    const val FAILED_PING_MS = 10_000
}
