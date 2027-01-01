import { it } from "node:test";
import assert from "node:assert/strict";
import { SubscriptionParser } from "../src/core/SubscriptionParser.js";
import { Protocol } from "../src/core/Models.js";

it("parses Xray JSON arrays, restores human-readable config names, and omits direct outbounds", () => {
  const configs = [
    { remarks: "EU Premium 01", dns: { servers: ["1.1.1.1"] }, outbounds: [
      { tag: "proxy", protocol: "vless", settings: { vnext: [{ address: "node-a.invalid", port: 443, users: [{ id: "uuid-a", flow: "xtls-rprx-vision" }] }] }, streamSettings: { network: "raw", security: "reality", realitySettings: { serverName: "front.invalid", publicKey: "pub-a", shortId: "id-a" } } },
      { tag: "direct", protocol: "freedom", settings: {} }
    ] },
    { outbounds: [
      { tag: "proxy-2", protocol: "trojan", settings: { servers: [{ address: "node-b.invalid", port: 8443, password: "pw-b" }] }, streamSettings: { network: "ws", security: "tls", tlsSettings: { serverName: "node-b.invalid" }, wsSettings: { path: "/ws", headers: { Host: "cdn.invalid" } } } }
    ] }
  ];
  const parsed = SubscriptionParser.parse(JSON.stringify(configs));
  assert.equal(parsed.nodes.length, 2);
  assert.equal(parsed.nodes[0].name, "EU Premium 01");
  assert.equal(parsed.nodes[0].type, Protocol.VLESS);
  assert.equal(parsed.nodes[0].server, "node-a.invalid");
  assert.equal(parsed.nodes[0].uuid, "uuid-a");
  assert.equal(parsed.nodes[0].tls?.reality?.publicKey, "pub-a");
  assert.equal(parsed.nodes[1].name, "node-b.invalid:8443");
  assert.equal(parsed.nodes[1].type, Protocol.TROJAN);
  assert.equal(parsed.nodes[1].password, "pw-b");
  assert.equal(parsed.nodes[1].transport?.type, "ws");
  assert.equal(parsed.nodes[1].transport?.path, "/ws");
});

it("parses modern flat-format Xray outbounds (address/port/id without vnext)", () => {
  const config = { remarks: "Flat Server", outbounds: [
    { tag: "proxy", protocol: "vless", settings: { address: "flat.invalid", port: 443, id: "uuid-flat", encryption: "none" },
      streamSettings: { method: "raw", security: "reality", realitySettings: { serverName: "front.invalid", password: "pub-flat", shortId: "id-flat" } } },
    { tag: "proxy-2", protocol: "trojan", settings: { address: "flat2.invalid", port: 8443, password: "pw-flat" },
      streamSettings: { network: "ws", security: "tls", tlsSettings: { serverName: "flat2.invalid" }, wsSettings: { path: "/ws" } } }
  ] };
  const parsed = SubscriptionParser.parse(JSON.stringify(config));
  assert.equal(parsed.nodes.length, 2);
  assert.equal(parsed.nodes[0].name, "Flat Server");
  assert.equal(parsed.nodes[0].server, "flat.invalid");
  assert.equal(parsed.nodes[0].serverPort, 443);
  assert.equal(parsed.nodes[0].uuid, "uuid-flat");
  assert.equal(parsed.nodes[0].tls?.reality?.publicKey, "pub-flat");
  assert.equal(parsed.nodes[1].server, "flat2.invalid");
  assert.equal(parsed.nodes[1].password, "pw-flat");
  assert.equal(parsed.nodes[1].transport?.type, "ws");
});
