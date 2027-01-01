import { it } from "node:test";
import assert from "node:assert/strict";
import * as fs from "node:fs";
import * as path from "node:path";
import * as os from "node:os";
import { createAppServer } from "../src/server/appServer.js";
import { Protocol } from "../src/core/Models.js";

it("the actual API imports a mobile export, preserves its subscription, rejects garbage without adding empty profiles", async () => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), "happ-api-"));
  const before = process.env.HAPPVPN_DATA_DIR;
  process.env.HAPPVPN_DATA_DIR = temp;
  const { server, store } = createAppServer(0);
  try {
    await new Promise<void>(resolve => server.listen(0, "127.0.0.1", resolve));
    const port = (server.address() as any).port;
    const send = (rawText: string) => fetch(`http://127.0.0.1:${port}/api/profiles`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ rawText }) });
    assert.equal(store.getProfiles().length, 0);
    const profile = { id: "source", name: "Imported", type: "subscription", subscriptionUrl: "https://example.invalid/sub", nodes: [{name:"NL",type:"vless",server:"203.0.113.1",serverPort:443,uuid:"test"}] };
    const res = await send(JSON.stringify({app:"happ",version:1,profiles:[profile]}));
    assert.equal(res.status, 200);
    const data = await res.json() as any;
    assert.equal(data.profile.subscriptionUrl, profile.subscriptionUrl);
    assert.equal(data.profile.nodes[0].server, profile.nodes[0].server);
    assert.notEqual(data.profile.id, "source");
    const bad = await send("not a profile");
    assert.equal(bad.status, 400);
    assert.equal(store.getProfiles().length, 1);
  } finally {
    await new Promise<void>(resolve => server.close(() => resolve()));
    if (before === undefined) delete process.env.HAPPVPN_DATA_DIR; else process.env.HAPPVPN_DATA_DIR = before;
    fs.rmSync(temp, { recursive: true, force: true });
  }
});


it("deletes an individual server through the API and keeps it excluded after subscription refresh", async () => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), "happ-delete-api-"));
  const before = process.env.HAPPVPN_DATA_DIR;
  process.env.HAPPVPN_DATA_DIR = temp;
  const { server, store } = createAppServer(0);
  try {
    await new Promise<void>(resolve => server.listen(0, "127.0.0.1", resolve));
    const port = (server.address() as any).port;
    const first = { name: "NL 1", type: Protocol.VLESS, server: "nl.example", serverPort: 443, uuid: "one" };
    const second = { name: "DE 1", type: Protocol.VLESS, server: "de.example", serverPort: 443, uuid: "two" };
    const profile = store.add({
      id: "sub-delete-test", name: "Subscription", type: "subscription",
      subscriptionUrl: "https://example.invalid/sub", nodes: [first, second]
    } as any);

    const response = await fetch(`http://127.0.0.1:${port}/api/profiles/${profile.id}/nodes`, {
      method: "DELETE",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ node: first })
    });
    assert.equal(response.status, 200);
    assert.equal((await response.json() as any).profileRemoved, false);
    assert.deepEqual(store.byId(profile.id)?.nodes.map(node => node.name), ["DE 1"]);

    store.refreshSubscription(profile.id, [first, second], "refreshed");
    assert.deepEqual(store.byId(profile.id)?.nodes.map(node => node.name), ["DE 1"]);
    assert.equal(store.byId(profile.id)?.excludedNodeKeys?.length, 1);
  } finally {
    await new Promise<void>(resolve => server.close(() => resolve()));
    if (before === undefined) delete process.env.HAPPVPN_DATA_DIR; else process.env.HAPPVPN_DATA_DIR = before;
    fs.rmSync(temp, { recursive: true, force: true });
  }
});
