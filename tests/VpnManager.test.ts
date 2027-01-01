import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { VpnManager, VpnState } from "../src/platform/VpnManager.js";

describe("VpnManager engine selection", () => {
  it("starts disconnected", () => {
    const m = new VpnManager();
    assert.equal(m.getState(), VpnState.DISCONNECTED);
    assert.equal(m.activeEngineName(), "xray");
  });

  it("uses Xray for TUN, system proxy and legacy settings", () => {
    const m = new VpnManager();
    assert.equal(m.engineName({ tunnelMode: "tun" } as any), "xray");
    assert.equal(m.engineName({ tunnelMode: "system_proxy" } as any), "xray");
    // legacy stores may not have tunnelMode at all → safe default is Xray
    assert.equal(m.engineName({} as any), "xray");
  });

  it("exposes the same log/traffic surface as the old XrayService wrapper", () => {
    const m = new VpnManager();
    assert.ok(Array.isArray(m.getLogs()));
    assert.deepEqual(m.getTraffic(), { up: 0, down: 0 });
    assert.deepEqual(m.getSessionTotal(), { upload: 0, download: 0 });
    assert.equal(m.getActiveProfile(), null);
    assert.equal(m.getActiveNodeTag(), null);
    m.clearLogs();
    m.clearActiveSelection();
  });
});
