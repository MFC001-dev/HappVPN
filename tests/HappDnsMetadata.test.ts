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
  assert.deepEqual(dns.servers, ["https://common.dot.dns.yandex.net/dns-query", DEFAULT_SETTINGS.remoteDns]);
  assert.equal(dns.hosts["common.dot.dns.yandex.net"], "77.88.8.8");
  assert.equal(ConfigBuilder.buildConfigJson(profile, DEFAULT_SETTINGS).outbounds[0].streamSettings.sockopt.domainStrategy, "ForceIPv4");
});

test("invalid Happ DoH metadata is inert", () => {
  const parsed = SubscriptionParser.parse(`#server-address-resolve-enable: 1\n#server-address-resolve-dns-domain: http://doh.example/query\n#server-address-resolve-dns-ip: bad\nvless://b831381d-6324-4d53-ad4f-8cda48b30811@example.org:443#Test`);
  assert.equal(parsed.serverAddressResolveEnabled, false);
});
