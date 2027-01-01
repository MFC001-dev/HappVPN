import { describe, it } from "node:test";
import assert from "node:assert/strict";
import * as fs from "node:fs";
import * as os from "node:os";
import * as path from "node:path";
import {
  groupNodes,
  findNodeGroup,
  selectNodeInGroup,
  resolveSelectedNode,
  nodeIdentityKey,
  normalizeNodeName,
  sortNodeGroups
} from "../src/core/NodeGroup.js";
import { ConfigBuilder } from "../src/core/ConfigBuilder.js";
import { ProfileStore } from "../src/core/ProfileStore.js";
import { Node, Profile, ProfileType, Protocol, nodeRemovalKey } from "../src/core/Models.js";
import { NodeSortOrder } from "../src/core/Settings.js";

describe("NodeGroup grouping", () => {
  const node = (name: string, server: string, port: number = 443, uuid: string = "uuid"): Node => ({
    name,
    type: Protocol.VLESS,
    server,
    serverPort: port,
    uuid
  });

  it("groups same display names with different addresses into one card", () => {
    const nodes = [
      node("NL 1", "203.0.113.1"),
      node("DE 1", "203.0.113.2"),
      node("NL 1", "203.0.113.3")
    ];
    const groups = groupNodes(nodes);
    assert.equal(groups.length, 2);
    const nl = groups.find(g => g.displayName === "NL 1");
    assert.ok(nl);
    assert.deepEqual(nl.nodes.map(n => n.server), ["203.0.113.1", "203.0.113.3"]);
  });

  it("compares names case-insensitively and ignores surrounding whitespace", () => {
    const nodes = [
      node("NL 1", "203.0.113.1"),
      node("  nl 1  ", "203.0.113.2"),
      node("NL 1", "203.0.113.3")
    ];
    const groups = groupNodes(nodes);
    assert.equal(groups.length, 1);
    assert.equal(groups[0].key, "nl 1");
    assert.equal(groups[0].nodes.length, 3);
    assert.equal(normalizeNodeName("  NL 1 "), "nl 1");
  });

  it("does not merge different names", () => {
    const groups = groupNodes([node("NL 1", "203.0.113.1"), node("NL 2", "203.0.113.2")]);
    assert.equal(groups.length, 2);
  });

  it("does not merge blank names with different servers", () => {
    const groups = groupNodes([node("", "203.0.113.1"), node("", "203.0.113.2")]);
    assert.equal(groups.length, 2);
  });

  it("preserves first-appearance order of groups and original order inside a group", () => {
    const nodes = [
      node("B", "203.0.113.1"),
      node("A", "203.0.113.2"),
      node("B", "203.0.113.3"),
      node("A", "203.0.113.4")
    ];
    const groups = groupNodes(nodes);
    assert.deepEqual(groups.map(g => g.displayName), ["B", "A"]);
    assert.deepEqual(groups[0].nodes.map(n => n.server), ["203.0.113.1", "203.0.113.3"]);
    assert.deepEqual(groups[1].nodes.map(n => n.server), ["203.0.113.2", "203.0.113.4"]);
  });

  it("finds a group by tag regardless of case and whitespace", () => {
    const groups = groupNodes([node("NL 1", "203.0.113.1")]);
    assert.equal(findNodeGroup(groups, "  nl 1 ")?.displayName, "NL 1");
    assert.equal(findNodeGroup(groups, "DE 1"), undefined);
  });

  it("gives different identities to same-named nodes with different addresses", () => {
    const a = node("NL 1", "203.0.113.1");
    const b = node("NL 1", "203.0.113.2");
    assert.notEqual(nodeIdentityKey(a), nodeIdentityKey(b));
    assert.equal(nodeIdentityKey(a), nodeIdentityKey({ ...a }));
  });
});

