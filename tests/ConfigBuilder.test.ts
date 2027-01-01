import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { ConfigBuilder } from "../src/core/ConfigBuilder.js";
import { Node, Profile, ProfileType, Protocol } from "../src/core/Models.js";
import { RuleTarget, RoutingMode } from "../src/core/Settings.js";

const node: Node = {
  name: "Test node",
  type: Protocol.VLESS,
  server: "203.0.113.10",
  serverPort: 443,
  uuid: "b831381d-6324-4d53-ad4f-8cda48b30811"
};
const profile: Profile = { id: "p", name: "Test", type: ProfileType.LOCAL, nodes: [node] };

function config(settings: any) {
  return ConfigBuilder.buildConfigJson(profile, settings);
}

describe("Xray certificate pinning (pinnedPeerCertSha256)", () => {
  it("keeps the profile pin for Xray (hex sha256 of the leaf certificate)", () => {
    const pinned: Node = {
      ...node,
      tls: { enabled: true, serverName: "pin.example.com", pinnedPeerCertSha256: "a3".repeat(32) }
    };
    const pinnedProfile: Profile = { ...profile, nodes: [pinned] };
    const raw = JSON.stringify(ConfigBuilder.buildConfigJson(pinnedProfile, { routingMode: RoutingMode.GLOBAL }));
    assert.ok(raw.includes('"pinnedPeerCertSha256":"' + "a3".repeat(32) + '"'), "Xray config must keep the pin");
  });
});

describe("Xray split-tunneling (per-site)", () => {
  it("ignores routeRules when splitTunnelEnabled is false", () => {
    const c = config({
      routingMode: RoutingMode.GLOBAL,
      splitTunnelEnabled: false,
      routeRules: [{ domainSuffix: ["example.com"], target: RuleTarget.PROXY }]
    });
    // API plus mandatory IPv6 rejection remain in this IPv4-only build.
    assert.equal(c.routing.rules.length, 2);
  });

  it("emits a field rule for a domain-suffix proxy rule", () => {
    const c = config({
      routingMode: RoutingMode.GLOBAL,
      splitTunnelEnabled: true,
      routeRules: [{ domainSuffix: ["example.com"], target: RuleTarget.PROXY }]
    });
    const rule = c.routing.rules.find((r: any) => r.domain && r.domain.includes("domain:example.com"));
    assert.ok(rule, "expected a field rule with the domain");
    assert.deepEqual(rule.domain, ["domain:example.com"]);
    assert.equal(rule.outboundTag, "proxy");
  });

  it("prefixes exact domains with full: and ipCidr becomes ip", () => {
    const c = config({
      routingMode: RoutingMode.GLOBAL,
      splitTunnelEnabled: true,
      routeRules: [
        { domain: ["exact.com"], target: RuleTarget.DIRECT },
        { ipCidr: ["10.0.0.0/8"], target: RuleTarget.DIRECT }
      ]
    });
    const dom = c.routing.rules.find((r: any) => r.domain && r.domain.includes("full:exact.com"));
    assert.ok(dom, "expected full: prefix for exact domain");
    const ip = c.routing.rules.find((r: any) => r.ip && r.ip.includes("10.0.0.0/8"));
    assert.ok(ip, "expected ip field for ipCidr");
    assert.equal(ip.outboundTag, "direct");
  });

  it("maps domainKeyword to keyword: and reject to the block outbound", () => {
    const c = config({
      routingMode: RoutingMode.GLOBAL,
      splitTunnelEnabled: true,
      routeRules: [{ domainKeyword: ["ads"], target: RuleTarget.REJECT }]
    });
    const rule = c.routing.rules.find((r: any) => r.domain && r.domain.includes("keyword:ads"));
    assert.ok(rule);
    assert.equal(rule.outboundTag, "block");
    assert.ok(c.outbounds.some((o: any) => o.protocol === "blackhole" && o.tag === "block"));
  });

  it("refuses unsupported inverse port/protocol policies instead of silently ignoring invert", () => {
    assert.throws(() => config({routingMode: RoutingMode.GLOBAL, splitTunnelEnabled: true,
      routeRules: [{port: ["53"], protocol: ["dns"], invert: true, target: RuleTarget.DIRECT}]}), /инверсию/);
  });

  it("joins multiple ports into Xray's comma form and keeps ranges", () => {
    const c = config({
      routingMode: RoutingMode.GLOBAL,
      splitTunnelEnabled: true,
      routeRules: [{ port: ["53", "443", "8000-9000"], target: RuleTarget.DIRECT }]
    });
    const rule = c.routing.rules.find((r: any) => r.port);
    assert.ok(rule);
    assert.equal(rule.port, "53,443,8000-9000");
  });

  it("always includes block outbound for mandatory IPv6 rejection", () => {
    const without = config({
      routingMode: RoutingMode.GLOBAL,
      splitTunnelEnabled: true,
      routeRules: [{ domainSuffix: ["x.com"], target: RuleTarget.DIRECT }]
    });
    assert.ok(without.outbounds.some((o: any) => o.tag === "block"));
    const withReject = config({
      routingMode: RoutingMode.GLOBAL,
      splitTunnelEnabled: true,
      routeRules: [{ domainSuffix: ["x.com"], target: RuleTarget.REJECT }]
    });
    assert.ok(withReject.outbounds.some((o: any) => o.tag === "block"));
  });
});
