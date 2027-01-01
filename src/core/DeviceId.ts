/**
 * Common device identity reported to subscription panels.
 *
 * Two layers of identification are reported:
 *
 *  1. The "shared" install id (Settings.deviceId) — appended to the URL as
 *     `device_name` / `device_id` query parameters and mirrored in the legacy
 *     `X-Device-Id` / `X-Device-Name` headers. This is the convention older
 *     Marzban/V2Board/3x-ui panels use to count devices. The constant
 *     `configvpn-shared-device` is identical across all installs so all
 *     HappVPN builds look like one device.
 *
 *  2. The Remnawave/Happ/INCY HWID headers (`x-hwid`, `x-device-os`,
 *     `x-ver-os`, `x-device-model`, `x-device-locale`) plus the recognizable
 *     `Happ/<version>` User-Agent. Panels that enforce the newer device-limit
 *     scheme answer HTTP 200 with a single "App not supported" VLESS stub at
 *     `0.0.0.0:1` when these are missing, even though subscription-userinfo
 *     (traffic/expiry) loads normally.
 */
import { hwId, deviceOs, osVersion, deviceModel, deviceLocale, HAPP_APP_VERSION } from "./HwId.js";

export class DeviceId {
  /** Shared install id sent as device_name/device_id (older panels). */
  static readonly SHARED = "configvpn-shared-device";

  /**
   * User-Agent prefix. Real Happ Windows / Android clients use
   * "Happ/<semver>" (capital H). A lowercase "happ/1.0.x" UA is not
   * recognized by Remnawave response rules, which is why providers answered
   * the stub server instead of the real node list.
   */
  static readonly CLIENT = `Happ/${HAPP_APP_VERSION}`;
  static readonly QUERY_PARAMS = ["device_name", "device_id"];
  static readonly HEADER_NAMES = ["X-Device-Id", "X-Device-Name"];
  static readonly MAX_LENGTH = 64;

  static forRequest(settingsValue?: string | null): string {
    if (settingsValue === null || settingsValue === undefined) {
      return DeviceId.SHARED;
    }
    return DeviceId.sanitize(settingsValue);
  }

  static sanitize(value: string): string {
    let result = "";
    for (let i = 0; i < value.length; i++) {
      const code = value.charCodeAt(i);
      if (code < 0x20 || code === 0x7f) continue;
      result += value[i];
      if (result.length >= DeviceId.MAX_LENGTH) break;
    }
    return result.trim();
  }

  static isShared(id: string): boolean {
    const safe = DeviceId.sanitize(id);
    return safe.length === 0 || safe === DeviceId.SHARED;
  }

  static userAgent(id: string = DeviceId.SHARED): string {
    const safe = DeviceId.sanitize(id);
    const hwid = hwId();
    const os = deviceOs();
    // Happ Windows UA pattern: Happ/<ver>/Windows/<build>03 (per mihomyak captures).
    // Other platforms fall back to the plain Happ/<ver> form.
    const platformPart = os === "Windows" ? `/Windows/${osVersion().split(" ")[0]}` : `/${os}`;
    const marker = "03"; // daily marker is not checked strictly; keep constant for determinism.
    const base = `${DeviceId.CLIENT}${platformPart}${marker}`;
    // Keep the legacy " (device <id>)" suffix only for the shared id, so panels
    // that matched the old pattern still see one device.
    return safe.length === 0 ? base : `${base} (device ${safe})`;
  }

  static query(id: string = DeviceId.SHARED, params: string[] = DeviceId.QUERY_PARAMS): string {
    const safe = DeviceId.sanitize(id);
    if (!safe || params.length === 0) return "";
    const encoded = DeviceId.encode(safe);
    return params.map(p => `${p}=${encoded}`).join("&");
  }

  static applyToUrl(url: string, id: string = DeviceId.SHARED, params: string[] = DeviceId.QUERY_PARAMS): string {
    if (!url || !url.trim() || DeviceId.query(id, params).length === 0) {
      return url;
    }

    const hashIndex = url.indexOf("#");
    const head = hashIndex >= 0 ? url.substring(0, hashIndex) : url;
    const fragment = hashIndex >= 0 ? url.substring(hashIndex) : "";

    const questionIndex = head.indexOf("?");
    const base = questionIndex >= 0 ? head.substring(0, questionIndex) : head;
    const existing = questionIndex >= 0 ? head.substring(questionIndex + 1) : "";

    // Panels bake a per-user device_name/device_id into the link; keeping it
    // makes every client count as a separate device. Strip those params and
    // append the shared id instead (other query params are preserved).
    const drop = new Set(params.map(p => p.toLowerCase()));
    const kept = existing
      .split("&")
      .filter(piece => piece && !drop.has(piece.split("=")[0].trim().toLowerCase()));

    const safe = DeviceId.sanitize(id);
    const encoded = DeviceId.encode(safe);
    const extra = params.map(p => `${p}=${encoded}`).join("&");

    const query = [...kept, extra].join("&");
    return `${base}?${query}${fragment}`;
  }

  static headers(id: string = DeviceId.SHARED, names: string[] = DeviceId.HEADER_NAMES): Record<string, string> {
    const safe = DeviceId.sanitize(id);
    const result: Record<string, string> = {
      "User-Agent": DeviceId.userAgent(safe),
      "Accept": "*/*",
      "Accept-Language": deviceLocale(),
      // Remnawave / Happ / INCY HWID headers — these are what actually prevent
      // the "App not supported" 0.0.0.0:1 stub when device limit is enforced.
      "x-hwid": hwId(),
      "x-client": "Happ",
      "x-app-version": HAPP_APP_VERSION,
      "x-device-os": deviceOs(),
      "x-ver-os": osVersion(),
      "x-device-model": deviceModel(),
      "x-device-locale": deviceLocale(),
    };
    // Legacy X-Device-Id / X-Device-Name headers for older Marzban/V2Board panels.
    if (safe.length > 0) {
      for (const name of names) {
        result[name] = safe;
      }
    }
    return result;
  }

  private static encode(value: string): string {
    return encodeURIComponent(value).replace(/%20/g, "%20");
  }
}