describe("NodeGroup ping selection", () => {
  const node = (name: string, server: string): Node => ({
    name,
    type: Protocol.VLESS,
    server,
    serverPort: 443,
    uuid: "uuid"
  });
  const groupOf = (nodes: Node[]) => groupNodes(nodes)[0];

  it("selects the smallest successfully measured ping", () => {
    const nodes = [node("NL 1", "203.0.113.1"), node("NL 1", "203.0.113.2"), node("NL 1", "203.0.113.3")];
    const delays = new Map<string, number>([
      [nodeIdentityKey(nodes[0]), 120],
      [nodeIdentityKey(nodes[1]), 25],
      [nodeIdentityKey(nodes[2]), 80]
    ]);
    const selected = selectNodeInGroup(groupOf(nodes), n => delays.get(nodeIdentityKey(n)) ?? null);
    assert.equal(selected.server, "203.0.113.2");
  });

  it("falls back to the first address when no ping was measured", () => {
    const nodes = [node("NL 1", "203.0.113.1"), node("NL 1", "203.0.113.2")];
    assert.equal(selectNodeInGroup(groupOf(nodes), () => null).server, "203.0.113.1");
    assert.equal(selectNodeInGroup(groupOf(nodes), () => undefined).server, "203.0.113.1");
  });

  it("falls back to the first address when every ping failed", () => {
    const nodes = [node("NL 1", "203.0.113.1"), node("NL 1", "203.0.113.2")];
    assert.equal(selectNodeInGroup(groupOf(nodes), () => -1).server, "203.0.113.1");
  });

  it("prefers a measured address over unknown and failed ones", () => {
    const nodes = [node("NL 1", "203.0.113.1"), node("NL 1", "203.0.113.2"), node("NL 1", "203.0.113.3")];
    const delays = new Map<string, number | null>([
      [nodeIdentityKey(nodes[0]), null],
      [nodeIdentityKey(nodes[1]), -1],
      [nodeIdentityKey(nodes[2]), 300]
    ]);
    const selected = selectNodeInGroup(groupOf(nodes), n => delays.get(nodeIdentityKey(n)) ?? null);
    assert.equal(selected.server, "203.0.113.3");
  });

  it("keeps the earliest address on a ping tie", () => {
    const nodes = [node("NL 1", "203.0.113.1"), node("NL 1", "203.0.113.2")];
    const selected = selectNodeInGroup(groupOf(nodes), () => 50);
    assert.equal(selected.server, "203.0.113.1");
  });

  it("resolveSelectedNode returns the exact saved address without ping data", () => {
    const nodes = [node("NL 1", "203.0.113.1"), node("NL 1", "203.0.113.2")];
    const resolved = resolveSelectedNode(nodes, "NL 1", nodeIdentityKey(nodes[1]));
    assert.equal(resolved?.server, "203.0.113.2");
  });

  it("resolveSelectedNode falls back to the first address of the group by tag only", () => {
    const nodes = [node("NL 1", "203.0.113.1"), node("NL 1", "203.0.113.2"), node("DE 1", "203.0.113.3")];
    assert.equal(resolveSelectedNode(nodes, "nl 1")?.server, "203.0.113.1");
    assert.equal(resolveSelectedNode(nodes, "DE 1")?.server, "203.0.113.3");
  });

  it("resolveSelectedNode with ping data picks the minimum ping, not the first address", () => {
    const nodes = [node("NL 1", "203.0.113.1"), node("NL 1", "203.0.113.2")];
    const delays = new Map<string, number>([[nodeIdentityKey(nodes[1]), 10]]);
    const resolved = resolveSelectedNode(nodes, "NL 1", nodeIdentityKey(nodes[0]), n => delays.get(nodeIdentityKey(n)) ?? null);
    assert.equal(resolved?.server, "203.0.113.2");
  });

  it("resolveSelectedNode with unknown pings falls back to the first address", () => {
    const nodes = [node("NL 1", "203.0.113.1"), node("NL 1", "203.0.113.2")];
    const resolved = resolveSelectedNode(nodes, "NL 1", null, () => null);
    assert.equal(resolved?.server, "203.0.113.1");
  });

  it("sorting groups by ping uses the selected address and keeps group addresses untouched", () => {
    const nodes = [
      node("B", "203.0.113.1"),
      node("B", "203.0.113.2"),
      node("A", "203.0.113.3")
    ];
    const groups = groupNodes(nodes);
    const delays = new Map<string, number>([
      [nodeIdentityKey(nodes[0]), 200],
      [nodeIdentityKey(nodes[1]), 30],
      [nodeIdentityKey(nodes[2]), 100]
    ]);
    const sorted = sortNodeGroups(groups, n => delays.get(nodeIdentityKey(n)) ?? null, NodeSortOrder.PING);
    assert.deepEqual(sorted.map(g => g.displayName), ["B", "A"]);
    assert.deepEqual(sorted[0].nodes.map(n => n.server), ["203.0.113.1", "203.0.113.2"]);
  });
});

