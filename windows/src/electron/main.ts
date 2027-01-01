import * as fs from "node:fs";
import { prepareDataDirectory } from "../core/DataPaths.js";
import { app, BrowserWindow, Tray, Menu, ipcMain, dialog } from "electron";
import { spawn, exec } from "node:child_process";
import * as path from "node:path";
import { fileURLToPath } from "node:url";
import { createAppServer } from "../server/appServer.js";
import { ProfileStore } from "../core/ProfileStore.js";
import { WinProxy } from "../platform/WinProxy.js";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

let mainWindow: BrowserWindow | null = null;
let tray: Tray | null = null;
let serverInstance: any = null;

/**
 * Profiles live next to the client itself (`<install>\data`) whenever that
 * folder is writable — portable style, easy to find and back up. When the
 * install directory is read-only (Program Files without admin) the store
 * falls back to %APPDATA%\HappVPN\data. Whichever home is chosen, the other
 * location's store.json migrates in on first run (copy; the original file is
 * never touched).
 */
function resolveDataDirectory(): string {
  const root = app.isPackaged ? path.dirname(process.execPath) : process.cwd();
  const appDataRoot = process.env.APPDATA ? path.join(process.env.APPDATA, "HappVPN") : null;
  const candidates: Array<{ dir: string; legacy?: string }> = [
    { dir: path.join(root, "data"), legacy: appDataRoot ? path.join(appDataRoot, "data") : undefined }
  ];
  if (appDataRoot) {
    candidates.push({ dir: path.join(appDataRoot, "data"), legacy: path.join(root, "data") });
  }
  let lastError: unknown = new Error("нет доступной папки данных");
  for (const candidate of candidates) {
    try {
      prepareDataDirectory(candidate.dir, candidate.legacy);
      return candidate.dir;
    } catch (error) {
      lastError = error;
    }
  }
  throw lastError;
}

app.setName("HappVPN");
let startupError = "";
try {
  const data = resolveDataDirectory();
  process.env.HAPPVPN_DATA_DIR = data;
  for (const name of ["electron", "cache", "logs", "crashes"]) fs.mkdirSync(path.join(data, name), { recursive: true });
  app.setPath("userData", path.join(data, "electron"));
  app.setPath("sessionData", path.join(data, "cache"));
  app.setPath("crashDumps", path.join(data, "crashes"));
  app.setAppLogsPath(path.join(data, "logs"));
} catch (error) {
  startupError = "Не удалось открыть папку данных рядом с HappVPN. Выберите доступную для записи папку установки. " + String(error);
}

