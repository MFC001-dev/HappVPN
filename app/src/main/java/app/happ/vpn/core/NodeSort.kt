package app.happ.vpn.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How nodes are listed inside a profile. Chosen on the home screen, stored in [Settings]. */
@Serializable
enum class NodeSortOrder {
    /** Subscription order, i.e. whatever the panel sent. */
    @SerialName("default")
    DEFAULT,

    /** Alphabetical, digit-aware, so `NL 2` sorts before `NL 10`. */
    @SerialName("name")
    NAME,

    /** Fastest measured first; untested and unreachable nodes go to the bottom. */
    @SerialName("ping")
    PING
}

/**
 * Node ordering. Kept free of Compose and of the ViewModel so it is unit-testable and so the
 * ordering is identical wherever a node list is drawn.
 */
object NodeSort {

    /**
     * @param delayOf measured delay in ms, or null when the node has not been tested yet.
     *  A negative value means "tested and unreachable" (`MainViewModel.PING_FAILED`).
     */
    fun sort(nodes: List<Node>, delayOf: (Node) -> Int?, order: NodeSortOrder): List<Node> = when (order) {
        NodeSortOrder.DEFAULT -> nodes
        NodeSortOrder.NAME -> nodes.sortedWith { a, b -> compareNatural(a.label(), b.label()) }
        NodeSortOrder.PING -> nodes.sortedWith { a, b ->
            val byDelay = compareValues(rank(delayOf(a)), rank(delayOf(b)))
            if (byDelay != 0) byDelay else compareNatural(a.label(), b.label())
        }
    }

    /** Measured delays first, then untested, and unreachable nodes strictly at the bottom. */
    private fun rank(delay: Int?): Int = when {
        delay == null -> Int.MAX_VALUE - 1
        delay < 0 -> Int.MAX_VALUE
        else -> delay
    }

    /**
     * Case-insensitive compare that reads embedded numbers as numbers (`de-2` < `de-10`),
     * which is what panel naming (`NL 1`, `NL 2`, … `NL 10`) actually looks like.
     */
    internal fun compareNatural(left: String, right: String): Int {
        var i = 0
        var j = 0
        val a = left.trim()
        val b = right.trim()
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val endA = a.indexOfFirstNonDigit(i)
                val endB = b.indexOfFirstNonDigit(j)
                val numA = a.substring(i, endA).trimStart('0').ifEmpty { "0" }
                val numB = b.substring(j, endB).trimStart('0').ifEmpty { "0" }
                if (numA.length != numB.length) return numA.length - numB.length
                val byValue = numA.compareTo(numB)
                if (byValue != 0) return byValue
                i = endA
                j = endB
            } else {
                val byChar = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (byChar != 0) return byChar
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    private fun String.indexOfFirstNonDigit(from: Int): Int {
        var index = from
        while (index < length && this[index].isDigit()) index++
        return index
    }
}

/**
 * Sorting label. [Node.tag] is already `name.ifBlank { server }`, so a node without a display name
 * sorts under its address instead of collapsing onto the empty string.
 */
private fun Node.label(): String = tag
