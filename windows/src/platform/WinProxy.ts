import { exec } from "node:child_process";
import * as os from "node:os";

export class WinProxy {
  static isWindows(): boolean {
    return os.platform() === "win32";
  }

  static enable(host: string = "127.0.0.1", port: number = 8888): Promise<void> {
    return new Promise((resolve) => {
      if (!WinProxy.isWindows()) {
        console.log(`[WinProxy] Non-Windows OS (${os.platform()}), skipping registry changes`);
        return resolve();
      }

      const proxyServer = `${host}:${port}`;
      const cmd = `reg add "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings" /v ProxyEnable /t REG_DWORD /d 1 /f && reg add "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings" /v ProxyServer /t REG_SZ /d "${proxyServer}" /f`;

      exec(cmd, (error, stdout, stderr) => {
        if (error) {
          console.warn("[WinProxy] Failed to set Windows proxy in registry:", error.message);
        } else {
          console.log(`[WinProxy] Windows system proxy enabled -> ${proxyServer}`);
        }
        resolve();
      });
    });
  }

  static disable(): Promise<void> {
    return new Promise((resolve) => {
      if (!WinProxy.isWindows()) {
        return resolve();
      }

      const cmd = `reg add "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings" /v ProxyEnable /t REG_DWORD /d 0 /f`;
      exec(cmd, (error) => {
        if (error) {
          console.warn("[WinProxy] Failed to disable Windows proxy:", error.message);
        } else {
          console.log("[WinProxy] Windows system proxy disabled");
        }
        resolve();
      });
    });
  }

  /** Reads the current per-user system proxy state from the registry. */
  static query(): Promise<{ enabled: boolean; server: string | null }> {
    return new Promise((resolve) => {
      if (!WinProxy.isWindows()) return resolve({ enabled: false, server: null });
      const key = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings";
      exec(`reg query "${key}" /v ProxyEnable && reg query "${key}" /v ProxyServer`, (error, stdout) => {
        const enabled = !error && /ProxyEnable\s+REG_DWORD\s+0x1/i.test(stdout || "");
        const server = (/ProxyServer\s+REG_SZ\s+(\S+)/i.exec(stdout || "") || [])[1] || null;
        resolve({ enabled, server });
      });
    });
  }

  /**
   * Kills a system proxy left behind by a crashed/killed session: it would
   * point every browser at a dead local port and take down all web traffic
   * ("VPN off, but the internet doesn't work"). Only touches OUR own
   * 127.0.0.1:<port> entries, never a third-party proxy configuration.
   */
  static async clearStaleProxy(port: number): Promise<void> {
    try {
      const { enabled, server } = await WinProxy.query();
      if (!enabled) return;
      if (!server || !server.split(";").some(s => s.trim() === `127.0.0.1:${port}`)) return;
      await WinProxy.disable();
      console.log(`[WinProxy] Cleared stale system proxy 127.0.0.1:${port} left from a previous session`);
    } catch {
      // Best-effort cleanup; never block startup on it.
    }
  }
}
