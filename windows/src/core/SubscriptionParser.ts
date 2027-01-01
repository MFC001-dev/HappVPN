import { isIP } from "node:net";
import { Node, Protocol, TlsConfig, TransportConfig } from "./Models.js";
import { ShareLinkParser } from "./ShareLinkParser.js";

export interface Quota {
  upload: number;
  download: number;
  total: number;
  expire: number;
  title?: string | null;
}

export interface SubscriptionResult {
  nodes: Node[];
  decodedText: string;
  serverAddressResolveEnabled: boolean;
  serverAddressResolveDnsDomain: string;
  serverAddressResolveDnsIp: string;
}

export class SubscriptionParser {
  static quota(headers: Record<string, string | string[] | undefined>, body: string): Quota {
    const lowered: Record<string, string> = {};
    for (const [k, v] of Object.entries(headers)) {
      if (v === undefined) continue;
      lowered[k.toLowerCase()] = Array.isArray(v) ? v[0] || "" : v;
    }

    let raw = lowered["subscription-userinfo"];
    if (!raw && body) {
      for (const line of body.split("\n")) {
        const clean = line.trim().replace(/^#+/, "").trim();
        if (clean.toLowerCase().startsWith("subscription-userinfo")) {
          const idx = clean.indexOf(":");
          if (idx >= 0) {
            raw = clean.substring(idx + 1).trim();
            break;
          }
        }
      }
    }

    const parts: Record<string, string> = {};
    if (raw) {
      for (const piece of raw.split(";")) {
        const idx = piece.indexOf("=");
        if (idx <= 0) continue;
        const key = piece.substring(0, idx).trim().toLowerCase();
        const val = piece.substring(idx + 1).trim();
        parts[key] = val;
      }
    }

    let title: string | null = null;
    const rawTitle = lowered["profile-title"];
    if (rawTitle) {
      title = SubscriptionParser.decodeTitle(rawTitle);
    }

    return {
      upload: parseInt(parts.upload || "0", 10) || 0,
      download: parseInt(parts.download || "0", 10) || 0,
      total: parseInt(parts.total || "0", 10) || 0,
      expire: parseInt(parts.expire || "0", 10) || 0,
      title: title && title.trim().length > 0 ? title.trim() : null
    };
  }

  private static decodeTitle(raw: string): string {
    const val = raw.trim().replace(/^"/, "").replace(/"$/, "");
    if (val.toLowerCase().startsWith("base64:")) {
      try {
        const b64 = val.substring(7);
        return Buffer.from(b64, "base64").toString("utf8");
      } catch {
        return val;
      }
    }
    return val;
  }

  static parse(text: string, headers: Record<string, string | string[] | undefined> = {}): SubscriptionResult {
    let content = text.trim();
    if (content.length === 0) return { nodes: [], decodedText: "", ...SubscriptionParser.happDnsMetadata("", headers) };

    // Some panels return Xray JSON configs instead of share links.
    if (content.startsWith("{") || content.startsWith("[")) {
      try {
        const parsed = JSON.parse(content);
        const nodes = SubscriptionParser.nodesFromXrayJson(parsed);
        if (nodes.length > 0) {
          return { nodes, decodedText: content, ...SubscriptionParser.happDnsMetadata(content, headers) };
        }
      } catch {
        // Not valid JSON — fall through to link parsing.
      }
    }

    // Check if the whole body is base64 encoded
    if (!/^[a-z][a-z0-9+.-]*:\/\//i.test(content)) {
      const decoded = ShareLinkParser.decodeBase64(content);
      if (decoded && (decoded.includes("://") || decoded.includes("\n"))) {
        content = decoded;
      }
    }

    const nodes: Node[] = [];
    const lines = content.split(/\r?\n/);
    for (const rawLine of lines) {
      const line = rawLine.trim();
      if (!line || line.startsWith("#")) continue;
      const node = ShareLinkParser.tryParse(line);
      if (node) {
        nodes.push(node);
      }
    }

    return { nodes, decodedText: content, ...SubscriptionParser.happDnsMetadata(content, headers) };
  }

  /** Extract nodes from Xray JSON: an array of configs, one config, or bare outbounds. */
  private static nodesFromXrayJson(parsed: any): Node[] {
    const nodes: Node[] = [];
    const pushConfig = (config: any) => {
      if (!config || typeof config !== "object") return;
      const remarks = String(config.remarks ?? config.remark ?? "").trim();
      if (Array.isArray(config.outbounds)) {
        for (const outbound of config.outbounds) {
          const node = SubscriptionParser.outboundToNode(outbound, remarks);
          if (node) nodes.push(node);
        }
      } else if (typeof config.protocol === "string") {
        const node = SubscriptionParser.outboundToNode(config, remarks);
        if (node) nodes.push(node);
      }
    };
    if (Array.isArray(parsed)) {
      for (const item of parsed) pushConfig(item);
    } else {
      pushConfig(parsed);
    }
    return nodes;
  }

  private static outboundToNode(outbound: any, remarks: string): Node | null {
    if (!outbound || typeof outbound !== "object") return null;
    const protocol = Protocol.fromName(String(outbound.protocol || ""));
    if (!protocol) return null;
    const settings = outbound.settings || {};
    let server = "";
    let serverPort = 0;
    let uuid = "";
    let flow = "";
    let encryption = "";
    let security = "";
    let alterId = 0;
    let password = "";
    let username = "";
    let method = "";

    if (protocol === Protocol.VLESS || protocol === Protocol.VMESS) {
      // Modern Xray JSON uses flat settings (address/port/id); the legacy
      // vnext array is still accepted for older panels. Without the flat
      // form every VLESS/VMess node from a current panel is dropped.
      const vnext = Array.isArray(settings.vnext) ? settings.vnext[0] : null;
      server = String(vnext?.address || settings.address || "").trim();
      serverPort = Number(vnext?.port || settings.port) || 0;
      const user = (vnext && Array.isArray(vnext.users) ? vnext.users[0] : null) || settings;
      uuid = String(user.id || user.uuid || "");
      flow = String(user.flow || "");
      // Panels may use ML-KEM post-quantum VLESS encryption; hardcoding
      // "none" makes the server reject the handshake.
      encryption = String(user.encryption || "");
      security = String(user.security || "");
      alterId = Number(user.alterId) || 0;
    } else {
      const servers = Array.isArray(settings.servers) ? settings.servers[0] : null;
      server = String(servers?.address || settings.address || "").trim();
      serverPort = Number(servers?.port || settings.port) || 0;
      password = String(servers?.password || settings.password || "");
      method = String(servers?.method || settings.method || "");
      username = String(servers?.users?.[0]?.user || settings.user || "");
      if (protocol === Protocol.HTTP || protocol === Protocol.SOCKS) password = String(servers?.users?.[0]?.pass || settings.pass || "");
    }
    if (!server || !Number.isInteger(serverPort) || serverPort < 1 || serverPort > 65535) return null;

    const stream = outbound.streamSettings || {};
    // Current Xray accepts `method` as an alias for `network`; panels emit both.
    const network = String(stream.network || stream.method || "").toLowerCase();
    let transport: TransportConfig | null = null;
    if (network && network !== "raw" && network !== "tcp" && network !== "hysteria") {
      transport = { type: network };
      if (network === "ws" && stream.wsSettings) {
        if (stream.wsSettings.path) transport.path = String(stream.wsSettings.path);
        if (stream.wsSettings.headers && typeof stream.wsSettings.headers === "object") {
          transport.headers = Object.fromEntries(
            Object.entries(stream.wsSettings.headers).map(([k, v]) => [k, String(v)])
          );
        }
      } else if (network === "grpc" && stream.grpcSettings) {
        transport.serviceName = String(stream.grpcSettings.serviceName || "");
      } else if (network === "http" && stream.httpSettings) {
        if (Array.isArray(stream.httpSettings.host)) transport.host = stream.httpSettings.host.map(String);
        if (stream.httpSettings.path) transport.path = String(stream.httpSettings.path);
      } else if (network === "httpupgrade" && stream.httpupgradeSettings) {
        if (stream.httpupgradeSettings.host) transport.host = [String(stream.httpupgradeSettings.host)];
        if (stream.httpupgradeSettings.path) transport.path = String(stream.httpupgradeSettings.path);
      } else if (network === "xhttp" && stream.xhttpSettings) {
        if (stream.xhttpSettings.path) transport.path = String(stream.xhttpSettings.path);
        if (stream.xhttpSettings.host) transport.host = [String(stream.xhttpSettings.host)];
        if (stream.xhttpSettings.mode) transport.mode = String(stream.xhttpSettings.mode);
      }
    }

    let tls: TlsConfig | null = null;
    const securityMode = String(stream.security || "").toLowerCase();
    if (securityMode === "tls" || securityMode === "reality") {
      const tlsSettings = stream.tlsSettings || {};
      const realitySettings = stream.realitySettings || {};
      tls = {
        enabled: true,
        serverName: String(tlsSettings.serverName || realitySettings.serverName || server),
        insecure: Boolean(tlsSettings.allowInsecure),
        alpn: Array.isArray(tlsSettings.alpn) ? tlsSettings.alpn.map(String) : [],
        utls: String(tlsSettings.fingerprint || realitySettings.fingerprint || ""),
        // Panels pin the server certificate; without it verification fails
        // against the panel's private CA ("certificate signed by unknown authority").
        pinnedPeerCertSha256: String(tlsSettings.pinnedPeerCertSha256 || "")
      };
      if (securityMode === "reality") {
        tls.reality = {
          enabled: true,
          // Xray accepts `password` as an alias for the Reality public key.
          publicKey: String(realitySettings.publicKey || realitySettings.password || ""),
          shortId: String(realitySettings.shortId || "")
        };
      }
    }

    const name = remarks || `${server}:${serverPort}`;
    const base: Node = { name, type: protocol, server, serverPort, tls, transport };
    // Sudoku finalmask (new Xray transport obfuscation) must be passed through
    // verbatim or the server does not recognize the traffic.
    if (stream.finalmask) base.finalMask = JSON.stringify(stream.finalmask);
    if (protocol === Protocol.VLESS) {
      base.uuid = uuid;
      if (flow) base.flow = flow;
      if (encryption) base.encryption = encryption;
    } else if (protocol === Protocol.VMESS) {
      base.uuid = uuid;
      base.security = security || "auto";
      base.alterId = alterId;
    } else if (protocol === Protocol.TROJAN) {
      base.password = password;
    } else if (protocol === Protocol.HYSTERIA2) {
      if (Number(settings.version) !== 2 || network !== "hysteria" || !tls) return null;
      base.password = String(stream.hysteriaSettings?.auth || "");
    } else if (protocol === Protocol.HTTP || protocol === Protocol.SOCKS) {
      base.username = username;
      base.password = password;
    } else if (protocol === Protocol.SHADOWSOCKS) {
      base.password = password;
      base.method = method || "aes-128-gcm";
    }
    if (outbound.mux?.enabled) {
      base.multiplex = { enabled: true, maxConnections: Number(outbound.mux.concurrency) || 8 };
    }
    return base;
  }

  private static happDnsMetadata(body: string, headers: Record<string, string | string[] | undefined>) {
    const values: Record<string, string> = {};
    for (const [key, value] of Object.entries(headers)) {
      if (value !== undefined) values[key.toLowerCase()] = (Array.isArray(value) ? value[0] : value || "").trim();
    }
    for (const raw of body.split(/\r?\n/)) {
      const line = raw.trim().replace(/^#/, "").trim();
      const index = line.indexOf(":");
      if (index > 0) {
        const key = line.slice(0, index).trim().toLowerCase();
        if (!(key in values)) values[key] = line.slice(index + 1).trim();
      }
    }
    const doh = values["server-address-resolve-dns-domain"] || "";
    const ip = values["server-address-resolve-dns-ip"] || "";
    const enabled = /^(1|true)$/i.test(values["server-address-resolve-enable"] || "");
    let validDoh = false;
    try { const url = new URL(doh); validDoh = url.protocol === "https:" && !!url.hostname; } catch {}
    const validIp = isIP(ip) !== 0;
    return { serverAddressResolveEnabled: enabled && validDoh && validIp, serverAddressResolveDnsDomain: doh, serverAddressResolveDnsIp: ip };
  }
}
