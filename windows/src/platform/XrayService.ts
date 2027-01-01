import { dataDirectory } from "../core/DataPaths.js";
import { spawn, execFile, exec, ChildProcess } from "node:child_process";
import * as net from "node:net";
import * as http from "node:http";
import * as fs from "node:fs";
import * as os from "node:os";
import * as path from "node:path";
import { promisify } from "node:util";
import { ConfigBuilder } from "../core/ConfigBuilder.js";
import { Profile, getNodeTag } from "../core/Models.js";
import { nodeIdentityKey, resolveSelectedNode } from "../core/NodeGroup.js";
import { Settings, DEFAULT_SETTINGS } from "../core/Settings.js";
import { WinProxy } from "./WinProxy.js";
import { matchingWindowsXrayPids } from "./WindowsProcessProbe.js";

const execFileAsync = promisify(execFile);

export enum VpnState {
  DISCONNECTED = "DISCONNECTED",
  STARTING = "STARTING",
  CONNECTED = "CONNECTED",
  STOPPING = "STOPPING"
}

export interface LogEntry {
  id: number;
  time: string;
  level: "info" | "warning" | "error" | "trace" | "debug";
  message: string;
}

export interface TrafficStats {
  up: number;
  down: number;
}

interface XrayCounters {
  up: number;
  down: number;
}

/** Xray-core process manager with real counters from Xray's StatsService. */
export class XrayService {
  private stoppingPromise: Promise<void> | null = null;
  private proxyOwned = false;
  private helperUsed = false;
  private state: VpnState = VpnState.DISCONNECTED;
  private process: ChildProcess | null = null;
  private logs: LogEntry[] = [];
  private logCounter = 0;
  private trafficStats: TrafficStats = { up: 0, down: 0 };
  private sessionTotal = { upload: 0, download: 0 };
  private activeProfile: Profile | null = null;
  private activeNodeTag: string | null = null;
  private activeNodeKey: string | null = null;
  private statsInterval: NodeJS.Timeout | null = null;
  private configDir: string;
  private executablePath = "";
  private apiPort = ConfigBuilder.XRAY_API_PORT;
  private firstCounters: XrayCounters | null = null;
  private previousCounters: XrayCounters | null = null;
  private previousSampleAt = 0;
  private statsUnavailableLogged = false;

  constructor() {
    this.configDir = path.join(dataDirectory(), "core");
    fs.mkdirSync(this.configDir, { recursive: true });
  }

  getState(): VpnState { return this.state; }
  getActiveProfile(): Profile | null { return this.activeProfile; }
  getActiveNodeTag(): string | null { return this.activeNodeTag; }
  getActiveNodeKey(): string | null { return this.activeNodeKey; }
  clearActiveSelection(): void {
    this.activeProfile = null;
    this.activeNodeTag = null;
    this.activeNodeKey = null;
  }
  getTraffic(): TrafficStats { return this.trafficStats; }
  getSessionTotal(): { upload: number; download: number } { return this.sessionTotal; }
  getLogs(limit: number = 200): LogEntry[] { return this.logs.slice(-limit); }
  clearLogs(): void { this.logs = []; }

  private setState(state: VpnState): void { this.state = state; }

  /** Manager-level notice rendered into this engine's journal view. */
  logNotice(message: string): void {
    this.addLog(message, "warning");
  }

  private addLog(message: string, level: LogEntry["level"] = "info"): void {
    this.logs.push({
      id: ++this.logCounter,
      time: new Date().toLocaleTimeString(),
      level,
      message: message.trim()
    });
    if (this.logs.length > 1000) this.logs.shift();
  }

  findExecutable(): string {
    const isWindows = os.platform() === "win32";
    const name = isWindows ? "xray.exe" : "xray";
    const resourcesPath = (process as NodeJS.Process & { resourcesPath?: string }).resourcesPath;
    const candidates = [
      path.join(process.cwd(), "bin", name),
      path.join(process.cwd(), "windows", "bin", name),
      ...(resourcesPath ? [path.join(resourcesPath, "bin", name), path.join(resourcesPath, "app", "bin", name)] : []),
      path.join(path.dirname(process.execPath), "bin", name),
      path.join(path.dirname(process.execPath), name),
      path.join(this.configDir, "bin", name),
      name
    ];
    for (const candidate of candidates) {
      if (candidate === name || fs.existsSync(candidate)) return candidate;
    }
    return name;
  }

