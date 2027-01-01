import * as os from "node:os";

/**
 * HWID used in Remnawave / Happ / INCY subscription requests.
 *
 * Panels that enforce per-device limits recognize an install by the value of the
 * `x-hwid` header. A random per-install value made every client burn a device
 * slot ("device limit reached"), so the HWID is a build-time constant shared by
 * every install: all clients present as a single device, exactly like the
 * legacy `device_name`/`device_id` handling in DeviceId. Format: 32 lowercase
 * hex chars (matches what Happ, v2RayTun and CipherWay send; also accepted
 * by INCY).
 */

/** The one shared HWID for every install of this app (32 lowercase hex chars). */
export const SHARED_HWID = "c0ffee00000000000000000000c0ffee";

export function hwId(): string {
  return SHARED_HWID;
}

/** Operating system family, as Happ/INCY panels expect it. */
export function deviceOs(): string {
  const platform = os.platform();
  switch (platform) {
    case "win32": return "Windows";
    case "darwin": return "macOS";
    case "linux": return "Linux";
    case "android": return "Android";
    default: return "Windows";
  }
}

/** OS version string. On Windows: "10.0" / "11" depending on release. */
export function osVersion(): string {
  const release = os.release() || "";
  if (os.platform() === "win32") {
    // Windows 11 reports 10.0.22xxx+; Windows 10 is 10.0.1xxxx. Map to the
    // coarse "10" / "11" label Happ and other clients use.
    const majorMinor = release.split(".").slice(0, 2).join(".");
    const build = parseInt((release.split(".")[2] || "0"), 10);
    if (build >= 22000) return `11 (${majorMinor})`;
    return `10 (${majorMinor})`;
  }
  return release || "10";
}

/** Device model string. On desktop Happ/INCY send a coarse identifier. */
export function deviceModel(): string {
  if (os.platform() === "win32") return `Windows x86_64`;
  if (os.platform() === "darwin") return `Mac x86_64`;
  if (os.arch() === "arm64") return `Linux aarch64`;
  return `Linux x86_64`;
}

/** Locale tag for x-device-locale (best effort, ru-RU default matches the UI). */
export function deviceLocale(): string {
  return (process.env.LANG || process.env.LC_ALL || "ru-RU").split(".")[0].replace("_", "-");
}

export const HAPP_APP_VERSION = "3.13.0";