const gotTheLock = app.requestSingleInstanceLock();
if (!gotTheLock) {
  app.quit();
} else {
  app.on("second-instance", () => {
    if (mainWindow) {
      if (mainWindow.isMinimized()) mainWindow.restore();
      mainWindow.show();
      mainWindow.focus();
    }
  });

  app.whenReady().then(async () => {
    if (startupError) {
      const window = new BrowserWindow({ width: 680, height: 280, title: "HappVPN", autoHideMenuBar: true });
      const safe = startupError.replace(/[&<>"']/g, c => ({"&":"&amp;", "<":"&lt;", ">":"&gt;", '"':"&quot;", "'":"&#39;"}[c]!));
      await window.loadURL("data:text/html;charset=utf-8," + encodeURIComponent(`<title>HappVPN</title><body style="background:#141126;color:#fff;font:16px system-ui;padding:24px"><h2>HappVPN</h2><p>${safe}</p></body>`));
      window.on("closed", () => app.quit());
      return;
    }
    const PORT = 38472;
    serverInstance = createAppServer(PORT);
    serverInstance.server.listen(PORT, "127.0.0.1", () => {
      console.log(`HappVPN Desktop backend running on 127.0.0.1:${PORT}`);
    });

    // elevateOnStart: when enabled, every launch with TUN mode selected asks
    // for admin right away (one UAC prompt) instead of failing later on the
    // first TUN connect. The user opts in via the settings checkbox.
    try {
      const settings0 = serverInstance.store.getSettings();
      if (process.platform === "win32" && settings0.elevateOnStart) {
        exec("net session", { timeout: 5000, windowsHide: true }, (err: Error | null) => {
          if (err) {
            console.log("elevateOnStart: relaunching elevated");
            relaunchElevatedAndQuit();
          }
        });
      }
    } catch { /* settings not ready — skip */ }

    createWindow(PORT);
    createTray();

    app.on("activate", () => {
      if (BrowserWindow.getAllWindows().length === 0) createWindow(PORT);
    });
  });

  app.on("window-all-closed", () => {
    // Keep running in Windows system tray unless explicitly exited
  });

  let quitCleanupStarted = false;
  let quitCleanupDone = false;
  app.on("before-quit", (event) => {
    if (quitCleanupDone) return;
    event.preventDefault();
    if (quitCleanupStarted) return;
    quitCleanupStarted = true;
    void (async () => {
      try {
        await serverInstance?.vpnService?.stop(); await WinProxy.disable();
        quitCleanupDone = true; (app as any).isQuitting = true; app.quit();
      } catch (error: any) {
        quitCleanupStarted = false; (app as any).isQuitting = false;
        dialog.showErrorBox("Xray ещё не остановлен", error.message || String(error));
      }
    })();
  });
}

// TUN needs elevation (wintun adapter creation). The app itself runs without
// admin since 1.0.20; this relaunches it elevated (UAC prompt) on demand.
function relaunchElevatedAndQuit(): boolean {
  if (process.platform !== "win32") return false;
  const exe = process.execPath;
  const script = `Start-Process -FilePath "${exe.replace(/"/g, "")}" -Verb RunAs`;
  try {
    const child = spawn("powershell.exe", ["-NoProfile", "-NonInteractive", "-Command", script], {
      detached: true,
      stdio: "ignore",
      windowsHide: true
    });
    child.unref();
    setTimeout(() => {
      (app as any).isQuitting = true;
      app.quit();
    }, 400);
    return true;
  } catch (error) {
    dialog.showErrorBox("HappVPN", "Не удалось перезапустить с правами администратора: " + String(error));
    return false;
  }
}

ipcMain.handle("app:relaunchElevated", async () => relaunchElevatedAndQuit());

// Native .exe picker for per-app split-tunneling rules; returns the file name only.
ipcMain.handle("apps:chooseExe", async () => {
  const options = {
    title: "Выберите исполняемый файл приложения",
    filters: [{ name: "Исполняемые файлы", extensions: ["exe"] }],
    properties: ["openFile" as const]
  };
  const result = mainWindow
    ? await dialog.showOpenDialog(mainWindow, options)
    : await dialog.showOpenDialog(options);
  if (result.canceled || !result.filePaths[0]) return null;
  return path.basename(result.filePaths[0]);
});

function createWindow(port: number) {
  mainWindow = new BrowserWindow({
    width: 960,
    height: 740,
    minWidth: 780,
    minHeight: 600,
    backgroundColor: "#0A0918",
    autoHideMenuBar: true,
    title: "HappVPN",
    icon: path.join(__dirname, "../ui/assets/icon.png"),
    webPreferences: {
      nodeIntegration: false,
      contextIsolation: true,
      preload: path.join(__dirname, "preload.js")
    }
  });

  mainWindow.loadURL(`http://127.0.0.1:${port}`);

  mainWindow.on("close", (event: any) => {
    // Hide to tray on close
    if (!(app as any).isQuitting) {
      event.preventDefault();
      mainWindow?.hide();
    }
  });
}

function createTray() {
  const iconPath = path.join(__dirname, "../ui/assets/icon.png");
  // If icon does not exist, tray can initialize when assets are placed
  try {
    tray = new Tray(iconPath);
    const contextMenu = Menu.buildFromTemplate([
      {
        label: "HappVPN",
        enabled: false
      },
      { type: "separator" },
      {
        label: "Показать главное окно",
        click: () => {
          mainWindow?.show();
          mainWindow?.focus();
        }
      },
      {
        label: "Отключить / Подключить",
        click: async () => {
          if (!serverInstance) return;
          const state = serverInstance.vpnService.getState();
          if (state === "CONNECTED") {
            await serverInstance.vpnService.stop();
          } else {
            const profile = serverInstance.store.selected();
            const settings = serverInstance.store.getSettings();
            if (profile) await serverInstance.vpnService.start(profile, settings);
          }
        }
      },
      { type: "separator" },
      {
        label: "Выход",
        click: () => {
          (app as any).isQuitting = true;
          app.quit();
        }
      }
    ]);

    tray.setToolTip("HappVPN");
    tray.setContextMenu(contextMenu);
    tray.on("double-click", () => {
      mainWindow?.show();
      mainWindow?.focus();
    });
  } catch {}
}
