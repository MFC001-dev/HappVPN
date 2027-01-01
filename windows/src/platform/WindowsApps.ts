import { execFile } from "node:child_process";

/**
 * Windows application catalog for per-app (process) split-tunneling rules.
 *
 * Two sources are used by the "pick an app" UI:
 *  - running processes  — `tasklist /FO CSV /NH`
 *  - installed programs — uninstall registry keys via PowerShell
 *
 * Parsing is kept in pure functions so it can be unit-tested off-Windows.
 */

export interface AppEntry {
  /** Executable file name, e.g. `chrome.exe` — this is what Xray process rules match. */
  name: string;
  /** Human-readable program name when known, e.g. `Google Chrome`. */
  display?: string;
}

export interface AppsCatalog {
  /** False on non-Windows platforms (feature is Windows-only). */
  available: boolean;
  running: AppEntry[];
  installed: AppEntry[];
}

/** Splits one CSV line, honouring quotes and `""` escapes. */
function parseCsvLine(line: string): string[] {
  const out: string[] = [];
  let cur = "";
  let inQuotes = false;
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (inQuotes) {
      if (c === '"') {
        if (line[i + 1] === '"') {
          cur += '"';
          i++;
        } else {
          inQuotes = false;
        }
      } else {
        cur += c;
      }
    } else if (c === '"') {
      inQuotes = true;
    } else if (c === ",") {
      out.push(cur);
      cur = "";
    } else {
      cur += c;
    }
  }
  out.push(cur);
  return out;
}

/** Returns the bare `*.exe` file name, or null when the input is not an exe. */
export function normalizeExe(raw: string): string | null {
  const trimmed = raw.trim().replace(/^"|"$/g, "");
  if (!trimmed) return null;
  const base = trimmed.replace(/^.*[\\/]/, "");
  if (!/\.exe$/i.test(base)) return null;
  return base;
}

/** Parses `tasklist /FO CSV /NH` output into unique running .exe entries. */
export function parseTasklistCsv(csv: string): AppEntry[] {
  const seen = new Set<string>();
  const out: AppEntry[] = [];
  for (const line of csv.split(/\r?\n/)) {
    if (!line.trim()) continue;
    const cols = parseCsvLine(line);
    const exe = normalizeExe(cols[0] || "");
    if (!exe) continue;
    const key = exe.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    out.push({ name: exe });
  }
  out.sort((a, b) => a.name.localeCompare(b.name));
  return out;
}

/**
 * Extracts an .exe name from a registry `DisplayIcon` value such as
 * `"C:\\Program Files\\Foo\\foo.exe",0` → `foo.exe`. Returns null for
 * icons that do not point at an executable (`.ico`, `.dll`, empty, …).
 */
export function exeFromDisplayIcon(icon: string): string | null {
  if (!icon) return null;
  let v = icon.trim();
  // Strip the trailing icon index (`,0`) before unquoting.
  v = v.replace(/,\s*\d+$/, "");
  v = v.replace(/^"|"$/g, "");
  // Some entries pack several paths; the first one is the program.
  const first = v.split(",")[0];
  return normalizeExe(first);
}

/** Parses PowerShell `ConvertTo-Json` output of uninstall-registry rows. */
export function parseInstalledJson(json: string): AppEntry[] {
  const text = json.trim();
  if (!text) return [];
  let data: any;
  try {
    data = JSON.parse(text);
  } catch {
    return [];
  }
  const rows = Array.isArray(data) ? data : [data];
  const seen = new Set<string>();
  const out: AppEntry[] = [];
  for (const row of rows) {
    if (!row || typeof row !== "object") continue;
    const exe = exeFromDisplayIcon(String(row.DisplayIcon ?? ""));
    if (!exe) continue;
    const key = exe.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    const display = row.DisplayName ? String(row.DisplayName).trim() : "";
    out.push({ name: exe, display: display || undefined });
  }
  out.sort((a, b) => (a.display || a.name).localeCompare(b.display || b.name));
  return out;
}

function run(file: string, args: string[], timeoutMs: number): Promise<string> {
  return new Promise((resolve, reject) => {
    execFile(
      file,
      args,
      { timeout: timeoutMs, windowsHide: true, maxBuffer: 8 * 1024 * 1024, encoding: "utf8" },
      (err, stdout) => {
        if (err) reject(err);
        else resolve(stdout);
      }
    );
  });
}

const PS_UNINSTALL_SCRIPT = [
  "$p='HKLM:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*',",
  "'HKLM:\\Software\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*',",
  "'HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*';",
  "$d=Get-ItemProperty $p -ErrorAction SilentlyContinue | ",
  "Where-Object {$_.DisplayName -and $_.DisplayIcon} | ",
  "Select-Object DisplayName,DisplayIcon;",
  "if($d){ConvertTo-Json -InputObject @($d) -Compress}"
].join("");

async function listRunning(): Promise<AppEntry[]> {
  const out = await run("tasklist", ["/FO", "CSV", "/NH"], 10000);
  return parseTasklistCsv(out);
}

async function listInstalled(): Promise<AppEntry[]> {
  const out = await run(
    "powershell.exe",
    ["-NoProfile", "-NonInteractive", "-Command", PS_UNINSTALL_SCRIPT],
    20000
  );
  return parseInstalledJson(out);
}

/** Sample catalog used by the demo/dev server on non-Windows hosts. */
const DEMO_CATALOG: AppsCatalog = {
  available: true,
  running: [
    { name: "chrome.exe", display: "Google Chrome" },
    { name: "explorer.exe", display: "Проводник" },
    { name: "Code.exe", display: "Visual Studio Code" }
  ],
  installed: [
    { name: "chrome.exe", display: "Google Chrome" },
    { name: "Code.exe", display: "Visual Studio Code" },
    { name: "discord.exe", display: "Discord" },
    { name: "firefox.exe", display: "Mozilla Firefox" },
    { name: "spotify.exe", display: "Spotify" },
    { name: "steam.exe", display: "Steam" },
    { name: "telegram.exe", display: "Telegram Desktop" }
  ]
};

let cache: { at: number; data: AppsCatalog } | null = null;
const CACHE_TTL_MS = 5 * 60 * 1000;

/**
 * Returns the app catalog (running + installed), cached for 5 minutes.
 * On non-Windows hosts returns `available:false` — or the demo catalog
 * when the dev server runs with HAPPVPN_DEMO=1.
 */
export async function listApps(force: boolean = false): Promise<AppsCatalog> {
  if (!force && cache && Date.now() - cache.at < CACHE_TTL_MS) return cache.data;
  let data: AppsCatalog;
  if (process.platform !== "win32") {
    data =
      process.env.HAPPVPN_DEMO === "1"
        ? DEMO_CATALOG
        : { available: false, running: [], installed: [] };
  } else {
    const [running, installed] = await Promise.all([
      listRunning().catch(() => [] as AppEntry[]),
      listInstalled().catch(() => [] as AppEntry[])
    ]);
    data = { available: true, running, installed };
  }
  cache = { at: Date.now(), data };
  return data;
}
