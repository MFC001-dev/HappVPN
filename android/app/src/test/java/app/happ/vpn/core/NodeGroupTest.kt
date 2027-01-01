package app.happ.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same-name grouping: one card per normalized name, min-ping address inside. */
class NodeGroupTest {

    private fun node(name: String, server: String, port: Int = 443, uuid: String = "u-1") = Node(
        name = name,
        type = Protocol.VLESS,
        server = server,
        serverPort = port,
        uuid = uuid
    )

    private val nl1a = node("NL 1", "1.1.1.1")
    private val nl1b = node("NL 1", "2.2.2.2")
    private val de1 = node("DE 1", "3.3.3.3")
    private val nodes = listOf(nl1a, nl1b, de1)

    @Test
    fun normalizeTrimsAndLowercases() {
        assertEquals("nl 1", normalizeNodeName(node("  NL 1  ", "1.1.1.1")))
    }

    @Test
    fun normalizeBlankNameFallsBackToServer() {
        assertEquals("1.1.1.1", normalizeNodeName(node("   ", "1.1.1.1")))
    }

    @Test
    fun groupKeyIsTheNormalizedName() {
        assertEquals("nl 1", nodeGroupKey(nl1a))
        assertEquals(nodeGroupKey(nl1a), nodeGroupKey(nl1b))
    }

    @Test
    fun identityKeyDistinguishesAddressesWithTheSameName() {
        assertTrue(nodeIdentityKey(nl1a) != nodeIdentityKey(nl1b))
    }

    @Test
    fun identityKeyDistinguishesCredentialsOnTheSameAddress() {
        val a = node("NL 1", "1.1.1.1", uuid = "u-1")
        val b = node("NL 1", "1.1.1.1", uuid = "u-2")
        assertTrue(nodeIdentityKey(a) != nodeIdentityKey(b))
    }

    @Test
    fun groupsPreserveFirstSeenOrderAndMembership() {
        val groups = groupNodes(nodes)
        assertEquals(listOf("nl 1", "de 1"), groups.map { it.key })
        assertEquals(listOf(nl1a, nl1b), groups[0].nodes)
        assertEquals(listOf(de1), groups[1].nodes)
    }

    @Test
    fun multiAddressFlagReflectsGroupSize() {
        val groups = groupNodes(nodes)
        assertTrue(groups[0].isMultiAddress)
        assertFalse(groups[1].isMultiAddress)
    }

    @Test
    fun findNodeGroupReturnsNullForUnknownKey() {
        assertNull(findNodeGroup(nodes, "fr 1"))
        assertNull(findNodeGroup(nodes, null))
        assertEquals("de 1", findNodeGroup(nodes, "de 1")!!.key)
    }

    @Test
    fun onlyRealMeasurementsCountAsSuccessfulPings() {
        assertFalse(isSuccessfulPing(null))
        assertFalse(isSuccessfulPing(-1))
        assertTrue(isSuccessfulPing(0))
        assertTrue(isSuccessfulPing(120))
    }

    @Test
    fun selectNodeInGroupPicksTheLowestSuccessfulPing() {
        val group = groupNodes(nodes)[0]
        val delays = mapOf(nl1a to 200, nl1b to 80)
        assertEquals(nl1b, selectNodeInGroup(group) { delays[it] })
    }

    @Test
    fun selectNodeInGroupKeepsTheEarliestAddressOnATie() {
        val group = groupNodes(nodes)[0]
        val delays = mapOf(nl1a to 80, nl1b to 80)
        assertEquals(nl1a, selectNodeInGroup(group) { delays[it] })
    }

    @Test
    fun selectNodeInGroupFallsBackToFirstWhenNothingAnswered() {
        val group = groupNodes(nodes)[0]
        assertEquals(nl1a, selectNodeInGroup(group) { null })
        assertEquals(nl1a, selectNodeInGroup(group) { -1 })
    }

    @Test
    fun resolveSelectedNodeWithDelaysPicksMinPingOfChosenGroup() {
        val delays = mapOf(nl1a to 300, nl1b to 50, de1 to 10)
        val resolved = resolveSelectedNode(nodes, selectedTag = nl1a.tag, delayOf = { delays[it] })
        assertEquals(nl1b, resolved)
    }

    @Test
    fun resolveSelectedNodeHonoursTheExactStoredIdentityKey() {
        val resolved = resolveSelectedNode(nodes, selectedNodeKey = nodeIdentityKey(nl1b))
        assertEquals(nl1b, resolved)
    }

    @Test
    fun resolveSelectedNodeNeverCrashesOnAStaleKey() {
        // Node removed by a refresh: falls back to the group's first address,
        // then to the profile's first node.
        val stale = nodeIdentityKey(node("NL 1", "9.9.9.9"))
        assertEquals(nl1a, resolveSelectedNode(nodes, selectedNodeKey = stale))
        assertEquals(nodes.first(), resolveSelectedNode(nodes, selectedNodeKey = "gone"))
        assertNull(resolveSelectedNode(emptyList()))
    }

    @Test
    fun sortNodeGroupsNeverReordersInsideAGroup() {
        val groups = groupNodes(nodes)
        val delays = mapOf(nl1a to 500, nl1b to 10, de1 to 100)
        val sorted = sortNodeGroups(groups, { delays[it] }, NodeSortOrder.PING)
        // NL 1 group first (its best address is fastest), internal order intact.
        assertEquals("nl 1", sorted[0].key)
        assertEquals(listOf(nl1a, nl1b), sorted[0].nodes)
    }
}
