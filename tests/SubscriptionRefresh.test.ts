import { it } from "node:test";
import assert from "node:assert/strict";
import * as fs from "node:fs";
import * as os from "node:os";
import * as path from "node:path";
import { createAppServer } from "../src/server/appServer.js";
import { Protocol } from "../src/core/Models.js";

it("preserves cached subscription nodes when a 200 response parses to zero servers", async () => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), "happ-refresh-empty-"));
  const previousDataDir = process.env.HAPPVPN_DATA_DIR;
  const originalFetch = globalThis.fetch;
  process.env.HAPPVPN_DATA_DIR = temp;
  const { server, store } = createAppServer(0);
  const cached = { name: "Cached server", type: Protocol.VLESS, server: "cached.invalid", serverPort: 443, uuid: "test-uuid" };
  try {
    const profile = store.add({
      id: "cached-subscription",
      name: "Subscription",
      type: "subscription",
      subscriptionUrl: "https://subscription.invalid/opaque-token",
      nodes: [cached]
    } as any);

    globalThis.fetch = async (input: any, init?: any) => {
      const url = typeof input === "string" ? input : input?.url;
      if (url?.startsWith("https://subscription.invalid/")) {
        return new Response("provider response without supported server links", { status: 200, headers: { "content-type": "text/plain" } });
      }
      return originalFetch(input, init);
    };

    await new Promise<void>(resolve => server.listen(0, "127.0.0.1", resolve));
    const port = (server.address() as any).port;
    const response = await originalFetch(`http://127.0.0.1:${port}/api/profiles/${profile.id}/refresh`, { method: "POST" });
    assert.equal(response.status, 500);
    const result = await response.json() as any;
    assert.match(result.error, /вернула 0 поддерживаемых серверов/);
    assert.match(result.error, /формат=text, Content-Type=text\/plain/);
    assert.doesNotMatch(result.error, /opaque-token|provider response/);
    assert.deepEqual(store.byId(profile.id)?.nodes.map(node => node.server), ["cached.invalid"]);
  } finally {
    globalThis.fetch = originalFetch;
    await new Promise<void>(resolve => server.close(() => resolve()));
    if (previousDataDir === undefined) delete process.env.HAPPVPN_DATA_DIR;
    else process.env.HAPPVPN_DATA_DIR = previousDataDir;
    fs.rmSync(temp, { recursive: true, force: true });
  }
});
