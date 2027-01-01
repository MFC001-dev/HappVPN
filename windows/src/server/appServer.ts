import express from "express";
import http from "node:http";
import { WebSocketServer, WebSocket } from "ws";
import * as path from "node:path";
import * as fs from "node:fs";
import { fileURLToPath } from "node:url";
import { ProfileStore } from "../core/ProfileStore.js";
import { VpnManager, VpnState } from "../platform/VpnManager.js";
import { SubscriptionParser } from "../core/SubscriptionParser.js";
import { DeviceId } from "../core/DeviceId.js";
import { ShareLinkEncoder } from "../core/ShareLinkEncoder.js";
import { ShareLinkParser } from "../core/ShareLinkParser.js";
import { ProfileAdapter } from "../core/ProfileAdapter.js";
import { NodeSort } from "../core/NodeSort.js";
import { NodeSortOrder } from "../core/Settings.js";
import { Node, ProfileType, Protocol, getNodeTag, nodeRemovalKey } from "../core/Models.js";
import { delayOfFromRecord, nodeIdentityKey, resolveSelectedNode } from "../core/NodeGroup.js";
import { listApps } from "../platform/WindowsApps.js";
import { WinProxy } from "../platform/WinProxy.js";
import * as net from "node:net";

const SUB_FETCH_TIMEOUT_MS = 20000;
const SUB_FETCH_ATTEMPTS = 2;

function isTimeoutError(e: unknown): boolean {
  const anyErr = e as { name?: string; message?: string };
  return anyErr?.name === "TimeoutError" || anyErr?.name === "AbortError" ||
    /aborted due to timeout|The operation was aborted/i.test(String(anyErr?.message || ""));
}

// Panels behind CDN or a throttled/filtered link often exceed a short fetch
// timeout; retry once with a generous limit and translate a dead timeout into
// a self-explanatory message (a raw DOMException text is not actionable).
async function fetchSubscription(url: string, headers: Record<string, string>): Promise<Response> {
  let lastError: unknown = new Error("подписка не запрашивалась");
  for (let attempt = 1; attempt <= SUB_FETCH_ATTEMPTS; attempt += 1) {
    try {
      return await fetch(url, { headers, signal: AbortSignal.timeout(SUB_FETCH_TIMEOUT_MS) });
    } catch (e) {
      lastError = e;
    }
  }
  if (isTimeoutError(lastError)) {
    throw new Error(
      `Панель подписки не отвечает (таймаут ${SUB_FETCH_TIMEOUT_MS / 1000} с, попыток: ${SUB_FETCH_ATTEMPTS}). ` +
      "Проверьте, открывается ли ссылка подписки в браузере на этом компьютере, и повторите."
    );
  }
  // Node wraps every network failure into TypeError "fetch failed"; the
  // actionable part (ENOTFOUND / ECONNREFUSED / CERT_*) sits in `cause`.
  const cause = (lastError as { cause?: { code?: string } })?.cause;
  if (cause?.code) {
    throw new Error(`Панель подписки недоступна (${String(cause.code)}). Проверьте адрес панели и подключение к интернету.`);
  }
  throw lastError;
}

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

