package app.happ.vpn.core

import java.util.Locale

/**
 * Same-name grouping (port of the Windows 1.0.18 behaviour).
 *
 * A subscription may list one server name several times with different addresses
 * (e.g. `NL 1` on `1.1.1.1:443` and `NL 1` on `2.2.2.2:443`). The UI shows one card
 * per normalized name; the card's address is the one with the lowest successful ping,
 * or the first address when nothing has answered yet.
 */

/** Trim + lowercase display name; blank names fall back to the server address. */
fun normalizeNodeName(node: Node): String =
    node.name.trim().lowercase(Locale.ROOT).ifBlank { node.server.trim().lowercase(Locale.ROOT) }

/** Group identity: nodes with the same normalized name belong to one card. */
fun nodeGroupKey(node: Node): String = normalizeNodeName(node)

/**
 * Exact identity of one address inside a group. Two nodes may share a name and even an
 * address but differ in credentials, so the full identity is stored when the user picks
 * a server; the generated Xray config then contains exactly that address.
 */
fun nodeIdentityKey(node: Node): String = listOf(
    nodeGroupKey(node),
    node.server.trim().lowercase(Locale.ROOT),
    node.serverPort.toString(),
    node.type.name.lowercase(Locale.ROOT),
    node.uuid.trim().lowercase(Locale.ROOT),
    node.password,
    node.method.trim().lowercase(Locale.ROOT)
).joinToString("\u001f")

/** One card: all addresses that share a normalized name, in subscription order. */
data class NodeGroup(
    val key: String,
    val label: String,
    val nodes: List<Node>
) {
    val isMultiAddress: Boolean get() = nodes.size > 1
}

/** Groups nodes by normalized name, preserving first-seen order of groups and of nodes inside. */
fun groupNodes(nodes: List<Node>): List<NodeGroup> {
    val byKey = LinkedHashMap<String, MutableList<Node>>()
    for (node in nodes) byKey.getOrPut(nodeGroupKey(node)) { mutableListOf() }.add(node)
    return byKey.map { (key, members) ->
        NodeGroup(key = key, label = members.first().name.ifBlank { members.first().server }, nodes = members.toList())
    }
}

fun findNodeGroup(nodes: List<Node>, key: String?): NodeGroup? =
    key?.let { groupNodes(nodes).firstOrNull { group -> group.key == key } }

/** A ping counts only when it is a real measurement: finite, non-negative. */
fun isSuccessfulPing(delayMs: Int?): Boolean = delayMs != null && delayMs >= 0

/**
 * Picks the address to connect to inside one group: the lowest successful ping wins,
 * ties keep the earliest address, and when nothing answered (or nothing was measured)
 * the first address is used.
 */
fun selectNodeInGroup(group: NodeGroup, delayOf: (Node) -> Int?): Node {
    var best: Node? = null
    var bestDelay = Int.MAX_VALUE
    for (node in group.nodes) {
        val delay = delayOf(node)
        if (isSuccessfulPing(delay) && delay!! < bestDelay) {
            best = node
            bestDelay = delay
        }
    }
    return best ?: group.nodes.first()
}

/**
 * Resolves the node a profile should connect to.
 *
 * Order: when [delayOf] is supplied, the min-ping address of the chosen group wins;
 * otherwise the exact stored identity key, then the group's first address, then the
 * profile's first node. A stale key (node removed by a refresh) never crashes.
 */
fun resolveSelectedNode(
    nodes: List<Node>,
    selectedTag: String? = null,
    selectedNodeKey: String? = null,
    delayOf: ((Node) -> Int?)? = null
): Node? {
    if (nodes.isEmpty()) return null
    val group = findNodeGroup(nodes, selectedTag?.let { tag ->
        nodes.firstOrNull { it.tag == tag }?.let(::nodeGroupKey)
    }) ?: findNodeGroup(nodes, selectedNodeKey?.substringBefore("\u001f"))
    if (delayOf != null && group != null) return selectNodeInGroup(group, delayOf)
    if (!selectedNodeKey.isNullOrBlank()) {
        nodes.firstOrNull { nodeIdentityKey(it) == selectedNodeKey }?.let { return it }
    }
    if (group != null) return group.nodes.first()
    if (!selectedTag.isNullOrBlank()) {
        nodes.firstOrNull { it.tag == selectedTag }?.let { return it }
    }
    return nodes.first()
}

/** Delay lookup from a `pingKey -> delay` map, as used by the ViewModel. */
fun delayOfFromRecord(pings: Map<String, Int>, profileId: String): (Node) -> Int? =
    { node -> pings["$profileId|${node.server}|${node.serverPort}|${node.name}"] }

/**
 * Orders groups for display. Never reorders nodes inside a group: the first address
 * stays the fallback, so sorting must not change which address is picked.
 */
fun sortNodeGroups(
    groups: List<NodeGroup>,
    delayOf: (Node) -> Int?,
    order: NodeSortOrder
): List<NodeGroup> = when (order) {
    NodeSortOrder.DEFAULT -> groups
    NodeSortOrder.NAME -> groups.sortedWith { a, b -> NodeSort.compareNatural(a.label, b.label) }
    NodeSortOrder.PING -> groups.sortedWith { a, b ->
        val byDelay = compareValues(rankDelay(delayOf(selectNodeInGroup(a, delayOf))), rankDelay(delayOf(selectNodeInGroup(b, delayOf))))
        if (byDelay != 0) byDelay else NodeSort.compareNatural(a.label, b.label)
    }
}

private fun rankDelay(delay: Int?): Int = when {
    delay == null -> Int.MAX_VALUE - 1
    delay < 0 -> Int.MAX_VALUE
    else -> delay
}
