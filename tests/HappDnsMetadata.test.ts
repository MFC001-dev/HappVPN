import test from "node:test";
import assert from "node:assert/strict";
import { SubscriptionParser } from "../src/core/SubscriptionParser.js";
import { ConfigBuilder } from "../src/core/ConfigBuilder.js";
import { DEFAULT_SETTINGS } from "../src/core/Settings.js";
import { ProfileType } from "../src/core/Models.js";

test("Happ DoH metadata from body/header is applied to Xray DNS bootstrap", () => {
  const parsed = SubscriptionParser.parse(`#server-address-resolve-enable: 1\n#server-address-resolve-dns-domain: https://common.dot.dns.yandex.net/dns-query\n#server-address-resolve-dns-ip: 77.88.8.8\nvless://b831381d-6324-4d53-ad4f-8cda48b30811@example.org:443?security=tls&sni=example.org#Test`, {
    "server-address-resolve-enable": "1"
  });
  assert.equal(parsed.serverAddressResolveEnabled, true);
  assert.equal(parsed.serverAddressResolveDnsIp, "77.88.8.8");
  const profile = { id: "p", name: "p", type: ProfileType.SUBSCRIPTION, ...parsed };
  const dns = ConfigBuilder.buildConfigJson(profile, DEFAULT_SETTINGS).dns;
  assert.equal(dns.servers[0].address, "https://common.dot.dns.yandex.net/dns-query");
  assert.deepEqual(dns.servers[0].domains, ["full:example.org"]);
  assert.equal(dns.servers[0].tag, "dns-bootstrap");
  assert.equal(dns.servers.at(-1).tag, "dns-remote");
  assert.equal(dns.hosts["common.dot.dns.yandex.net"], "77.88.8.8");
  assert.equal(ConfigBuilder.buildConfigJson(profile, DEFAULT_SETTINGS).outbounds[0].streamSettings.sockopt.domainStrategy, "ForceIPv4");
});

test("invalid Happ DoH metadata is inert", () => {
  const parsed = SubscriptionParser.parse(`#server-address-resolve-enable: 1\n#server-address-resolve-dns-domain: http://doh.example/query\n#server-address-resolve-dns-ip: bad\nvless://b831381d-6324-4d53-ad4f-8cda48b30811@example.org:443#Test`);
  assert.equal(parsed.serverAddressResolveEnabled, false);
});

for (const tunnelMode of ["tun", "system_proxy"] as const) test(`server DNS is independent of the proxy in ${tunnelMode}`, () => {
  const parsed = SubscriptionParser.parse("vless://b831381d-6324-4d53-ad4f-8cda48b30811@edge.example.org:443#Test");
  const profile = { id: "p", name: "p", type: ProfileType.SUBSCRIPTION, ...parsed };
  const c = ConfigBuilder.buildConfigJson(profile, {...DEFAULT_SETTINGS, tunnelMode, bootstrapDns: "1.1.1.1", remoteDns: "8.8.8.8"});
  const bootstrap = c.dns.servers.filter((s: any) => s.tag === "dns-bootstrap");
  assert.deepEqual(bootstrap.map((s: any) => s.address), ["https://1.1.1.1/dns-query", "1.1.1.1", "tcp://1.1.1.1"]);
  assert.ok(bootstrap.every((s: any) => s.skipFallback && s.domains.includes("full:edge.example.org")));
  assert.equal(bootstrap[0].finalQuery, undefined);
  assert.equal(bootstrap[2].finalQuery, true);
  assert.equal(c.dns.servers.at(-1).address, "https://8.8.8.8/dns-query");
  assert.equal(c.routing.rules.find((r: any) => r.inboundTag?.includes("dns-bootstrap")).outboundTag, "direct");
  assert.equal(c.routing.rules.find((r: any) => r.inboundTag?.includes("dns-remote")).outboundTag, "proxy");
});