export function createAppServer(port: number = 3000) {
  const app = express();
  const server = http.createServer(app);
  const wss = new WebSocketServer({ server, path: "/ws/live" });

  const store = new ProfileStore();
  const vpnService = new VpnManager();

  // A crashed/killed previous session can leave the system proxy pointing at
  // our (now dead) local HTTP port — every browser then loses the internet
  // with the app closed. Drop exactly that stale entry at startup.
  void WinProxy.clearStaleProxy(Number(store.getSettings().httpSharePort) || 8888);

  // If no profiles exist, seed a sample profile with VLESS Reality & Shadowsocks
  if (process.env.HAPPVPN_DEMO === "1" && store.getProfiles().length === 0) {
    store.add({
      id: "demo-sub",
      name: "HappVPN Cloud (Демо)",
      type: ProfileType.SUBSCRIPTION,
      subscriptionUrl: "https://sub..example.invalid/api/v1/client/subscribe?token=demo",
      nodes: [
        {
          name: "NL · Amsterdam 01 (Fast)",
          type: "vless" as any,
          server: "nl1..example.invalid",
          serverPort: 443,
          uuid: "00000000-0000-4000-8000-000000000001",
          flow: "xtls-rprx-vision",
          tls: {
            enabled: true,
            serverName: "cdn.cloudflare.com",
            alpn: ["h2", "http/1.1"],
            utls: "chrome",
            reality: {
              enabled: true,
              publicKey: "example-placeholder",
              shortId: "0000"
            }
          }
        },
        {
          name: "DE · Frankfurt 02 (Low Latency)",
          type: "vless" as any,
          server: "de2..example.invalid",
          serverPort: 443,
          uuid: "00000000-0000-4000-8000-000000000002",
          flow: "xtls-rprx-vision",
          tls: {
            enabled: true,
            serverName: "aws.amazon.com",
            alpn: ["h2", "http/1.1"],
            utls: "chrome",
            reality: {
              enabled: true,
              publicKey: "example-placeholder",
              shortId: "0000"
            }
          }
        },
        {
          name: "US · New York 01",
          type: "vmess" as any,
          server: "us1..example.invalid",
          serverPort: 443,
          uuid: "00000000-0000-4000-8000-000000000003",
          security: "auto",
          alterId: 0,
          tls: {
            enabled: true,
            serverName: "us1..example.invalid"
          },
          transport: {
            type: "ws",
            path: "/vmess-ws",
            headers: { Host: "us1..example.invalid" }
          }
        },
        {
          name: "SG · Singapore 01 (Shadowsocks)",
          type: "shadowsocks" as any,
          server: "sg1..example.invalid",
          serverPort: 8388,
          method: "aes-128-gcm",
          password: "demo-not-a-real-password"
        }
      ],
      uploadBytes: 1543200000,
      downloadBytes: 28943000000,
      totalBytes: 107374182400, // 100 GB
      expireAt: Math.floor(Date.now() / 1000) + 86400 * 28 // 28 days
    });
  }

  app.use(express.json());
  app.use(express.static(path.join(__dirname, "../ui")));

  // API Routes
  app.get("/api/status", (req, res) => {
    res.json({
      state: vpnService.getState(),
      activeProfileId: vpnService.getActiveProfile()?.id || store.getSelectedId(),
      activeNodeTag: vpnService.getActiveNodeTag() || store.getSelectedNodeTag(),
      activeNodeKey: vpnService.getActiveNodeKey() || store.getSelectedNodeKey(),
      selectedNodeKey: store.getSelectedNodeKey(),
      traffic: vpnService.getTraffic(),
      sessionTotal: vpnService.getSessionTotal(),
      engine: vpnService.activeEngineName(),
      proxyFallback: vpnService.isProxyFallback(),
      selectedProfile: store.selected()
    });
  });

  app.post("/api/connect", async (req, res) => {
    try {
      const { profileId, nodeTag, nodeKey, nodePings } = req.body || {};
      const targetId = profileId || store.getSelectedId();
      const profile = targetId ? store.byId(targetId) : store.getProfiles()[0];
      if (!profile) {
        return res.status(400).json({ error: "Профиль не найден" });
      }

      store.select(profile.id);
      const requestedTag = nodeTag ?? store.getSelectedNodeTag();
      const requestedKey = nodeKey ?? store.getSelectedNodeKey();
      const delayOf = nodePings && typeof nodePings === "object"
        ? delayOfFromRecord(nodePings as Record<string, number>)
        : undefined;
      const resolved = resolveSelectedNode(profile.nodes, requestedTag, requestedKey, delayOf) || profile.nodes[0];
      const resolvedTag = getNodeTag(resolved);
      const resolvedKey = nodeIdentityKey(resolved);
      store.setSelectedNodeTag(resolvedTag, resolvedKey);

      const settings = store.getSettings();
      await vpnService.start(profile, settings, resolvedTag, resolvedKey);
      res.json({
        success: true,
        state: vpnService.getState(),
        activeNodeTag: resolvedTag,
        activeNodeKey: resolvedKey,
        selectedServer: resolved.server,
        selectedServerPort: resolved.serverPort
      });
    } catch (e: any) {
      res.status(500).json({ error: e.message });
    }
  });

  app.post("/api/disconnect", async (req, res) => {
    try {
      await vpnService.stop();
      res.json({ success: true, state: vpnService.getState() });
    } catch (e: any) {
      res.status(500).json({ error: e.message });
    }
  });

  app.get("/api/profiles", (req, res) => {
    const settings = store.getSettings();
    const order = settings.nodeSortOrder || NodeSortOrder.DEFAULT;
    const profiles = store.getProfiles().map(p => ({
      ...p,
      nodes: NodeSort.sort(p.nodes, () => null, order)
    }));
    res.json({
      profiles,
      selectedId: store.getSelectedId(),
      selectedNodeTag: store.getSelectedNodeTag(),
      selectedNodeKey: store.getSelectedNodeKey()
    });
  });

  app.post("/api/profiles/select", (req, res) => {
    const { id, nodeTag, nodeKey } = req.body || {};
    if (id) store.select(id);
    if (nodeTag !== undefined) store.setSelectedNodeTag(nodeTag, nodeKey ?? null);
    res.json({ success: true });
  });

  app.post("/api/profiles", (req, res) => {
    try {
      const { name, url, rawText, type } = req.body;
      if (url) {
        const profile = store.newProfile(name || "Подписка", [], ProfileType.SUBSCRIPTION, url);
        const created = store.add(profile);
        return res.json({ success: true, profile: created });
      }
      if (rawText) {
        const text = String(rawText).trim();
        if (text.startsWith("{") || text.startsWith("[")) {
          const xray = SubscriptionParser.parse(text);
          if (xray.nodes.length) {
            const created = store.add({...store.newProfile(name || "Xray", xray.nodes, ProfileType.LOCAL),
              serverAddressResolveEnabled:xray.serverAddressResolveEnabled, serverAddressResolveDnsDomain:xray.serverAddressResolveDnsDomain,
              serverAddressResolveDnsIp:xray.serverAddressResolveDnsIp});
            return res.json({success:true, profile:created});
          }
          const imported = ProfileAdapter.decode(text);
          if (!imported.length || imported.some(p => !p.nodes.length || p.nodes.some(n =>
            !n.server || Protocol.fromName(n.type) !== n.type ||
            !Number.isInteger(n.serverPort) || n.serverPort < 1 || n.serverPort > 65535))) {
            return res.status(400).json({ error: "JSON не содержит поддерживаемых серверов с корректными адресами и портами" });
          }
          const created = imported.map(p => store.add({ ...p, id: ProfileAdapter.newId() }));
          return res.json({ success: true, profile: created[0], profiles: created });
        }
        const { nodes } = SubscriptionParser.parse(text);
        if (!nodes.length) return res.status(400).json({ error: "Не удалось распознать серверы. Проверьте ссылку или формат импорта." });
        const profile = store.newProfile(name || "Профиль", nodes, type || ProfileType.LOCAL);
        const created = store.add(profile);
        return res.json({ success: true, profile: created });
      }
      res.status(400).json({ error: "Требуется указать URL или содержимое" });
    } catch (e: any) {
      res.status(500).json({ error: e.message });
    }
  });

  app.delete("/api/profiles/:id", async (req, res) => {
    const id = req.params.id;
    if (!store.byId(id)) return res.status(404).json({ error: "Профиль не найден" });
    try {
      if (vpnService.getActiveProfile()?.id === id) {
        if (vpnService.getState() !== VpnState.DISCONNECTED) await vpnService.stop();
        vpnService.clearActiveSelection();
      }
      store.remove(id);
      res.json({ success: true });
    } catch (e: any) {
      res.status(500).json({ error: `Не удалось удалить профиль: ${e.message}` });
    }
  });

  app.delete("/api/profiles/:id/nodes", async (req, res) => {
    const id = req.params.id;
    const profile = store.byId(id);
    if (!profile) return res.status(404).json({ error: "Профиль не найден" });
    const input = req.body?.node;
    const server = String(input?.server || "").trim();
    const port = Number(input?.serverPort);
    const type = String(input?.type || "").trim().toLowerCase();
    if (!server || !Number.isInteger(port) || port < 1 || port > 65535 || !type) {
      return res.status(400).json({ error: "Не удалось определить сервер для удаления" });
    }
    const requestedKey = nodeRemovalKey({
      name: String(input?.name || ""),
      server,
      serverPort: port,
      type
    } as Node);
    const target = profile.nodes.find(node => nodeRemovalKey(node) === requestedKey);
    if (!target) return res.status(404).json({ error: "Сервер уже отсутствует в профиле" });

    const activeKey = vpnService.getActiveNodeKey();
    const isActiveServer = vpnService.getActiveProfile()?.id === id &&
      (activeKey
        ? activeKey === nodeIdentityKey(target)
        : vpnService.getActiveNodeTag() === getNodeTag(target));
    try {
      if (isActiveServer && vpnService.getState() !== VpnState.DISCONNECTED) await vpnService.stop();
      const removed = store.removeNode(id, requestedKey);
      if (!removed) return res.status(404).json({ error: "Сервер уже отсутствует в профиле" });
      if (isActiveServer) vpnService.clearActiveSelection();
      res.json({ success: true, profileRemoved: !store.byId(id), disconnected: isActiveServer });
    } catch (e: any) {
      res.status(500).json({ error: `Не удалось удалить сервер: ${e.message}` });
    }
  });

  app.post("/api/profiles/:id/refresh", async (req, res) => {
    const profile = store.byId(req.params.id);
    if (!profile || !profile.subscriptionUrl) {
      return res.status(400).json({ error: "Профиль не имеет URL подписки" });
    }

    try {
      const settings = store.getSettings();
      const deviceId = DeviceId.forRequest(settings.deviceId);
      const urlWithId = DeviceId.applyToUrl(profile.subscriptionUrl, deviceId);
      const headers = DeviceId.headers(deviceId);

      const resp = await fetchSubscription(urlWithId, headers);

      if (!resp.ok) {
        throw new Error(`HTTP ${resp.status}: ${resp.statusText}`);
      }

      const body = await resp.text();
      const headersMap: Record<string, string> = {};
      resp.headers.forEach((v, k) => {
        headersMap[k] = v;
      });

      // Remnawave/Happ/INCY panels signal rejection with HTTP 200 plus specific
      // x-hwid-* headers (they still send subscription-userinfo so quota reads OK).
      const lowerHeaders: Record<string, string> = {};
      for (const [k, v] of Object.entries(headersMap)) lowerHeaders[k.toLowerCase()] = String(v || "").trim();
      if (lowerHeaders["x-hwid-max-devices-reached"] === "true") {
        throw new Error("Провайдер сообщает: достигнут лимит устройств для этой подписки. Отключите другой клиент или используйте тот же HWID.");
      }
      if (lowerHeaders["x-hwid-not-supported"] === "true") {
        throw new Error("Провайдер не принял идентификатор устройства (HWID). Попробуйте пересоздать HWID в настройках.");
      }

      const quota = SubscriptionParser.quota(headersMap, body);
      const parsed = SubscriptionParser.parse(body, headersMap);
      let { nodes } = parsed;

      // Some panels reply with a single VLESS stub at 0.0.0.0:1 (VLESS null-uuid)
      // named "App not supported" / "Приложение не поддерживается" / "лимит
      // устройств" when the client is not recognized. Drop those and treat as
      // an error instead of presenting a fake server in the UI.
      const stubs = nodes.filter(n => isStubNode(n));
      if (stubs.length > 0 && stubs.length === nodes.length) {
        const name = stubs[0].name || "App not supported";
        throw new Error(`Сервер подписки вернул заглушку «${name}». Проверьте, что подписка поддерживает Happ/INCY, или включите отправку HWID.`);
      }
      // Mixed response: stubs mixed with real servers — drop the stubs silently.
      if (stubs.length > 0) nodes = nodes.filter(n => !isStubNode(n));

      if (nodes.length === 0) {
        const trimmed = body.trim();
        const format = !trimmed ? "empty" : (trimmed.startsWith("{") || trimmed.startsWith("[")) ? "json" : "text";
        const contentType = lowerHeaders["content-type"] || "unknown";
        throw new Error(`Подписка вернула 0 поддерживаемых серверов (формат=${format}, Content-Type=${contentType}). Кэшированные серверы сохранены.`);
      }

      store.refreshSubscription(profile.id, nodes, body, quota, parsed);
      res.json({
        success: true,
        nodeCount: store.byId(profile.id)?.nodes.length ?? 0,
        quota
      });
    } catch (e: any) {
      res.status(500).json({ error: `Ошибка обновления подписки: ${e.message}` });
    }
  });

  app.get("/api/settings", (req, res) => {
    res.json(store.getSettings());
  });

  app.post("/api/settings", (req, res) => {
    const updated = store.updateSettings(req.body);
    res.json(updated);
  });

  // Windows app catalog for per-app split-tunneling rules (TUN mode).
  app.get("/api/apps", async (req, res) => {
    try {
      res.json(await listApps());
    } catch (e: any) {
      res.json({ available: false, running: [], installed: [], error: e.message });
    }
  });

  app.get("/api/logs", (req, res) => {
    res.json(vpnService.getLogs());
  });

  app.post("/api/logs/clear", (req, res) => {
    vpnService.clearLogs();
    res.json({ success: true });
  });

  app.post("/api/nodes/share-link", (req, res) => {
    try {
      const { node } = req.body;
      const link = ShareLinkEncoder.encode(node);
      res.json({ link });
    } catch (e: any) {
      res.status(400).json({ error: e.message });
    }
  });

  app.post("/api/nodes/parse-link", (req, res) => {
    try {
      const { link } = req.body;
      const node = ShareLinkParser.parse(link);
      res.json({ node });
    } catch (e: any) {
      res.status(400).json({ error: e.message });
    }
  });

  app.post("/api/nodes/ping", async (req, res) => {
    const server = String(req.body?.server || "").trim();
    const port = Number(req.body?.port || 443);
    if (!server || !Number.isInteger(port) || port < 1 || port > 65535) {
      return res.status(400).json({ error: "Укажите корректные сервер и порт" });
    }
    try {
      res.json({ delay: await tcpPing(server, port) });
    } catch (error: any) {
      res.status(200).json({ delay: -1, error: error.message });
    }
  });

  app.post("/api/profiles/:id/ping-all", async (req, res) => {
    const profile = store.byId(req.params.id);
    if (!profile) return res.status(404).json({ error: "Профиль не найден" });
    if (profile.type !== ProfileType.SUBSCRIPTION) {
      return res.status(400).json({ error: "Пинг всех серверов доступен для подписок" });
    }

    const nodeResults = await mapWithConcurrency(profile.nodes || [], 6, async (node) => {
      let delay: number;
      try {
        delay = await tcpPing(node.server, node.serverPort);
      } catch {
        delay = -1;
      }
      return {
        nodeKey: nodeIdentityKey(node),
        tag: getNodeTag(node),
        server: node.server,
        serverPort: node.serverPort,
        delay
      };
    });
    res.json({
      success: true,
      // Legacy tag map kept for compatibility; duplicate names collapse here,
      // so grouped clients must use nodeResults (one entry per address).
      results: Object.fromEntries(nodeResults.map(entry => [entry.tag, entry.delay])),
      nodeResults,
      measuredWith: "tcp-connect"
    });
  });

  // WebSocket for real-time telemetry
  wss.on("connection", (ws: WebSocket) => {
    const timer = setInterval(() => {
      if (ws.readyState === WebSocket.OPEN) {
        ws.send(
          JSON.stringify({
            type: "telemetry",
            state: vpnService.getState(),
            traffic: vpnService.getTraffic(),
            sessionTotal: vpnService.getSessionTotal()
          })
        );
      }
    }, 1000);

    ws.on("close", () => clearInterval(timer));
  });

  return { app, server, vpnService, store };
}

