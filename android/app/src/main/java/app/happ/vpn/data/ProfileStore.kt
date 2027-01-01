package app.happ.vpn.data

import android.content.Context
import app.happ.vpn.core.Node
import app.happ.vpn.core.Profile
import app.happ.vpn.core.ProfileAdapter
import app.happ.vpn.core.ProfileType
import app.happ.vpn.core.nodeIdentityKey
import app.happ.vpn.core.nodeRemovalKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * Persists profiles + settings in a single private file.
 * Deliberately not using a database: the data is small and the file is human-readable.
 */
class ProfileStore private constructor(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("happ", Context.MODE_PRIVATE)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val _profiles = MutableStateFlow<List<Profile>>(emptyList())
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()

    private val _selectedId = MutableStateFlow<String?>(null)
    val selectedId: StateFlow<String?> = _selectedId.asStateFlow()

    private val _selectedNodeTags = MutableStateFlow<Map<String, String>>(emptyMap())
    val selectedNodeTags: StateFlow<Map<String, String>> = _selectedNodeTags.asStateFlow()

    fun selectedNodeTag(profileId: String): String? = _selectedNodeTags.value[profileId]

    /** Exact identity of the chosen address inside its same-name group. */
    private val _selectedNodeKeys = MutableStateFlow<Map<String, String>>(emptyMap())
    val selectedNodeKeys: StateFlow<Map<String, String>> = _selectedNodeKeys.asStateFlow()

    fun selectedNodeKey(profileId: String): String? = _selectedNodeKeys.value[profileId]

    fun selectNode(profileId: String, tag: String) {
        val profile = byId(profileId) ?: return
        val node = profile.nodes.firstOrNull { it.tag == tag } ?: return
        selectNode(profileId, node)
    }

    /** Stores the exact address, so same-name nodes never resolve to the wrong IP. */
    fun selectNode(profileId: String, node: Node) {
        val profile = byId(profileId) ?: return
        if (profile.nodes.none { nodeIdentityKey(it) == nodeIdentityKey(node) }) return
        _selectedNodeTags.value = _selectedNodeTags.value + (profileId to node.tag)
        _selectedNodeKeys.value = _selectedNodeKeys.value + (profileId to nodeIdentityKey(node))
        select(profileId)
    }

    init {
        load()
    }

    private fun load() {
        val raw = prefs.getString(KEY_PROFILES, null)
        val parsed = if (raw.isNullOrEmpty()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString(profileListSerializer, raw) }.getOrDefault(emptyList())
        }
        _selectedNodeTags.value = parsed.mapNotNull { profile ->
            prefs.getString("node.${profile.id}", null)?.takeIf { tag -> profile.nodes.any { it.tag == tag } }?.let { profile.id to it }
        }.toMap()
        _selectedNodeKeys.value = parsed.mapNotNull { profile ->
            prefs.getString("nodekey.${profile.id}", null)?.takeIf { key -> profile.nodes.any { nodeIdentityKey(it) == key } }?.let { profile.id to it }
        }.toMap()
        _profiles.value = parsed
        val storedSelected = prefs.getString(KEY_SELECTED, null)
        _selectedId.value = storedSelected?.takeIf { id -> parsed.any { it.id == id } } ?: parsed.firstOrNull()?.id
    }

    private fun persist() {
        val nodeEditor = prefs.edit()
        _profiles.value.forEach { profile ->
            nodeEditor.putString("node.${profile.id}", _selectedNodeTags.value[profile.id])
            nodeEditor.putString("nodekey.${profile.id}", _selectedNodeKeys.value[profile.id])
        }
        nodeEditor.apply()
        prefs.edit()
            .putString(KEY_PROFILES, json.encodeToString(profileListSerializer, _profiles.value))
            .putString(KEY_SELECTED, _selectedId.value)
            .apply()
    }

    fun selected(): Profile? = _profiles.value.firstOrNull { it.id == _selectedId.value }

    fun byId(id: String?): Profile? = _profiles.value.firstOrNull { it.id == id }

    fun add(profile: Profile): Profile {
        val unique = dedupeName(profile)
        _profiles.value = _profiles.value + unique
        if (_selectedId.value == null) _selectedId.value = unique.id
        persist()
        return unique
    }

    fun addAll(newProfiles: List<Profile>) {
        if (newProfiles.isEmpty()) return
        var list = _profiles.value
        val mapped = newProfiles.map { profile ->
            val unique = profile.let { p ->
                var name = p.name
                var suffix = 2
                while (list.any { it.name == name }) {
                    name = "${p.name} #$suffix"
                    suffix++
                }
                if (name == p.name) p else p.copy(name = name)
            }
            list = list + unique
            unique
        }
        _profiles.value = list
        if (_selectedId.value == null) _selectedId.value = mapped.firstOrNull()?.id
        persist()
    }

    fun update(profile: Profile) {
        val selectedTag = _selectedNodeTags.value[profile.id]
        if (selectedTag != null && profile.nodes.none { it.tag == selectedTag }) {
            _selectedNodeTags.value = _selectedNodeTags.value - profile.id
            _selectedNodeKeys.value = _selectedNodeKeys.value - profile.id
        }
        _profiles.value = _profiles.value.map { if (it.id == profile.id) profile else it }
        persist()
    }

    fun remove(id: String) {
        _selectedNodeTags.value = _selectedNodeTags.value - id
        _selectedNodeKeys.value = _selectedNodeKeys.value - id
        prefs.edit().remove("node.$id").remove("nodekey.$id").apply()
        _profiles.value = _profiles.value.filterNot { it.id == id }
        if (_selectedId.value == id) _selectedId.value = _profiles.value.firstOrNull()?.id
        persist()
    }

    /** Remove one server. A subscription exclusion is remembered across subsequent refreshes. */
    fun removeNode(profileId: String, node: Node): Boolean {
        val profile = byId(profileId) ?: return false
        val key = nodeRemovalKey(node)
        val nodes = profile.nodes.filterNot { nodeRemovalKey(it) == key }
        if (nodes.size == profile.nodes.size) return false

        // For a local one-server profile, deleting that server deletes the profile itself.
        if (profile.type == ProfileType.LOCAL && nodes.isEmpty()) {
            remove(profileId)
            return true
        }

        val selectedTag = _selectedNodeTags.value[profileId]
        if (selectedTag != null && nodes.none { it.tag == selectedTag }) {
            _selectedNodeTags.value = if (nodes.isNotEmpty()) {
                _selectedNodeTags.value + (profileId to nodes.first().tag)
            } else {
                _selectedNodeTags.value - profileId
            }
        }
        val exclusions = if (profile.type == ProfileType.SUBSCRIPTION) {
            (profile.excludedNodeKeys + key).distinct()
        } else {
            profile.excludedNodeKeys
        }
        update(profile.copy(nodes = nodes, excludedNodeKeys = exclusions))
        return true
    }

    fun select(id: String) {
        if (_profiles.value.none { it.id == id }) return
        _selectedId.value = id
        persist()
    }

    fun move(from: Int, to: Int) {
        val list = _profiles.value.toMutableList()
        if (from !in list.indices || to !in list.indices) return
        list.add(to, list.removeAt(from))
        _profiles.value = list
        persist()
    }

    /** Replaces the node list of a subscription profile after a refresh. */
    fun refreshSubscription(
        id: String,
        nodes: List<app.happ.vpn.core.Node>,
        raw: String,
        quota: app.happ.vpn.core.SubscriptionParser.Quota = app.happ.vpn.core.SubscriptionParser.Quota(),
        metadata: app.happ.vpn.core.SubscriptionParser.Result? = null
    ) {
        val profile = byId(id) ?: return
        val excluded = profile.excludedNodeKeys.toSet()
        val visibleNodes = nodes.filterNot { nodeRemovalKey(it) in excluded }
        update(
            profile.copy(
                nodes = visibleNodes,
                rawContent = raw,
                lastUpdated = System.currentTimeMillis(),
                uploadBytes = quota.upload,
                downloadBytes = quota.download,
                totalBytes = quota.total,
                expireAt = quota.expire,
                serverAddressResolveEnabled = metadata?.serverAddressResolveEnabled ?: profile.serverAddressResolveEnabled,
                serverAddressResolveDnsDomain = metadata?.serverAddressResolveDnsDomain ?: profile.serverAddressResolveDnsDomain,
                serverAddressResolveDnsIp = metadata?.serverAddressResolveDnsIp ?: profile.serverAddressResolveDnsIp
            )
        )
    }

    private fun dedupeName(profile: Profile): Profile {
        var name = profile.name
        var suffix = 2
        while (_profiles.value.any { it.name == name }) {
            name = "${profile.name} #$suffix"
            suffix++
        }
        return if (name == profile.name) profile else profile.copy(name = name)
    }

    fun exportJson(ids: List<String>): String {
        val chosen = if (ids.isEmpty()) _profiles.value else _profiles.value.filter { it.id in ids }
        return ProfileAdapter.encode(chosen)
    }

    fun newProfile(
        name: String,
        nodes: List<app.happ.vpn.core.Node>,
        type: ProfileType,
        subscriptionUrl: String = ""
    ): Profile = Profile(
        id = ProfileAdapter.newId(),
        name = name,
        type = type,
        nodes = nodes,
        subscriptionUrl = subscriptionUrl
    )

    companion object {
        private const val KEY_PROFILES = "profiles"
        private const val KEY_SELECTED = "selected"

        private val profileListSerializer =
            kotlinx.serialization.builtins.ListSerializer(Profile.serializer())

        @Volatile
        private var instance: ProfileStore? = null

        fun get(context: Context): ProfileStore =
            instance ?: synchronized(this) {
                instance ?: ProfileStore(context).also { instance = it }
            }
    }
}
