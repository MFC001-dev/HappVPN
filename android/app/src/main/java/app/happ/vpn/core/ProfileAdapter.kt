package app.happ.vpn.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Wire format used by "Вставить JSON" / "Копировать JSON".
 *
 * `happ` is the app's own container (round-trippable: export -> import gives back the
 * same profiles). Bare node lists and Xray JSON outbounds are also accepted on import.
 */
object ProfileAdapter {

    @Serializable
    data class Export(
        val app: String = "happ",
        val version: Int = 1,
        val profiles: List<ExportProfile> = emptyList()
    )

    @Serializable
    data class ExportProfile(
        val id: String,
        val name: String,
        val type: ProfileType,
        val subscriptionUrl: String = "",
        val nodes: List<Node>,
        val excludedNodeKeys: List<String> = emptyList()
    )

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun encode(profiles: List<Profile>): String {
        val export = Export(
            profiles = profiles.map { profile ->
                ExportProfile(
                    id = profile.id,
                    name = profile.name,
                    type = profile.type,
                    subscriptionUrl = profile.subscriptionUrl,
                    nodes = profile.nodes,
                    excludedNodeKeys = profile.excludedNodeKeys
                )
            }
        )
        return json.encodeToString(Export.serializer(), export)
    }

    /**
     * Accepts, in order of preference:
     *  1. the app's own export container
     *  2. a bare JSON array of nodes
     *  3. a single JSON node object
     */
    fun decode(text: String): List<Profile> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("empty JSON")
        val element = json.parseToJsonElement(trimmed)

        // 1. app container
        if (element is JsonObject && element.containsKey("profiles")) {
            val export = json.decodeFromJsonElement(Export.serializer(), element)
            return export.profiles.map { profile ->
                Profile(
                    id = profile.id.ifBlank { newId() },
                    name = profile.name.ifBlank { defaultName(profile.nodes) },
                    type = profile.type,
                    nodes = profile.nodes,
                    subscriptionUrl = profile.subscriptionUrl,
                    excludedNodeKeys = profile.excludedNodeKeys
                )
            }
        }

        // 2. An Xray JSON config can be imported directly; app-internal inbounds/routing are rebuilt.
        val xrayNodes = SubscriptionParser.nodesFromXrayJson(trimmed)
        if (xrayNodes.isNotEmpty()) {
            val nodes = xrayNodes
            return listOf(
                Profile(
                    id = newId(),
                    name = defaultName(nodes),
                    type = ProfileType.LOCAL,
                    nodes = nodes
                )
            )
        }

        // Windows <= 1.0.4 exported a bare profile instead of the shared container.
        if (element is JsonObject && element["nodes"] is JsonArray) {
            return decode(JsonObject(mapOf("profiles" to JsonArray(listOf(element)))).toString())
        }

        // 2. bare array of nodes
        if (element is JsonArray) {
            val nodes = element.map { item -> json.decodeFromJsonElement(Node.serializer(), item) }
            if (nodes.isEmpty()) throw IllegalArgumentException("empty node list")
            return listOf(
                Profile(
                    id = newId(),
                    name = defaultName(nodes),
                    type = ProfileType.LOCAL,
                    nodes = nodes
                )
            )
        }

        // 3. single node
        if (element is JsonObject) {
            val node = json.decodeFromJsonElement(Node.serializer(), element)
            return listOf(
                Profile(
                    id = newId(),
                    name = node.name.ifBlank { node.server },
                    type = ProfileType.LOCAL,
                    nodes = listOf(node)
                )
            )
        }

        throw IllegalArgumentException("unsupported JSON")
    }

    /** True when [text] looks like an Xray configuration with proxy outbounds. */
    fun looksLikeXrayConfig(text: String): Boolean {
        val trimmed = text.trim()
        if (!trimmed.startsWith("{")) return false
        return try {
            val obj = json.parseToJsonElement(trimmed) as? JsonObject ?: return false
            obj["outbounds"] is JsonArray &&
                (obj.containsKey("inbounds") || obj.containsKey("routing") || obj.containsKey("metrics"))
        } catch (e: Exception) {
            false
        }
    }

    /** Legacy naming retained for callers importing old sing-box JSON. */
    fun looksLikeSingBoxConfig(text: String): Boolean = looksLikeXrayConfig(text)

    private fun defaultName(nodes: List<Node>): String = when {
        nodes.isEmpty() -> "Profile"
        nodes.size == 1 -> nodes.first().name
        else -> nodes.first().name + " +${nodes.size - 1}"
    }

    fun newId(): String = java.util.UUID.randomUUID().toString()
}
