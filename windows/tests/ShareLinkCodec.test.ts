import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { ShareLinkEncoder } from "../src/core/ShareLinkEncoder.js";
import { ShareLinkParser } from "../src/core/ShareLinkParser.js";
import { Node, Protocol, Profile, ProfileType } from "../src/core/Models.js";

describe("ShareLinkCodec", () => {
  it("vless reality over websocket keeps every field", () => {
    const node: Node = {
      name: "nl-amsterdam-01",
      type: Protocol.VLESS,
      server: "203.0.113.7",
      serverPort: 443,
      uuid: "b831381d-6324-4d53-ad4f-8cda48b30811",
      flow: "xtls-rprx-vision",
      tls: {
        enabled: true,
        serverName: "cdn.example.com",
        alpn: ["h2", "http/1.1"],
        utls: "chrome",
        reality: { enabled: true, publicKey: "xLc3P1sR7v9oPg==", shortId: "abcd" }
      },
      transport: {
        type: "websocket",
        host: ["cdn.example.com"],
        path: "/ws",
        headers: { Host: "cdn.example.com" }
      },
      multiplex: { enabled: true, protocol: "h2mux", maxConnections: 8, padding: true }
    };

    const link = ShareLinkEncoder.encode(node);
    assert.ok(link.startsWith("vless://b831381d-6324-4d53-ad4f-8cda48b30811@203.0.113.7:443?"));
    assert.ok(link.includes("security=reality"));
    assert.ok(link.includes("type=ws"));
    assert.ok(link.endsWith("#nl-amsterdam-01"));

    const back = ShareLinkParser.parse(link);
    assert.equal(back.type, Protocol.VLESS);
    assert.equal(back.server, node.server);
    assert.equal(back.serverPort, node.serverPort);
    assert.equal(back.uuid, node.uuid);
    assert.equal(back.flow, node.flow);
    assert.equal(back.name, node.name);

    assert.ok(back.tls);
    assert.equal(back.tls?.serverName, "cdn.example.com");
    assert.deepEqual(back.tls?.alpn, ["h2", "http/1.1"]);
    assert.equal(back.tls?.utls, "chrome");
    assert.equal(back.tls?.reality?.publicKey, "xLc3P1sR7v9oPg==");
    assert.equal(back.tls?.reality?.shortId, "abcd");

    assert.equal(back.transport?.type, "ws");
    assert.equal(back.transport?.path, "/ws");
    assert.equal(back.transport?.headers?.Host, "cdn.example.com");

    assert.equal(back.multiplex?.enabled, true);
    assert.equal(back.multiplex?.maxConnections, 8);
    assert.equal(back.multiplex?.padding, true);
  });

  it("trojan with tls and no transport", () => {
    const node: Node = {
      name: "trojan-1",
      type: Protocol.TROJAN,
      server: "trojan.example.com",
      serverPort: 8443,
      password: "p@ss word",
      tls: { enabled: true, serverName: "trojan.example.com" }
    };

    const link = ShareLinkEncoder.encode(node);
    assert.ok(link.startsWith("trojan://p%40ss%20word@trojan.example.com:8443?"));
    assert.ok(link.includes("type=tcp"));

    const back = ShareLinkParser.parse(link);
    assert.equal(back.type, Protocol.TROJAN);
    assert.equal(back.password, "p@ss word");
    assert.equal(back.server, "trojan.example.com");
    assert.equal(back.serverPort, 8443);
    assert.equal(back.tls?.enabled, true);
    assert.equal(back.transport, null);
  });

  it("shadowsocks with plugin restores credentials", () => {
    const node: Node = {
      name: "ss-1",
      type: Protocol.SHADOWSOCKS,
      server: "ss.example.com",
      serverPort: 8388,
      method: "aes-128-gcm",
      password: "secret",
      plugin: "obfs-local",
      pluginOpts: "obfs=http;obfs-host=example.com",
      network: ["tcp", "udp"]
    };

    const link = ShareLinkEncoder.encode(node);
    assert.ok(link.startsWith("ss://"));
    assert.ok(link.includes("plugin=obfs-local"));
    assert.ok(link.includes("#ss-1"));

    const back = ShareLinkParser.parse(link);
    assert.equal(back.type, Protocol.SHADOWSOCKS);
    assert.equal(back.method, "aes-128-gcm");
    assert.equal(back.password, "secret");
    assert.equal(back.plugin, "obfs-local");
    assert.deepEqual(back.network, ["tcp", "udp"]);
  });

  it("vmess json payload is base64 and rebuilds node", () => {
    const node: Node = {
      name: "vmess-ws",
      type: Protocol.VMESS,
      server: "vmess.example.com",
      serverPort: 443,
      uuid: "9c1e1f95-3e0c-4b4e-9a4b-3f52bb35cbcb",
      security: "auto",
      tls: { enabled: true, serverName: "vmess.example.com" },
      transport: {
        type: "ws",
        host: ["vmess.example.com"],
        path: "/vm",
        headers: { Host: "vmess.example.com" }
      }
    };

    const link = ShareLinkEncoder.encode(node);
    assert.ok(link.startsWith("vmess://"));

    const back = ShareLinkParser.parse(link);
    assert.equal(back.type, Protocol.VMESS);
    assert.equal(back.uuid, node.uuid);
    assert.equal(back.server, node.server);
    assert.equal(back.serverPort, 443);
    assert.equal(back.transport?.type, "ws");
    assert.equal(back.transport?.path, "/vm");
    assert.equal(back.transport?.headers?.Host, "vmess.example.com");
    assert.equal(back.tls?.enabled, true);
  });

  it("whole profile encodes one link per node", () => {
    const profile: Profile = {
      id: "p1",
      name: "sub",
      type: ProfileType.SUBSCRIPTION,
      nodes: [
        { name: "a", type: Protocol.VLESS, server: "1.1.1.1", serverPort: 443, uuid: "u1" },
        { name: "b", type: Protocol.TROJAN, server: "2.2.2.2", serverPort: 443, password: "pw" }
      ]
    };

    const lines = ShareLinkEncoder.encodeProfile(profile).split("\n");
    assert.equal(lines.length, 2);
    assert.equal(ShareLinkParser.parse(lines[0]).type, Protocol.VLESS);
    assert.equal(ShareLinkParser.parse(lines[1]).type, Protocol.TROJAN);
  });

  it("encoder rejects bad port", () => {
    assert.throws(() => {
      ShareLinkEncoder.encode({
        name: "x",
        type: Protocol.VLESS,
        server: "1.1.1.1",
        serverPort: 70000,
        uuid: "u"
      });
    }, /Port must be in 1..65535/);
  });
});
