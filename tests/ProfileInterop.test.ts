import { it } from "node:test";
import assert from "node:assert/strict";
import { ProfileAdapter } from "../src/core/ProfileAdapter.js";
it("imports a legacy Windows profile without mistaking it for a node", () => {
  const input = { id: "legacy", name: "NL", type: "subscription", subscriptionUrl: "https://example.invalid/sub", nodes: [{ name: "NL", type: "vless", server: "203.0.113.1", serverPort: 443, uuid: "test" }] };
  const profiles = ProfileAdapter.decode(JSON.stringify(input));
  assert.equal(profiles[0].nodes[0].server, "203.0.113.1");
  assert.equal(profiles[0].subscriptionUrl, input.subscriptionUrl);
  assert.deepEqual(ProfileAdapter.decode(ProfileAdapter.encode(profiles)), profiles);
});
