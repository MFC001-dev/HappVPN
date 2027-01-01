package app.happ.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ordering of the node list (стандарт / по имени / по пингу). */
class NodeSortTest {

    private fun node(name: String, server: String = "203.0.113.7") = Node(
        name = name,
        type = Protocol.VLESS,
        server = server,
        serverPort = 443,
        uuid = "b831381d-6324-4d53-ad4f-8cda48b30811"
    )

    private val nodes = listOf(node("NL 10"), node("de-2"), node("NL 2"), node("AT 1"))

    @Test
    fun defaultKeepsTheSubscriptionOrder() {
        assertEquals(
            listOf("NL 10", "de-2", "NL 2", "AT 1"),
            NodeSort.sort(nodes, { null }, NodeSortOrder.DEFAULT).map { it.name }
        )
    }

    @Test
    fun nameSortIsCaseInsensitiveAndDigitAware() {
        assertEquals(
            listOf("AT 1", "de-2", "NL 2", "NL 10"),
            NodeSort.sort(nodes, { null }, NodeSortOrder.NAME).map { it.name }
        )
    }

    @Test
    fun blankNamesSortUnderTheirAddress() {
        val list = listOf(node("", server = "zeta.example"), node("alpha"))
        val sorted = NodeSort.sort(list, { null }, NodeSortOrder.NAME)
        assertEquals(listOf("alpha", ""), sorted.map { it.name })
        assertEquals("zeta.example", sorted.last().tag)
    }

    @Test
    fun pingSortPutsUnreachableBelowReachableAndUntested() {
        val delays = mapOf(
            "AT 1" to 40,
            "de-2" to 12,
            "NL 2" to -1,     // tested, unreachable
            "NL 10" to null   // never tested
        )
        val sorted = NodeSort.sort(nodes, { delays[it.tag] }, NodeSortOrder.PING)
        assertEquals(listOf("de-2", "AT 1", "NL 10", "NL 2"), sorted.map { it.name })
    }

    @Test
    fun equalDelaysTieBreakByName() {
        val sorted = NodeSort.sort(nodes, { 33 }, NodeSortOrder.PING)
        assertEquals(listOf("AT 1", "de-2", "NL 2", "NL 10"), sorted.map { it.name })
    }

    @Test
    fun naturalCompareHandlesLeadingZerosAndPrefixes() {
        assertTrue(NodeSort.compareNatural("node-007", "node-7") == 0)
        assertTrue(NodeSort.compareNatural("a1b", "a2b") < 0)
        assertTrue(NodeSort.compareNatural("a1", "a10") < 0)
        assertTrue(NodeSort.compareNatural("a", "a1") < 0)
        assertTrue(NodeSort.compareNatural("FREE-DE-1", "free-de-2") < 0)
    }

    @Test
    fun sortingIsStableForEmptyAndSingleLists() {
        assertTrue(NodeSort.sort(emptyList(), { null }, NodeSortOrder.PING).isEmpty())
        assertEquals(1, NodeSort.sort(listOf(node("only")), { 5 }, NodeSortOrder.NAME).size)
    }
}
