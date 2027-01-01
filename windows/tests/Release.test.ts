import { describe, it } from "node:test";
import assert from "node:assert/strict";
import * as fs from "node:fs";
import * as os from "node:os";
import * as path from "node:path";
import vm from "node:vm";
import { prepareDataDirectory } from "../src/core/DataPaths.js";

describe("Install-local storage", () => {
  it("copies old profiles without modifying the original and never overwrites new data", () => {
    const temp = fs.mkdtempSync(path.join(os.tmpdir(), "happ-test-"));
    try {
      const legacy = path.join(temp, "legacy");
      const next = path.join(temp, "install", "data");
      fs.mkdirSync(legacy);
      const raw = JSON.stringify({ profiles: [{ id: "p" }], settings: { remoteDns: "9.9.9.9" } });
      fs.writeFileSync(path.join(legacy, "store.json"), raw);
      prepareDataDirectory(next, legacy);
      assert.equal(fs.readFileSync(path.join(next, "store.json"), "utf8"), raw);
      assert.equal(fs.readFileSync(path.join(legacy, "store.json"), "utf8"), raw);
      fs.writeFileSync(path.join(next, "store.json"), '{"profiles":[]}');
      prepareDataDirectory(next, legacy);
      assert.equal(fs.readFileSync(path.join(next, "store.json"), "utf8"), '{"profiles":[]}');
      assert.deepEqual(fs.readdirSync(next), ["store.json"]);
    } finally { fs.rmSync(temp, { recursive: true, force: true }); }
  });
  it("does not silently migrate invalid profile storage", () => {
    const temp = fs.mkdtempSync(path.join(os.tmpdir(), "happ-test-"));
    try {
      fs.writeFileSync(path.join(temp, "store.json"), "invalid JSON");
      assert.throws(() => prepareDataDirectory(path.join(temp, "new"), temp));
      assert.equal(fs.readFileSync(path.join(temp, "store.json"), "utf8"), "invalid JSON");
    } finally { fs.rmSync(temp, { recursive: true, force: true }); }
  });
});