  async start(profile: Profile, settings: Settings, selectedNodeTag?: string, selectedNodeKey?: string): Promise<void> {
    if (this.state === VpnState.CONNECTED) return;
    if (this.state !== VpnState.DISCONNECTED) throw new Error("Дождитесь завершения текущего запуска/остановки Xray.");
    if (!profile.nodes?.length) throw new Error("В профиле нет серверов для подключения");

    this.setState(VpnState.STARTING);
    this.activeProfile = profile;
    const resolved = resolveSelectedNode(profile.nodes, selectedNodeTag, selectedNodeKey) || profile.nodes[0];
    this.activeNodeTag = getNodeTag(resolved);
    this.activeNodeKey = nodeIdentityKey(resolved);
    this.resetStatistics();

    try {
      settings = {...DEFAULT_SETTINGS, ...settings};
      const tun = settings.tunnelMode === "tun";
      this.executablePath = path.resolve(this.findExecutable());
      if (tun) await this.ensureElevated();
      await this.killOrphanCores();
      const wantedPort = Number(settings.httpSharePort) || 8888;
      const reserved = new Set<number>();
      if (tun && settings.httpShareEnabled) reserved.add(wantedPort);
      if (settings.socksShareEnabled) reserved.add(Number(settings.socksSharePort) || 1080);
      const httpPort = tun ? wantedPort : await this.findFreePort(wantedPort, reserved);
      if (!tun) reserved.add(httpPort);
      if (httpPort !== wantedPort) this.addLog(`Порт ${wantedPort} занят другим приложением — системный прокси на ${httpPort}.`, "warning");
      const apiPort = await this.findFreePort(Number(settings.xrayApiPort) || ConfigBuilder.XRAY_API_PORT, reserved);
      reserved.add(apiPort);
      const healthPort = tun ? await this.findFreePort(ConfigBuilder.HEALTH_PORT, reserved) : httpPort;
      reserved.add(healthPort);
      const socksPort = !tun && !settings.socksShareEnabled
        ? await this.findFreePort(Number(settings.socksSharePort) || 1080, reserved) : settings.socksSharePort;
      const config = ConfigBuilder.buildConfigJson(profile, { ...settings, httpSharePort: httpPort, socksSharePort: socksPort, xrayApiPort: apiPort },
        this.activeNodeTag, this.activeNodeKey, {healthPort});
      const configPath = path.resolve(this.configDir, "xray-running-config.json");
      fs.writeFileSync(configPath, JSON.stringify(config, null, 2), {encoding: "utf8", mode: 0o600});
      this.apiPort = apiPort;
      const assetDirectory = path.dirname(this.executablePath);
      const env = { ...process.env, XRAY_LOCATION_ASSET: assetDirectory };
      this.addLog(`Xray-only 26.11.9 / IPv4-only: ${tun ? "нативный TUN/Wintun" : "системный прокси"}. Конфигурация: ${configPath}`, "info");
      if (tun) this.addLog("Xray управляет собственным стеком TUN. Старые настройки stack/NAT сохранены в профиле; MTU ограничен 1280–1500.", "info");
      // The real pinned core validates before any interface or system proxy is changed.
      await execFileAsync(this.executablePath, ["run", "-test", "-c", configPath], {windowsHide: true, timeout: 15000, env});
      const helper = path.join(assetDirectory, "xray-host.exe");
      this.helperUsed = process.platform === "win32";
      if (this.helperUsed && !fs.existsSync(helper)) throw new Error("Отсутствует служебный xray-host.exe; установка неполная.");
      const child = spawn(this.helperUsed ? helper : this.executablePath,
        this.helperUsed ? ["run", this.executablePath, configPath] : ["run", "-c", configPath], {
        windowsHide: true, stdio: ["pipe", "pipe", "pipe"], env
      });
      this.process = child;
      child.stdin?.on("error", () => {});
      this.attachProcessLogging(child);
      // API is started only after inbound Start() has completed (including TUN).
      await this.waitForStartup(child, apiPort, tun ? "Xray API после запуска TUN" : "Xray API", tun ? 60000 : 15000);
      await this.waitForStartup(child, healthPort, "локальный HTTP-порт прокси");
      if (!tun) {
        await WinProxy.enable("127.0.0.1", httpPort);
        this.proxyOwned = true;
      }
      await this.verifyTraffic(healthPort);
      if (child.exitCode !== null || this.process !== child) throw new Error("Xray завершился во время проверки связи");
      this.setState(VpnState.CONNECTED);
      this.addLog(tun ? "VPN подключен: Xray TUN. Проверка локального proxy-outbound успешна; она не заменяет проверку маршрутов приложений." : "VPN подключен через Xray-core.", "info");
      this.startStatsPolling();
    } catch (error: any) {
      const details = `${error.message || error} ${error.stderr || ""}`.trim();
      this.addLog(`Ошибка запуска Xray-core: ${details}`, "error");
      await this.stop(true);
      throw new Error(details);
    }
  }