describe("NodeGroup VPN config uses the exact selected address", () => {
  const vless = (name: string, server: string, uuid: string = "uuid"): Node => ({
    name,
    type: Protocol.VLESS,
    server,
    serverPort: 443,
    uuid
  });
  const profile = (nodes: Node[]): Profile => ({ id: "p", name: "Test", type: ProfileType.SUBSCRIPTION, nodes });

  it("builds the outbound for the exact address, not the first with the same name", () => {
    const first = vless("NL 1", "203.0.113.1", "first");
    const second = vless("NL 1", "203.0.113.2", "second");
    const root = ConfigBuilder.buildConfigJson(profile([first, second]), {}, "NL 1", nodeIdentityKey(second));
    assert.equal(root.outbounds[0].settings.vnext[0].address, "203.0.113.2");
    assert.equal(root.outbounds[0].settings.vnext[0].users[0].id, "second");
  });

  it("falls back to the first address of the group when only the tag is given", () => {
    const first = vless("NL 1", "203.0.113.1", "first");
    const second = vless("NL 1", "203.0.113.2", "second");
    const root = ConfigBuilder.buildConfigJson(profile([first, second]), {}, "NL 1");
    assert.equal(root.outbounds[0].settings.vnext[0].address, "203.0.113.1");
  });

  it("does not affect other groups when resolving by exact key", () => {
    const nl = vless("NL 1", "203.0.113.1");
    const de = vless("DE 1", "203.0.113.9");
    const root = ConfigBuilder.buildConfigJson(profile([nl, de]), {}, "DE 1", nodeIdentityKey(de));
    assert.equal(root.outbounds[0].settings.vnext[0].address, "203.0.113.9");
  });
});

describe("NodeGroup deletion safety", () => {
  it("removes only the exact address and keeps other addresses of the group", () => {
    const temp = fs.mkdtempSync(path.join(os.tmpdir(), "happ-group-delete-"));
    try {
      const store = new ProfileStore(path.join(temp, "store.json"));
      const first: Node = { name: "NL 1", type: Protocol.VLESS, server: "203.0.113.1", serverPort: 443, uuid: "first" };
      const second: Node = { name: "NL 1", type: Protocol.VLESS, server: "203.0.113.2", serverPort: 443, uuid: "second" };
      const other: Node = { name: "DE 1", type: Protocol.VLESS, server: "203.0.113.3", serverPort: 443, uuid: "other" };
      const profile = store.add({ id: "p1", name: "Sub", type: ProfileType.SUBSCRIPTION, nodes: [first, second, other] } as any);
      store.setSelectedNodeTag("NL 1", nodeIdentityKey(second));

      assert.equal(store.removeNode(profile.id, nodeRemovalKey(first)), true);
      assert.deepEqual(store.byId(profile.id)?.nodes.map(n => n.server), ["203.0.113.2", "203.0.113.3"]);
      // Group selection survives; exact key still points at the remaining address.
      assert.equal(store.getSelectedNodeTag(), "NL 1");
      assert.equal(store.getSelectedNodeKey(), nodeIdentityKey(second));

      assert.equal(store.removeNode(profile.id, nodeRemovalKey(second)), true);
      assert.deepEqual(store.byId(profile.id)?.nodes.map(n => n.server), ["203.0.113.3"]);
      // Group is gone, so selection safely moves to the remaining node.
      assert.equal(store.getSelectedNodeTag(), "DE 1");
      assert.equal(store.getSelectedNodeKey(), nodeIdentityKey(other));
    } finally {
      fs.rmSync(temp, { recursive: true, force: true });
    }
  });
});

describe("NodeGroup deletion clears stale exact key", () => {
  it("keeps the group but clears the key when the selected address is removed", () => {
    const temp = fs.mkdtempSync(path.join(os.tmpdir(), "happ-group-delete-key-"));
    try {
      const store = new ProfileStore(path.join(temp, "store.json"));
      const first: Node = { name: "NL 1", type: Protocol.VLESS, server: "203.0.113.1", serverPort: 443, uuid: "first" };
      const second: Node = { name: "NL 1", type: Protocol.VLESS, server: "203.0.113.2", serverPort: 443, uuid: "second" };
      const profile = store.add({ id: "p1", name: "Sub", type: ProfileType.SUBSCRIPTION, nodes: [first, second] } as any);
      store.setSelectedNodeTag("NL 1", nodeIdentityKey(first));
      assert.equal(store.removeNode(profile.id, nodeRemovalKey(first)), true);
      assert.deepEqual(store.byId(profile.id)?.nodes.map(n => n.server), ["203.0.113.2"]);
      assert.equal(store.getSelectedNodeTag(), "NL 1");
      assert.equal(store.getSelectedNodeKey(), null);
    } finally {
      fs.rmSync(temp, { recursive: true, force: true });
    }
  });
});
