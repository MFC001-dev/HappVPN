import { Node, getNodeTag } from "./Models.js";
import { NodeSortOrder } from "./Settings.js";
import { NodeSort } from "./NodeSort.js";

/**
 * Grouping of nodes with the same display name.
 *
 * Nodes that share the same displayed name (compared case-insensitively and
 * ignoring surrounding whitespace) but have different addresses are shown as
 * a single card. The group keeps every address in its original order; the
 * address actually used for the VPN connection is chosen by ping (smallest
 * successfully measured delay, otherwise the first address).
 */

export interface NodeGroup {
  /** Normalized display name: trimmed and lower-cased. */
  key: string;
  /** Display name of the first node in the group (original case, trimmed). */
  displayName: string;
  /** All nodes of the group in their original order. */
  nodes: Node[];
}

export type DelayOf = (node: Node) => number | null | undefined;

/** Normalize a display name for comparison: trim + lower-case. */
export function normalizeNodeName(name: string): string {
  return String(name ?? "").trim().toLowerCase();
}

/** Group key for a node: normalized displayed name (name, or server if blank). */
export function nodeGroupKey(node: Node): string {
  return normalizeNodeName(getNodeTag(node));
}

/**
 * Stable identity of one exact address inside a group.
 * Distinguishes nodes with different servers/ports/protocols/credentials
 * even when their display names are identical.
 */
export function nodeIdentityKey(node: Node): string {
  return [
    nodeGroupKey(node),
    String(node.server || "").trim().toLowerCase(),
    Number(node.serverPort) || 0,
    String(node.type || "").toLowerCase(),
    String(node.uuid || ""),
    String(node.password || ""),
    String(node.method || "")
  ].join("");
}

/** Group nodes by normalized display name, preserving first-appearance order. */
export function groupNodes(nodes: Node[]): NodeGroup[] {
  const groups: NodeGroup[] = [];
  const byKey = new Map<string, NodeGroup>();
  for (const node of nodes || []) {
    const key = nodeGroupKey(node);
    let group = byKey.get(key);
    if (!group) {
      group = { key, displayName: getNodeTag(node), nodes: [] };
      byKey.set(key, group);
      groups.push(group);
    }
    group.nodes.push(node);
  }
  return groups;
}

/** Find a group by its displayed name (case/whitespace insensitive). */
export function findNodeGroup(groups: NodeGroup[], tag: string | null | undefined): NodeGroup | undefined {
  if (tag === null || tag === undefined) return undefined;
  const key = normalizeNodeName(tag);
  return groups.find(group => group.key === key);
}

export function isSuccessfulPing(delay: number | null | undefined): boolean {
  return typeof delay === "number" && Number.isFinite(delay) && delay >= 0;
}

/**
 * Choose the address to use inside a group: the smallest successfully
 * measured ping. Ties keep the earliest address in original order.
 * If no ping was measured successfully, the first address is returned.
 */
export function selectNodeInGroup(group: NodeGroup, delayOf: DelayOf): Node {
  let best: Node | null = null;
  let bestDelay = Number.POSITIVE_INFINITY;
  for (const node of group.nodes) {
    const delay = delayOf(node);
    if (!isSuccessfulPing(delay)) continue;
    const value = delay as number;
    if (value < bestDelay) {
      bestDelay = value;
      best = node;
    }
  }
  return best || group.nodes[0];
}

/**
 * Resolve the exact node to connect to.
 *
 * - When ping data is available (`delayOf` given), the group is resolved by
 *   tag (or by the saved key) and the smallest successfully measured ping
 *   wins; unknown/failed pings fall back to the first address.
 * - Otherwise an exact saved key wins, then the first address of the group
 *   named by the tag, then the first node of the profile.
 */
export function resolveSelectedNode(
  nodes: Node[],
  selectedNodeTag?: string | null,
  selectedNodeKey?: string | null,
  delayOf?: DelayOf
): Node | undefined {
  if (!nodes || nodes.length === 0) return undefined;

  if (delayOf) {
    const groups = groupNodes(nodes);
    let group = findNodeGroup(groups, selectedNodeTag);
    if (!group && selectedNodeKey) {
      const keyNode = nodes.find(node => nodeIdentityKey(node) === selectedNodeKey);
      if (keyNode) group = findNodeGroup(groups, getNodeTag(keyNode));
    }
    if (group) return selectNodeInGroup(group, delayOf);
  }

  if (selectedNodeKey) {
    const exact = nodes.find(node => nodeIdentityKey(node) === selectedNodeKey);
    if (exact) return exact;
  }

  if (selectedNodeTag) {
    const group = findNodeGroup(groupNodes(nodes), selectedNodeTag);
    if (group) return group.nodes[0];
  }

  return nodes[0];
}

/** Build a delay lookup from a record keyed by nodeIdentityKey (or tag). */
export function delayOfFromRecord(record: Record<string, number> | null | undefined): DelayOf {
  return (node: Node) => {
    if (!record) return null;
    const byKey = record[nodeIdentityKey(node)];
    if (typeof byKey === "number") return byKey;
    const byTag = record[getNodeTag(node)];
    return typeof byTag === "number" ? byTag : null;
  };
}

/**
 * Sort groups without reordering addresses inside a group.
 * Mirrors NodeSort ranking: reachable < untested < unreachable.
 */
export function sortNodeGroups(groups: NodeGroup[], delayOf: DelayOf, order: NodeSortOrder): NodeGroup[] {
  switch (order) {
    case NodeSortOrder.DEFAULT:
      return [...groups];
    case NodeSortOrder.NAME:
      return [...groups].sort((a, b) => NodeSort.compareNatural(a.displayName, b.displayName));
    case NodeSortOrder.PING:
      return [...groups].sort((a, b) => {
        const rankA = NodeSortGroups.rank(delayOf(selectNodeInGroup(a, delayOf)));
        const rankB = NodeSortGroups.rank(delayOf(selectNodeInGroup(b, delayOf)));
        if (rankA !== rankB) return rankA - rankB;
        return NodeSort.compareNatural(a.displayName, b.displayName);
      });
    default:
      return [...groups];
  }
}

export namespace NodeSortGroups {
  export function rank(delay?: number | null): number {
    if (delay === null || delay === undefined) return Number.MAX_SAFE_INTEGER - 1;
    if (typeof delay !== "number" || !Number.isFinite(delay) || delay < 0) return Number.MAX_SAFE_INTEGER;
    return delay;
  }
}