  private async ensureElevated(): Promise<void> {
    if (process.platform !== "win32") return;
    const script = "[Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)";
    const {stdout} = await execFileAsync("powershell.exe", ["-NoProfile", "-NonInteractive", "-Command", script], {timeout: 8000, windowsHide: true});
    if (stdout.trim().toLowerCase() !== "true") throw new Error("Для TUN нужны права администратора. Нажмите «Запустить с правами администратора» в этом сообщении; профиль и настройки сохранятся.");
  }

  private attachProcessLogging(child: ChildProcess): void {
    child.stdout?.on("data", (data: Buffer) => this.appendCoreOutput(data.toString("utf8"), "info"));
    child.stderr?.on("data", (data: Buffer) => this.appendCoreOutput(data.toString("utf8"), "warning"));
    child.on("error", (error: Error) => {
      this.addLog(`Ошибка процесса Xray-core: ${error.message}`, "error");
    });
    child.on("exit", (code, signal) => {
      if (this.process !== child) return;
      const wasConnected = this.state === VpnState.CONNECTED;
      if (this.state !== VpnState.STOPPING && this.state !== VpnState.DISCONNECTED) {
        this.addLog(`Процесс Xray-core завершился (code: ${code}, signal: ${signal})`, "error");
      }
      if (wasConnected) void this.stop().catch(e => this.addLog(`Остановка: ${e.message}`, "error"));
    });
  }

