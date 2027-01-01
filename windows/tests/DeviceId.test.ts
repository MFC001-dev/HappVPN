import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { DeviceId } from "../src/core/DeviceId.js";
import { DEFAULT_SETTINGS } from "../src/core/Settings.js";

describe("DeviceId", () => {
  it("every install resolves to the same shared ID", () => {
    assert.equal(DeviceId.forRequest(null), DeviceId.SHARED);
    assert.equal(DEFAULT_SETTINGS.deviceId, DeviceId.SHARED);
    assert.equal(DeviceId.forRequest(null), DeviceId.forRequest(DeviceId.SHARED));
    assert.equal(DeviceId.isShared(DeviceId.SHARED), true);
  });

  it("all subscriptions of the app get the identical identity", () => {
    const first = DeviceId.applyToUrl("https://a.example/sub/token1", DeviceId.SHARED);
    const second = DeviceId.applyToUrl("https://b.example/sub/token2?update=1", DeviceId.SHARED);
    const id = `device_name=${DeviceId.SHARED}&device_id=${DeviceId.SHARED}`;
    assert.ok(first.endsWith(id));
    assert.ok(second.includes(`&${id}`));
    assert.deepEqual(DeviceId.headers(DeviceId.SHARED), DeviceId.headers(DeviceId.SHARED));
  });

  it("both query params are added when absent", () => {
    const url = DeviceId.applyToUrl("https://panel.example/subscribe/abc", DeviceId.SHARED);
    assert.equal(
      url,
      `https://panel.example/subscribe/abc?device_name=${DeviceId.SHARED}&device_id=${DeviceId.SHARED}`
    );
  });

  it("existing query and fragment are kept", () => {
    const url = DeviceId.applyToUrl("https://panel.example/sub/abc?legacy=1#tag", "my id");
    assert.equal(
      url,
      "https://panel.example/sub/abc?legacy=1&device_name=my%20id&device_id=my%20id#tag"
    );
  });

  it("a url that already carries a param gets it overwritten by the shared id", () => {
    // Panels bake a per-user device_name into the link; keeping it makes
    // every client count as a separate device. The shared id must win.
    const url = DeviceId.applyToUrl(
      "https://panel.example/sub/abc?device_name=panel-given&token=xyz",
      DeviceId.SHARED
    );
    assert.equal(
      url,
      `https://panel.example/sub/abc?token=xyz&device_name=${DeviceId.SHARED}&device_id=${DeviceId.SHARED}`
    );
  });

  it("the hwid is one shared constant for every install", async () => {
    const { hwId, SHARED_HWID } = await import("../src/core/HwId.js");
    assert.equal(SHARED_HWID.length, 32);
    assert.match(SHARED_HWID, /^[a-f0-9]{32}$/);
    assert.equal(hwId(), SHARED_HWID);
    assert.equal(DeviceId.headers(DeviceId.SHARED)["x-hwid"], SHARED_HWID);
  });

  it("blank id sends nothing", () => {
    const original = "https://panel.example/sub/abc?x=1";
    assert.equal(DeviceId.query(""), "");
    assert.equal(DeviceId.applyToUrl(original, ""), original);
    // HWID/Happ headers are still sent (they prevent the "App not supported"
    // stub); only the shared device_name/device_id URL params and the legacy
    // X-Device-Id/X-Device-Name headers are omitted when id is blank.
    const h = DeviceId.headers("");
    assert.equal(h["User-Agent"]?.startsWith(DeviceId.CLIENT), true);
    assert.equal(h["x-hwid"]?.length, 32);
    assert.equal(h["x-device-os"], process.platform === "win32" ? "Windows" : process.platform === "darwin" ? "macOS" : "Linux");
    assert.equal(h["X-Device-Id"], undefined);
    assert.equal(h["X-Device-Name"], undefined);
    assert.equal(DeviceId.userAgent("").startsWith(DeviceId.CLIENT), true);
  });

  it("custom id is sanitized and can be set", () => {
    const dirty = "  phone\u0001;\"x\"  ";
    const clean = DeviceId.sanitize(dirty);
    assert.ok(!clean.includes("\u0001"));
    assert.equal(DeviceId.forRequest(dirty), clean);
    assert.equal(DeviceId.headers(clean)["X-Device-Id"], clean);
    assert.ok(DeviceId.userAgent(clean).startsWith(DeviceId.CLIENT));
    assert.ok(DeviceId.userAgent(clean).includes("(device phone;\"x\")"));
  });

  it("oversized id is clamped", () => {
    assert.equal(DeviceId.sanitize("z".repeat(500)).length, DeviceId.MAX_LENGTH);
  });
});
