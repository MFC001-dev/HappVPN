import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { NodeSort } from "../src/core/NodeSort.js";
import { Node, Protocol } from "../src/core/Models.js";
import { NodeSortOrder } from "../src/core/Settings.js";

describe("NodeSort", () => {
  const node = (name: string, server: string = "203.0.113.7"): Node => ({
    name,
    type: Protocol.VLESS,
    server,
    serverPort: 443,
    uuid: "b831381d-6324-4d53-ad4f-8cda48b30811"
  });

  const nodes = [node("NL 10"), node("de-2"), node("NL 2"), node("AT 1")];

  it("default keeps the subscription order", () => {
    assert.deepEqual(
      NodeSort.sort(nodes, () => null, NodeSortOrder.DEFAULT).map(n => n.name),
      ["NL 10", "de-2", "NL 2", "AT 1"]
    );
  });

  it("name sort is case-insensitive and digit aware", () => {
    assert.deepEqual(
      NodeSort.sort(nodes, () => null, NodeSortOrder.NAME).map(n => n.name),
      ["AT 1", "de-2", "NL 2", "NL 10"]
    );
  });

  it("blank names sort under their address", () => {
    const list = [node("", "zeta.example"), node("alpha")];
    const sorted = NodeSort.sort(list, () => null, NodeSortOrder.NAME);
    assert.deepEqual(sorted.map(n => n.name), ["alpha", ""]);
    assert.equal(sorted[1].server, "zeta.example");
  });

  it("ping sort puts unreachable nodes below reachable and untested nodes", () => {
    const delays: Record<string, number | null> = {
      "AT 1": 40,
      "de-2": 12,
      "NL 2": -1,   // unreachable
      "NL 10": null // untested
    };
    const sorted = NodeSort.sort(nodes, n => delays[n.name], NodeSortOrder.PING);
    assert.deepEqual(sorted.map(n => n.name), ["de-2", "AT 1", "NL 10", "NL 2"]);
  });

  it("puts every failed ping after all untested servers", () => {
    const list = [node("AA failed"), node("ZZ untested"), node("MM reachable")];
    const delays: Record<string, number | null | undefined> = {
      "AA failed": -1,
      "MM reachable": 300
    };
    assert.deepEqual(
      NodeSort.sort(list, item => delays[item.name], NodeSortOrder.PING).map(item => item.name),
      ["MM reachable", "ZZ untested", "AA failed"]
    );
  });

  it("equal delays tie break by name", () => {
    const sorted = NodeSort.sort(nodes, () => 33, NodeSortOrder.PING);
    assert.deepEqual(sorted.map(n => n.name), ["AT 1", "de-2", "NL 2", "NL 10"]);
  });

  it("natural compare handles leading zeros and prefixes", () => {
    assert.equal(NodeSort.compareNatural("node-007", "node-7"), 0);
    assert.ok(NodeSort.compareNatural("a1b", "a2b") < 0);
    assert.ok(NodeSort.compareNatural("a1", "a10") < 0);
    assert.ok(NodeSort.compareNatural("a", "a1") < 0);
    assert.ok(NodeSort.compareNatural("FREE-DE-1", "free-de-2") < 0);
  });

  it("sorting is stable for empty and single lists", () => {
    assert.equal(NodeSort.sort([], () => null, NodeSortOrder.PING).length, 0);
    assert.equal(NodeSort.sort([node("only")], () => 5, NodeSortOrder.NAME).length, 1);
  });
});