  private appendCoreOutput(text: string, fallbackLevel: LogEntry["level"]): void {
    try {
      const file = path.join(this.configDir, "xray-diagnostic.log");
      if (fs.existsSync(file) && fs.statSync(file).size > 5*1024*1024) fs.renameSync(file, file+".1");
      fs.appendFileSync(file, text);
    } catch { /* Console remains available if diagnostic storage is read-only. */ }
    for (const raw of text.split(/\r?\n/)) {
      const line = raw.replace(/\x1b\[[0-9;]*m/g, "").trim();
      if (!line) continue;
      const lower = line.toLowerCase();
      const level: LogEntry["level"] = lower.includes("error") || lower.includes("failed") || lower.includes("fatal")
        ? "error"
        : fallbackLevel;
      this.addLog(line, level);
    }
  }

  /** First free TCP port at `start`, scanning up to 20 higher ones. */
  private async findFreePort(start: number, reserved = new Set<number>()): Promise<number> {
    if (!Number.isInteger(start) || start < 1 || start > 65535) throw new Error("Некорректный локальный порт: " + start);
    for (let port = start; port <= Math.min(start + 50, 65535); port++) {
      if (reserved.has(port)) continue;
      const free = await new Promise<boolean>(resolve => {
        const probe = net.createServer();
        probe.once("error", () => resolve(false));
        probe.listen(port, "127.0.0.1", () => probe.close(() => resolve(true)));
      });
      if (free) return port;
    }
    throw new Error(`Нет свободного локального порта начиная с ${start}`);
  }

  /** Never terminate another instance behind its back: forced kills bypass TUN Close(). */
  private async killOrphanCores(): Promise<void> {
    if (process.platform !== "win32") return;
    const pids = await matchingWindowsXrayPids(this.executablePath);
    if (pids.length) throw new Error("Xray из этой установки уже запущен. Отключите предыдущий сеанс/экземпляр клиента; принудительная остановка могла бы оставить маршруты и DNS.");
  }

  /**
   * Waits until the core's local listener actually accepts connections (the
   * old 650 ms process-alive guess reported CONNECTED even when the port never
   * came up — e.g. it was taken by another program).
   */
  private async waitForStartup(child: ChildProcess, port: number, what: string, timeoutMs = 15000): Promise<void> {
    await new Promise<void>((resolve, reject) => {
      let settled = false;
      const fail = (error: Error) => {
        if (settled) return;
        settled = true;
        clearInterval(timer);
        clearTimeout(deadline);
        child.off("exit", onExit);
        reject(error);
      };
      const succeed = () => {
        if (settled) return;
        settled = true;
        clearInterval(timer);
        clearTimeout(deadline);
        child.off("exit", onExit);
        resolve();
      };
      const tryPort = () => {
        if (settled) return;
        const probe = net.connect({ host: "127.0.0.1", port }, () => {
          probe.destroy();
          succeed();
        });
        probe.on("error", () => probe.destroy());
      };
      const timer = setInterval(tryPort, 250);
      const deadline = setTimeout(() => {
        if (settled) return;
        child.off("exit", onExit);
        const tail = this.logs.slice(-3).map(l => l.message).join(" | ");
        fail(new Error(
          `не удалось дождаться ${what} (${port}) за ${timeoutMs / 1000} с. Последние строки ядра: ${tail || "(ядро ничего не вывело)"}`
        ));
      }, timeoutMs);
      const onExit = (code: number | null) => fail(new Error(`ядро завершилось при запуске (code: ${code ?? "unknown"})`));
      child.once("exit", onExit);
      tryPort();
    });
  }

  /** Fetches a 204 probe through OUR local proxy; throws with plain advice. */
  private async verifyTraffic(proxyPort: number): Promise<void> {
    if (process.env.HAPPVPN_SKIP_TRAFFIC_CHECK === "1") return;
    for (let attempt = 1; attempt <= 3; attempt += 1) {
      const ok = await new Promise<boolean>((resolve) => {
        const req = http.request(
          {
            host: "127.0.0.1",
            port: proxyPort,
            // Absolute-form request URI: this is a request THROUGH an HTTP proxy.
            path: "http://www.gstatic.com/generate_204",
            method: "GET",
            timeout: 6000,
            headers: { Host: "www.gstatic.com", Connection: "close" }
          },
          (res) => {
            res.resume();
            resolve(res.statusCode === 204 || res.statusCode === 200);
          }
        );
        req.on("timeout", () => { req.destroy(); resolve(false); });
        req.on("error", () => resolve(false));
        req.end();
      });
      if (ok) {
        this.addLog(`Проверка трафика через туннель: ок (попытка ${attempt}).`, "info");
        return;
      }
      await new Promise(r => setTimeout(r, 800));
    }
    throw new Error(
      "Подключение установлено, но трафик не проходит через сервер. " +
      "Проверьте эту подписку/узел в другом клиенте или выберите другой сервер."
    );
  }

  private startStatsPolling(): void {
    if (this.statsInterval) clearInterval(this.statsInterval);
    void this.pollStatistics();
    this.statsInterval = setInterval(() => void this.pollStatistics(), 1000);
  }

  private async pollStatistics(): Promise<void> {
    if (this.state !== VpnState.CONNECTED) return;
    try {
      const counters = await this.readXrayCounters();
      const now = Date.now();
      if (!this.firstCounters) {
        this.firstCounters = counters;
        this.previousCounters = counters;
        this.previousSampleAt = now;
        return;
      }

      const previous = this.previousCounters || counters;
      const elapsedSeconds = Math.max((now - this.previousSampleAt) / 1000, 0.001);
      const upDelta = Math.max(0, counters.up - previous.up);
      const downDelta = Math.max(0, counters.down - previous.down);
      this.trafficStats = {
        up: Math.round(upDelta / elapsedSeconds),
        down: Math.round(downDelta / elapsedSeconds)
      };
      this.sessionTotal = {
        upload: Math.max(0, counters.up - this.firstCounters.up),
        download: Math.max(0, counters.down - this.firstCounters.down)
      };
      this.previousCounters = counters;
      this.previousSampleAt = now;
      this.statsUnavailableLogged = false;
    } catch (error: any) {
      this.trafficStats = { up: 0, down: 0 };
      if (!this.statsUnavailableLogged) {
        this.addLog(`Статистика Xray-core пока недоступна: ${error.message}`, "warning");
        this.statsUnavailableLogged = true;
      }
    }
  }

  private async readXrayCounters(): Promise<XrayCounters> {
    const { stdout } = await execFileAsync(
      this.executablePath,
      ["api", "statsquery", `--server=127.0.0.1:${this.apiPort}`, "-pattern", "inbound>>>"],
      { windowsHide: true, timeout: 2500, maxBuffer: 1024 * 1024 }
    );
    let payload: any;
    try {
      payload = JSON.parse(stdout);
    } catch {
      throw new Error("StatsService вернул некорректный ответ");
    }
    const stats = Array.isArray(payload?.stat) ? payload.stat : [];
    const wanted = new Set([ConfigBuilder.TUN_TAG, ConfigBuilder.HTTP_INBOUND_TAG, ConfigBuilder.SOCKS_INBOUND_TAG]);
    let up = 0;
    let down = 0;
    for (const stat of stats) {
      const name = String(stat?.name || "");
      const value = Number(stat?.value || 0);
      if (!Number.isFinite(value)) continue;
      for (const tag of wanted) {
        if (name === `inbound>>>${tag}>>>traffic>>>uplink`) up += value;
        if (name === `inbound>>>${tag}>>>traffic>>>downlink`) down += value;
      }
    }
    return { up, down };
  }

  async stop(disableProxy: boolean = true): Promise<void> {
    if (this.stoppingPromise) return this.stoppingPromise;
    if (this.state === VpnState.DISCONNECTED) return;
    this.setState(VpnState.STOPPING);
    if (this.statsInterval) clearInterval(this.statsInterval);
    this.statsInterval = null;
    this.stoppingPromise = (async () => {
      if (disableProxy && this.proxyOwned) await WinProxy.disable();
      this.proxyOwned = false;
      const child = this.process;
      if (child && child.exitCode === null && child.signalCode === null && child.pid) {
        await new Promise<void>((resolve, reject) => {
          const deadline = setTimeout(() => {
            child.off("exit", onExit);
            reject(new Error("Xray не подтвердил остановку. Маршруты/DNS не считаются восстановленными; проверьте журнал."));
          }, 14000);
          const onExit = (code: number | null) => {
            clearTimeout(deadline);
            if (code === 3) this.addLog("Xray остановлен принудительно служебным процессом: проверьте маршруты и DNS.", "error");
            resolve();
          };
          child.once("exit", onExit);
          if (this.helperUsed) child.stdin?.end("stop\n");
          else child.kill("SIGTERM");
        });
      }
      this.process = null;
      this.resetStatistics();
      this.setState(VpnState.DISCONNECTED);
      this.addLog("VPN отключен. Xray завершил работу.", "info");
    })();
    try { await this.stoppingPromise; } finally { this.stoppingPromise = null; }
  }

  private resetStatistics(): void {
    this.trafficStats = { up: 0, down: 0 };
    this.sessionTotal = { upload: 0, download: 0 };
    this.firstCounters = null;
    this.previousCounters = null;
    this.previousSampleAt = 0;
    this.statsUnavailableLogged = false;
  }
}
