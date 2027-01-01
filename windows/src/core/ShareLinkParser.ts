import { Node, Protocol, TlsConfig, TransportConfig, MultiplexConfig, RealityConfig } from "./Models.js";

export class ShareLinkParser {
  static tryParse(link: string): Node | null {
    try {
      return ShareLinkParser.parse(link);
    } catch {
      return null;
    }
  }

  static parse(link: string): Node {
    const raw = link.trim();
    const schemeEnd = raw.indexOf("://");
    if (schemeEnd <= 0) {
      throw new Error(`not a share link: ${raw}`);
    }

    const scheme = raw.substring(0, schemeEnd).toLowerCase();
    const protocol = Protocol.fromScheme(scheme);
    if (!protocol) {
      throw new Error(`unsupported scheme: ${scheme}`);
    }

    if (protocol === Protocol.VMESS) {
      return ShareLinkParser.parseVmess(raw.substring(schemeEnd + 3));
    }
    return ShareLinkParser.parseUri(protocol, raw);
  }

  private static parseUri(protocol: Protocol, raw: string): Node {
    const schemeEnd = raw.indexOf("://");
    const rest = raw.substring(schemeEnd + 3);

    let fragment = "";
    const hashIndex = rest.lastIndexOf("#");
    let withoutFragment = rest;
    if (hashIndex >= 0) {
      fragment = ShareLinkParser.decode(rest.substring(hashIndex + 1));
      withoutFragment = rest.substring(0, hashIndex);
    }

    const queryIndex = withoutFragment.indexOf("?");
    const query = queryIndex >= 0 ? ShareLinkParser.parseQuery(withoutFragment.substring(queryIndex + 1)) : {};
    let authority = queryIndex >= 0 ? withoutFragment.substring(0, queryIndex) : withoutFragment;
    if (protocol === Protocol.SHADOWSOCKS && !authority.includes("@")) {
      const decoded = ShareLinkParser.decodeBase64(authority);
      if (decoded.includes("@")) authority = decoded;
    }

    const atIndex = authority.lastIndexOf("@");
    const userInfo = atIndex >= 0 ? authority.substring(0, atIndex) : "";
    const hostPort = (atIndex >= 0 ? authority.substring(atIndex + 1) : authority).replace(/\/$/, "");

    const defaultPort = raw.toLowerCase().startsWith("http://") ? 80 : protocol === Protocol.SOCKS ? 1080 : 443;
    const [host, port] = ShareLinkParser.splitHostPort(hostPort, defaultPort);
    if (!host || /[\s/?#]/.test(host) || !Number.isInteger(port) || port < 1 || port > 65535) throw new Error("Некорректный адрес сервера");
    const name = fragment.trim() || ShareLinkParser.defaultName(protocol, host, port);

    switch (protocol) {
      case Protocol.VLESS:
        return {
          name,
          type: Protocol.VLESS,
          server: host,
          serverPort: port,
          uuid: ShareLinkParser.decode(userInfo),
          flow: query.flow || "",
          encryption: query.encryption || "none",
          tls: ShareLinkParser.tlsFromQuery(query, host),
          transport: ShareLinkParser.transportFromQuery(query),
          multiplex: ShareLinkParser.multiplexFromQuery(query)
        };

      case Protocol.TROJAN:
        return {
          name,
          type: Protocol.TROJAN,
          server: host,
          serverPort: port,
          password: ShareLinkParser.decode(userInfo),
          tls: ShareLinkParser.tlsFromQuery(query, host),
          transport: ShareLinkParser.transportFromQuery(query)
        };

      case Protocol.HYSTERIA2:
        if (!userInfo) throw new Error("Hysteria2: отсутствует пароль");
        if (query.obfs && (query.obfs !== "salamander" || !query["obfs-password"])) throw new Error("Hysteria2: неподдерживаемый тип obfs или отсутствует пароль");
        return {name, type: protocol, server: host, serverPort: port, password: decodeURIComponent(userInfo),
          tls: ShareLinkParser.tlsFromQuery({...query, security: "tls", allowInsecure: query.insecure || query.allowInsecure}, host),
          ...(query.obfs ? {finalMask: JSON.stringify({udp:[{type:"salamander",settings:{password:query["obfs-password"]}}]})} : {})};
      case Protocol.HTTP:
      case Protocol.SOCKS: {
        const sep = userInfo.indexOf(":");
        return {name, type: protocol, server: host, serverPort: port,
          username: decodeURIComponent(sep < 0 ? userInfo : userInfo.slice(0, sep)),
          password: sep < 0 ? "" : decodeURIComponent(userInfo.slice(sep + 1)),
          tls: raw.toLowerCase().startsWith("https://") ? ShareLinkParser.tlsFromQuery({...query, security: "tls"}, host) : null};
      }
      case Protocol.SHADOWSOCKS:
        return ShareLinkParser.parseShadowsocks(name, userInfo, host, port, query);

      default:
        throw new Error("unreachable");
    }
  }

  private static parseShadowsocks(
    name: string,
    userInfo: string,
    host: string,
    port: number,
    query: Record<string, string>
  ): Node {
    let method = "";
    let password = "";

    if (userInfo.includes(":")) {
      method = decodeURIComponent(userInfo.substring(0, userInfo.indexOf(":")));
      password = decodeURIComponent(userInfo.substring(userInfo.indexOf(":") + 1));
    } else if (userInfo.length > 0) {
      const decoded = ShareLinkParser.decodeBase64(decodeURIComponent(userInfo));
      if (decoded.includes(":")) {
        method = decoded.substring(0, decoded.indexOf(":"));
        password = decoded.substring(decoded.indexOf(":") + 1);
      } else {
        password = decoded;
      }
    }

    if (!method) method = query.method || "";
    if (!password) password = query.password || "";
    if (!method) throw new Error("shadowsocks: no method");

    const rawPlugin = query.plugin || "";
    let plugin = rawPlugin;
    let pluginOpts = query["plugin-opts"] || "";
    if (!pluginOpts && rawPlugin.includes(";")) {
      plugin = rawPlugin.substring(0, rawPlugin.indexOf(";"));
      pluginOpts = rawPlugin.substring(rawPlugin.indexOf(";") + 1);
    }

    const network = query.network ? query.network.split(",").filter(n => n.length > 0) : [];

    return {
      name,
      type: Protocol.SHADOWSOCKS,
      server: host,
      serverPort: port,
      method,
      password,
      plugin,
      pluginOpts,
      network,
      multiplex: ShareLinkParser.multiplexFromQuery(query)
    };
  }

  private static parseVmess(payload: string): Node {
    const jsonStr = ShareLinkParser.decodeBase64(payload.trim());
    if (!jsonStr) throw new Error("vmess: empty payload");

    let root: any;
    try {
      root = JSON.parse(jsonStr);
    } catch {
      throw new Error("vmess: not an object");
    }

    const str = (key: string): string => (root[key] !== undefined && root[key] !== null ? String(root[key]) : "");
    const int = (key: string): number => {
      const v = parseInt(str(key), 10);
      return isNaN(v) ? 0 : v;
    };

    const address = str("add") || str("host");
    const port = int("port");
    if (!address || port <= 0) {
      throw new Error("vmess: missing add/port");
    }

    const networkRaw = str("net").toLowerCase();
    let network: string[] = [];
    if (!networkRaw || networkRaw === "tcp") network = [];
    else if (["h2", "http", "ws", "websocket", "grpc", "gun"].includes(networkRaw)) network = ["tcp"];
    else if (networkRaw === "quic") network = ["udp"];
    else network = [networkRaw];

    const security = str("security").toLowerCase();
    const hostHeader = str("host");
    let tls: TlsConfig | null = null;
    if (security === "tls" || security === "reality") {
      tls = {
        enabled: true,
        serverName: str("sni") || hostHeader || address,
        insecure: false,
        alpn: str("alpn").split(",").filter(a => a.length > 0)
      };
    }

    const path = str("path");
    const serviceName = str("serviceName") || path;
    let transportType = "";
    if (networkRaw === "ws" || networkRaw === "websocket") transportType = "ws";
    else if (networkRaw === "h2" || networkRaw === "http") transportType = "http";
    else if (networkRaw === "grpc" || networkRaw === "gun") transportType = "grpc";
    else if (networkRaw === "quic") transportType = "quic";
    else if (networkRaw === "httpupgrade") transportType = "httpupgrade";

    let transport: TransportConfig | null = null;
    if (transportType) {
      const headersMap: Record<string, string> = {};
      try {
        const parsed = JSON.parse(str("headers"));
        if (parsed && typeof parsed === "object") {
          for (const [k, v] of Object.entries(parsed)) {
            headersMap[k] = Array.isArray(v) ? String(v[0] || "") : String(v || "");
          }
        }
      } catch {}

      transport = {
        type: transportType,
        host: hostHeader && transportType === "http" ? [hostHeader] : [],
        path: ["ws", "http", "httpupgrade"].includes(transportType) ? path : "",
        serviceName: transportType === "grpc" ? serviceName : "",
        headers: transportType === "ws" && headersMap.Host ? { Host: headersMap.Host } : {},
        maxEarlyData: 0
      };
    }

    const uuid = str("id");
    const alterId = int("aid");

    return {
      name: str("ps") || ShareLinkParser.defaultName(Protocol.VMESS, address, port),
      type: Protocol.VMESS,
      server: address,
      serverPort: port,
      uuid,
      security: str("scy") || "auto",
      alterId,
      globalPadding: alterId === 0,
      authenticatedLength: alterId === 0,
      network,
      tls,
      transport
    };
  }

  private static tlsFromQuery(query: Record<string, string>, host: string): TlsConfig | null {
    const security = (query.security || "").toLowerCase();
    if (security !== "tls" && security !== "reality") return null;

    const realityKey = query.pbk || "";
    let reality: RealityConfig | null = null;
    if (realityKey.length > 0) {
      reality = {
        enabled: true,
        publicKey: realityKey,
        shortId: query.sid || ""
      };
    }

    return {
      enabled: true,
      serverName: query.sni || host,
      insecure: query.allowInsecure === "1" || query.allowInsecure?.toLowerCase() === "true",
      alpn: query.alpn ? query.alpn.split(",").filter(a => a.length > 0) : [],
      utls: query.fp || "",
      reality
    };
  }

  private static transportFromQuery(query: Record<string, string>): TransportConfig | null {
    const type = (query.type || "").toLowerCase();
    if (!type || type === "tcp" || type === "raw") return null;

    let normalizedType = type;
    if (type === "websocket") normalizedType = "ws";
    else if (type === "h2") normalizedType = "http";
    else if (type === "httpx" || type === "splithttp") normalizedType = "xhttp";
    else if (type === "gun") normalizedType = "grpc";

    const host = query.host || "";
    const serviceName = query.serviceName || query.path || "";
    const ed = parseInt(query.ed || "0", 10);

    return {
      type: normalizedType,
      ...(query.mode ? {mode: query.mode} : {}),
      host: host ? [host] : [],
      path: normalizedType === "grpc" ? "" : (query.path || ""),
      serviceName: normalizedType === "grpc" ? serviceName : "",
      maxEarlyData: isNaN(ed) ? 0 : ed,
      headers: normalizedType === "ws" && host ? { Host: host } : {}
    };
  }

  private static multiplexFromQuery(query: Record<string, string>): MultiplexConfig | null {
    const enabled =
      query.xmux !== undefined ||
      query.mux === "1" ||
      query.multiplex?.toLowerCase() === "true";
    if (!enabled) return null;

    const max = parseInt(query["xmux-max"] || "0", 10);
    return {
      enabled: true,
      protocol: query["xmux-protocol"] || "h2mux",
      maxConnections: isNaN(max) ? 0 : max,
      padding: query["xmux-padding"]?.toLowerCase() === "true"
    };
  }

  static parseQuery(query: string): Record<string, string> {
    if (!query) return {};
    const res: Record<string, string> = {};
    for (const piece of query.split("&")) {
      const idx = piece.indexOf("=");
      if (idx <= 0) continue;
      const key = ShareLinkParser.decode(piece.substring(0, idx));
      const val = ShareLinkParser.decode(piece.substring(idx + 1));
      res[key] = val;
    }
    return res;
  }

  static splitHostPort(hostPort: string, defaultPort = 443): [string, number] {
    const trimmed = hostPort.trim();
    if (trimmed.startsWith("[")) {
      const end = trimmed.indexOf("]");
      if (end > 0) {
        const host = trimmed.substring(1, end);
        const rest = trimmed.substring(end + 1);
        const port = rest.startsWith(":") ? parseInt(rest.substring(1), 10) : defaultPort;
        return [host, isNaN(port) ? defaultPort : port];
      }
    }
    const idx = trimmed.lastIndexOf(":");
    if (idx <= 0) return [trimmed, defaultPort];
    const port = parseInt(trimmed.substring(idx + 1), 10);
    return [trimmed.substring(0, idx), isNaN(port) ? defaultPort : port];
  }

  static defaultName(protocol: Protocol, host: string, port: number): string {
    return `${protocol} ${host}:${port}`;
  }

  static decode(value: string): string {
    try {
      return decodeURIComponent(value.replace(/\+/g, " "));
    } catch {
      return value;
    }
  }

  static decodeBase64(value: string): string {
    try {
      let norm = value.trim().replace(/-/g, "+").replace(/_/g, "/");
      const mod = norm.length % 4;
      if (mod === 2) norm += "==";
      else if (mod === 3) norm += "=";
      return Buffer.from(norm, "base64").toString("utf8");
    } catch {
      return "";
    }
  }
}