function tcpPing(server: string, port: number, timeoutMs: number = 5000): Promise<number> {
  return new Promise((resolve, reject) => {
    const started = performance.now();
    const socket = net.createConnection({ host: server, port });
    const timeout = setTimeout(() => finish(new Error("тайм-аут")), timeoutMs);
    let done = false;
    const finish = (error?: Error) => {
      if (done) return;
      done = true;
      clearTimeout(timeout);
      socket.removeAllListeners();
      socket.destroy();
      if (error) reject(error);
      else resolve(Math.round(performance.now() - started));
    };
    socket.once("connect", () => finish());
    socket.once("error", finish);
  });
}

async function mapWithConcurrency<T, R>(items: T[], limit: number, task: (item: T) => Promise<R>): Promise<R[]> {
  const results = new Array<R>(items.length);
  let next = 0;
  const workers = Array.from({ length: Math.min(limit, items.length) }, async () => {
    while (true) {
      const index = next++;
      if (index >= items.length) return;
      results[index] = await task(items[index]);
    }
  });
  await Promise.all(workers);
  return results;
}

function isStubNode(node: Node): boolean {
  const host = String(node.server || "").trim();
  const port = Number(node.serverPort);
  if (!host) return false;
  // Remnawave/INCY/Happ panels emit VLESS stubs on 0.0.0.0 or :: at port 1.
  if ((host === "0.0.0.0" || host === "::" || host === "::1") && (port === 1 || port === 0)) {
    return true;
  }
  // Also treat a node whose remark matches the known stub message as a stub,
  // regardless of address — some panels reuse a real address with a tag.
  const name = String(node.name || "").toLowerCase();
  if (!name) return false;
  const markers = [
    "app not supported", "приложение не поддерживается",
    "application not supported", "incompatible app",
    "лимит устройств", "device limit", "hwid"
  ];
  return markers.some(m => name.includes(m));
}

// Standalone runner
if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const PORT = parseInt(process.env.PORT || "3000", 10);
  const { server } = createAppServer(PORT);
  server.listen(PORT, "0.0.0.0", () => {
    console.log(`[HappVPN Windows Server] listening on http://0.0.0.0:${PORT}`);
  });
}
