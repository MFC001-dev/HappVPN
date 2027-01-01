import { XrayService, VpnState, LogEntry, TrafficStats } from "./XrayService.js";
import { Profile } from "../core/Models.js";
import { Settings } from "../core/Settings.js";
export { VpnState };
export type { LogEntry, TrafficStats };

/** One engine for both modes. Failed TUN never silently degrades app policies. */
export class VpnManager {
  private xray = new XrayService();
  private operations: Promise<unknown> = Promise.resolve();
  private activeMode: string | undefined;
  private serial<T>(action: () => Promise<T>): Promise<T> {
    const next = this.operations.then(action, action);
    this.operations = next.catch(() => {});
    return next;
  }
  engineName(_settings: Settings): "xray" { return "xray"; }
  activeEngineName(): "xray" { return "xray"; }
  isProxyFallback(): boolean { return false; } // legacy status field kept for UI compatibility
  getState(): VpnState { return this.xray.getState(); }
  getActiveProfile(): Profile | null { return this.xray.getActiveProfile(); }
  getActiveNodeTag(): string | null { return this.xray.getActiveNodeTag(); }
  getActiveNodeKey(): string | null { return this.xray.getActiveNodeKey(); }
  getTraffic(): TrafficStats { return this.xray.getTraffic(); }
  getSessionTotal(): {upload: number; download: number} { return this.xray.getSessionTotal(); }
  getLogs(limit = 200): LogEntry[] { return this.xray.getLogs(limit); }
  clearLogs(): void { this.xray.clearLogs(); }
  clearActiveSelection(): void { this.xray.clearActiveSelection(); }
  start(profile: Profile, settings: Settings, tag?: string, key?: string): Promise<void> {
    return this.serial(async () => {
      if (this.xray.getState() === VpnState.CONNECTED && this.activeMode !== (settings.tunnelMode || "system_proxy")) await this.xray.stop();
      await this.xray.start(profile, settings, tag, key);
      this.activeMode = settings.tunnelMode || "system_proxy";
    });
  }
  stop(disableProxy = true): Promise<void> { return this.serial(() => this.xray.stop(disableProxy)); }
}
