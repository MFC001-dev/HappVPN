import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  parseTasklistCsv,
  parseInstalledJson,
  exeFromDisplayIcon,
  normalizeExe
} from "../src/platform/WindowsApps.js";

describe("normalizeExe", () => {
  it("keeps plain exe names", () => {
    assert.equal(normalizeExe("chrome.exe"), "chrome.exe");
    assert.equal(normalizeExe("  Code.exe  "), "Code.exe");
  });

  it("strips directory paths", () => {
    assert.equal(normalizeExe("C:\\Program Files\\Foo\\foo.exe"), "foo.exe");
    assert.equal(normalizeExe("/usr/bin/foo.exe"), "foo.exe");
  });

  it("rejects non-executables", () => {
    assert.equal(normalizeExe("System Idle Process"), null);
    assert.equal(normalizeExe("icon.ico"), null);
    assert.equal(normalizeExe(""), null);
  });
});

describe("parseTasklistCsv", () => {
  const sample = [
    '"chrome.exe","4321","Console","1","150,123 K"',
    '"System Idle Process","0","Console","0","8 K"',
    '"CHROME.EXE","9999","Console","1","99,999 K"',
    '"svchost.exe","900","Console","1","10,000 K"',
    "",
    '"explorer.exe","1000","Console","1","50,000 K"'
  ].join("\r\n");

  it("keeps only .exe image names, deduped case-insensitively", () => {
    const apps = parseTasklistCsv(sample);
    assert.deepEqual(
      apps.map((a) => a.name),
      ["chrome.exe", "explorer.exe", "svchost.exe"]
    );
  });

  it("returns empty for empty input", () => {
    assert.deepEqual(parseTasklistCsv(""), []);
  });
});

describe("exeFromDisplayIcon", () => {
  it("handles quoted path with icon index", () => {
    assert.equal(exeFromDisplayIcon('"C:\\Program Files\\Foo\\foo.exe",0'), "foo.exe");
  });

  it("handles unquoted path without index", () => {
    assert.equal(exeFromDisplayIcon("C:\\Tools\\bar.exe"), "bar.exe");
  });

  it("rejects icons that are not executables", () => {
    assert.equal(exeFromDisplayIcon("C:\\Apps\\logo.ico"), null);
    assert.equal(exeFromDisplayIcon(""), null);
    assert.equal(exeFromDisplayIcon("C:\\Windows\\System32\\shell32.dll,1"), null);
  });
});

describe("parseInstalledJson", () => {
  it("parses an array of registry rows", () => {
    const json = JSON.stringify([
      { DisplayName: "Google Chrome", DisplayIcon: '"C:\\Program Files\\Google\\Chrome\\chrome.exe",0' },
      { DisplayName: "Broken", DisplayIcon: "C:\\x\\logo.ico" },
      { DisplayName: "No Icon App" }
    ]);
    const apps = parseInstalledJson(json);
    assert.equal(apps.length, 1);
    assert.equal(apps[0].name, "chrome.exe");
    assert.equal(apps[0].display, "Google Chrome");
  });

  it("normalizes the single-object form PowerShell returns for one row", () => {
    const json = JSON.stringify({
      DisplayName: "Steam",
      DisplayIcon: "C:\\Program Files (x86)\\Steam\\steam.exe,0"
    });
    const apps = parseInstalledJson(json);
    assert.equal(apps.length, 1);
    assert.equal(apps[0].name, "steam.exe");
    assert.equal(apps[0].display, "Steam");
  });

  it("returns empty on invalid or blank JSON", () => {
    assert.deepEqual(parseInstalledJson(""), []);
    assert.deepEqual(parseInstalledJson("{oops"), []);
  });

  it("dedupes by exe name case-insensitively", () => {
    const json = JSON.stringify([
      { DisplayName: "A", DisplayIcon: "C:\\a\\Code.exe" },
      { DisplayName: "B", DisplayIcon: "C:\\b\\code.EXE" }
    ]);
    const apps = parseInstalledJson(json);
    assert.equal(apps.length, 1);
    assert.equal(apps[0].name, "Code.exe");
    assert.equal(apps[0].display, "A");
  });
});