describe("Branding and non-modal feedback", () => {
  it("defines every UI function that app.js references at startup (no ReferenceError on load)", () => {
    const js = fs.readFileSync("src/ui/app.js", "utf8");
    // app.js once shipped calling loadProfiles() without a definition: the
    // startup promise rejected, notification wiring after it never ran, and
    // the whole main view stayed dead. Every function referenced at startup
    // must exist as a declaration inside the file.
    const required = [
      "loadProfiles",
      "autoRefreshAllSubscriptions",
      "updateStatusUi",
      "refreshStatus",
      "renderProfiles",
      "renderNodes",
      "renderSiteRules",
      "fetchLogs",
      "connectWs",
      "formatSpeed",
      "formatBytes",
      "updateAppRuleAvailability",
      "openAppPicker",
      "toggleGroupExpanded",
      "selectExactAddress"
    ];
    for (const fn of required) {
      assert.match(js, new RegExp("[^A-Za-z0-9_$]function\\s+" + fn + "\\s*\\("), `missing function declaration: ${fn}`);
    }
    const called = ["loadProfiles", "autoRefreshAllSubscriptions", "updateStatusUi", "formatSpeed", "formatBytes"];
    for (const fn of called) {
      assert.match(js, new RegExp("[^A-Za-z0-9_$]" + fn + "\\s*\\("), `expected an actual call of ${fn}`);
    }
  });

  it("makes the TUN-only app rules block discoverable (notice + one-click enable + policy hint)", () => {
    // Regression: with the default "Системный прокси" mode the whole app-rules
    // block is disabled and users read it as "добавление приложений не работает".
    // The block must carry a visible notice with a one-click TUN switch, and a
    // hint when the process list is ignored under the "all" package policy.
    const html = fs.readFileSync("src/ui/index.html", "utf8");
    const js = fs.readFileSync("src/ui/app.js", "utf8");
    const css = fs.readFileSync("src/ui/styles.css", "utf8");
    assert.ok(html.includes('id="appRulesTunNotice"'), "missing TUN notice in index.html");
    assert.ok(html.includes('id="btnEnableTun"'), "missing one-click TUN button in index.html");
    assert.ok(html.includes('id="packagesUnusedHint"'), "missing package-policy hint in index.html");
    assert.match(js, /function\s+updatePackagesUsageHint\s*\(/);
    assert.match(js, /appRulesTunNotice/);
    assert.match(js, /btnEnableTun/);
    assert.match(js, /packagesUnusedHint/);
    assert.match(css, /\.tun-notice\s*\{/);
    assert.match(css, /\.policy-hint\s*\{/);
    // The notice starts hidden and is revealed by updateAppRuleAvailability.
    assert.match(html, /id="appRulesTunNotice" hidden/);
  });

  it("offers a third-party .exe chooser inside the app picker (Electron only)", () => {
    const html = fs.readFileSync("src/ui/index.html", "utf8");
    const js = fs.readFileSync("src/ui/app.js", "utf8");
    const css = fs.readFileSync("src/ui/styles.css", "utf8");
    assert.ok(html.includes('id="appPickerBrowse"'), "missing third-party browse button in picker modal");
    assert.ok(html.includes('id="appPickerBrowseWrap"'), "missing browse wrap in picker modal");
    // Hidden by default until the Electron bridge is detected in app.js.
    assert.match(js, /appPickerBrowseWrap\.hidden = !hasNative/);
    assert.match(js, /appPickerBrowse[\s\S]*?chooseExe/);
    assert.match(css, /\.modal-browse\s*\{/);
  });

  it("shows every address of a group and the host on node cards", () => {
    // Panels collapse many servers under one display name (e.g. «Авто»);
    // hidden addresses and host-less cards read as "servers are missing".
    const js = fs.readFileSync("src/ui/app.js", "utf8");
    const css = fs.readFileSync("src/ui/styles.css", "utf8");
    assert.match(js, /node-addr-row/, "expanded group must render one row per address");
    assert.match(js, /node-addr-host/, "address rows must show server:port");
    assert.match(js, /node-expand/, "multi-address groups must have an expand toggle");
    assert.match(js, /selectedAddressKey/, "exact address selection state must exist");
    // The host pill is rendered whenever it differs from the display name
    // (no `group.nodes.length > 1 &&` guard before it).
    assert.doesNotMatch(js, /nodes\.length > 1 && bestHost/);
    assert.match(css, /\.node-addr-row\s*\{/);
    assert.match(css, /\.node-addr-host\s*\{/);
  });

  it("retries the panel request with a longer timeout and explains timeouts", () => {
    // One 10 s fetch aborted with the raw DOMException text
    // "The operation was aborted due to timeout" — panels behind a slow or
    // filtered link never made it through, and the error said nothing.
    const src = fs.readFileSync("src/server/appServer.ts", "utf8");
    assert.match(src, /SUB_FETCH_TIMEOUT_MS = 20000/, "panel timeout must be 20 s");
    assert.match(src, /SUB_FETCH_ATTEMPTS = 2/, "panel request must be retried once");
    assert.match(src, /fetchSubscription\(urlWithId, headers\)/, "refresh must go through the resilient fetch helper");
    assert.match(src, /Панель подписки не отвечает/, "timeout error must explain what to check");
    assert.match(src, /Панель подписки недоступна/, "network errors must surface the cause code, not bare 'fetch failed'");
    assert.doesNotMatch(src, /AbortSignal\.timeout\(10000\)/, "single 10 s attempt must be gone");
  });

  it("has only HappVPN as title, uses the Android icon, and no native alerts", () => {
    const html = fs.readFileSync("src/ui/index.html", "utf8");
    const js = fs.readFileSync("src/ui/app.js", "utf8");
    const css = fs.readFileSync("src/ui/styles.css", "utf8");
    assert.ok(html.includes("<title>HappVPN</title>"));
    assert.ok(html.includes('src="assets/icon.png"'));
    assert.doesNotMatch(html, /Windows Client|WIN · x64/);
    // The header shows the icon only: no app-name text next to the logo.
    assert.doesNotMatch(html, /brand-name/);
    assert.doesNotMatch(css, /\.brand-name\s*\{/);
    assert.doesNotMatch(js, /\b(alert|prompt|confirm)\s*\(/);
  });
  it("keeps every ping control icon-only with a transparent, borderless background", () => {
    const css = fs.readFileSync("src/ui/styles.css", "utf8");
    const pingBlock = css.slice(css.indexOf(".ping-symbol-button {"), css.indexOf(".ping-symbol-button:hover"));
    assert.ok(pingBlock.includes("background: transparent"));
    assert.ok(/border:\s*none/.test(pingBlock));
    assert.doesNotMatch(pingBlock, /border:\s*1px\s+solid/);
    assert.doesNotMatch(css, /\.ping-symbol-button[^}]*--bg-input/);
  });
  it("renders messages as text, auto-dismisses success, and keeps errors dismissible", () => {
    class Element {
      children: Element[] = []; textContent = ""; className = ""; parent?: Element; onclick?: () => void;
      attributes: Record<string, string> = {};
      setAttribute(k: string, v: string) { this.attributes[k] = v; }
      append(...children: Element[]) { children.forEach(c => { c.parent = this; this.children.push(c); }); }
      remove() { if (this.parent) this.parent.children = this.parent.children.filter(c => c !== this); }
      get firstElementChild() { return this.children[0]; }
    }
    const host = new Element();
    const timers: (() => void)[] = [];
    const context = vm.createContext({
      document: { getElementById: () => host, createElement: () => new Element(), addEventListener: () => {} },
      window: { addEventListener: () => {} },
      setTimeout: (fn: () => void) => timers.push(fn), console
    });
    vm.runInContext(fs.readFileSync("src/ui/app.js", "utf8"), context);
    vm.runInContext('notify("Скопировано <img onerror=bad>")', context);
    assert.equal(host.children[0].children[0].textContent, "Скопировано <img onerror=bad>");
    assert.equal(timers.length, 1);
    timers[0](); assert.equal(host.children.length, 0);
    vm.runInContext('notify("Ошибка подключения")', context);
    assert.equal(timers.length, 1);
    assert.equal(host.children[0].attributes.role, "alert");
    host.children[0].children[1].onclick!(); assert.equal(host.children.length, 0);
  });
});


describe("Windows installer upgrade settings", () => {
  it("uses a stable AppId and an interactive per-user NSIS installer that preserves app data", () => {
    const pkg = JSON.parse(fs.readFileSync("package.json", "utf8"));
    assert.equal(pkg.build.appId, "com.configvpn.happ");
    assert.equal(pkg.build.nsis.oneClick, false);
    // Per-machine install: the NSIS template requests admin only for the
    // INSTALL itself (Program Files); the APP runs asInvoker without admin.
    assert.equal(pkg.build.nsis.perMachine, true);
    assert.equal(pkg.build.nsis.deleteAppDataOnUninstall, false);
    assert.match(pkg.build.artifactName, /Setup/);
    assert.equal(pkg.build.win.icon, "packaging/icon.ico");
    // Resources are embedded by a cross-platform native JS hook instead of Wine/rcedit.
    assert.equal(pkg.build.win.signAndEditExecutable, false);
    assert.equal(pkg.build.afterPack, "scripts/windows-resources.cjs");
    const resourcesHook = fs.readFileSync("scripts/windows-resources.cjs", "utf8");
    assert.match(resourcesHook, /IconGroupEntry.replaceIconsForResource/);
    // The app must run WITHOUT admin: system-proxy mode is fully per-user, and
    // TUN asks for elevation on demand via app:relaunchElevated.
    assert.equal(pkg.build.win.requestedExecutionLevel, "asInvoker");
    const installer = fs.readFileSync("packaging/installer.nsh", "utf8");
    assert.doesNotMatch(installer, /RMDir\s+\/r\s+\"\$INSTDIR\\data/);
    assert.match(installer, /RMDir \"\$INSTDIR\"/);
  });
});


describe("No-admin operation and connectivity self-check", () => {
  it("keeps profiles next to the client (portable) and falls back to APPDATA when the folder is read-only", () => {
    const src = fs.readFileSync("src/electron/main.ts", "utf8");
    assert.match(src, /resolveDataDirectory/, "data directory must be resolved through the fallback chain");
    // Install-local `data` is the FIRST candidate (portable profiles next to
    // the exe); %APPDATA%\HappVPN\data is only the read-only-folder fallback.
    const first = src.indexOf("candidates: Array<{ dir: string; legacy?: string }> = [");
    assert.ok(first > 0, "candidate chain must exist");
    const localFirst = src.indexOf('path.join(root, "data")', first);
    const appdataFirst = src.indexOf('path.join(appDataRoot, "data")', first);
    assert.ok(localFirst > 0 && localFirst < appdataFirst, "install-local data must be tried before APPDATA");
    assert.match(src, /path\.join\(process\.env\.APPDATA, "HappVPN"\)/, "APPDATA fallback must exist");
    assert.match(src, /app:relaunchElevated/, "elevated relaunch IPC must exist for TUN");
    const pkg = JSON.parse(fs.readFileSync("package.json", "utf8"));
    assert.equal(pkg.build.nsis.allowToChangeInstallationDirectory, true, "installer must let the user pick a writable folder");
    const preload = fs.readFileSync("src/electron/preload.ts", "utf8");
    assert.match(preload, /relaunchElevated/);
  });

  it("clears a stale system proxy left by a crashed session and never touches foreign proxies", () => {
    const src = fs.readFileSync("src/platform/WinProxy.ts", "utf8");
    assert.match(src, /clearStaleProxy/, "stale proxy cleanup must exist");
    assert.match(src, /some\(s => s\.trim\(\) === `127\.0\.0\.1:\$\{port\}`\)/, "cleanup must only drop OUR own 127.0.0.1 entry");
    const server = fs.readFileSync("src/server/appServer.ts", "utf8");
    assert.match(server, /WinProxy\.clearStaleProxy/, "cleanup must run at app startup");
  });

  it("offers an in-app elevated relaunch button for TUN permission errors", () => {
    const js = fs.readFileSync("src/ui/app.js", "utf8");
    const css = fs.readFileSync("src/ui/styles.css", "utf8");
    assert.match(js, /btn-elevate/, "error notification must render the elevate button");
    assert.match(js, /правами администратора/, "button must be shown only for elevation errors");
    assert.match(css, /\.btn-elevate\s*\{/);
  });
it("moves the system proxy to a free port when the configured one is held by another app", () => {
    const xray = fs.readFileSync("src/platform/XrayService.ts", "utf8");
    assert.match(xray, /findFreePort/, "a free local port must be found before spawning");
    assert.match(xray, /занят другим приложением/, "the port switch must be visible in the journal");
    assert.match(xray, /\.\.\.settings, httpSharePort: httpPort/, "the picked port must reach the generated config");
  });
it("can auto-elevate at startup when elevateOnStart is enabled", () => {
    const settings = fs.readFileSync("src/core/Settings.ts", "utf8");
    assert.match(settings, /elevateOnStart\?: boolean/, "the setting must exist in the type");
    assert.match(settings, /elevateOnStart: false/, "the default must be off (no surprise UAC)");
    const main = fs.readFileSync("src/electron/main.ts", "utf8");
    assert.match(main, /settings0\.elevateOnStart/, "startup must consult the setting");
    assert.match(main, /relaunchElevatedAndQuit\(\)/, "auto-elevation must reuse the shared relaunch flow");
    const html = fs.readFileSync("src/ui/index.html", "utf8");
    assert.match(html, /settingElevateOnStart/, "settings UI must expose the toggle");
    assert.match(html, /ограничение Windows/, "the toggle must explain why it exists");
    const ui = fs.readFileSync("src/ui/app.js", "utf8");
    assert.match(ui, /settingElevateOnStart/, "the toggle must be loaded and saved");
  });
it("keeps fake-ip off by default and rolls it back once for migrated stores", () => {
    const settings = fs.readFileSync("src/core/Settings.ts", "utf8");
    assert.match(settings, /fakeIpEnabled: false/, "fake-ip must stay off by default");
    const store = fs.readFileSync("src/core/ProfileStore.ts", "utf8");
    assert.match(store, /fakeIpRollbackDone/, "the one-time rollback flag must exist");
    assert.match(store, /this\.data\.settings\.fakeIpEnabled = false/, "the rollback must disable fake-ip");
    assert.doesNotMatch(store, /fakeIpEnabled = true/, "the forced-on migration must be gone");
    assert.match(store, /this\.save\(\)/, "the rolled-back store must be persisted immediately");
  });
});
