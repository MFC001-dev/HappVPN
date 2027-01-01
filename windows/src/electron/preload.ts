import { contextBridge, ipcRenderer } from "electron";

contextBridge.exposeInMainWorld("happVpnNative", {
  platform: "win32",
  minimize: () => ipcRenderer.send("app:minimize"),
  close: () => ipcRenderer.send("app:close"),
  version: "1.0.43",
  // Opens a native .exe file dialog; resolves to the file name (e.g. "chrome.exe") or null.
  chooseExe: (): Promise<string | null> => ipcRenderer.invoke("apps:chooseExe"),
  // Relaunches the app with admin rights (UAC prompt) — required only for TUN.
  relaunchElevated: (): Promise<boolean> => ipcRenderer.invoke("app:relaunchElevated")
});
