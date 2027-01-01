import { Node, Profile, Protocol, TlsConfig, TransportConfig, MultiplexConfig } from "./Models.js";

export class ShareLinkEncoder {
  static encodeProfile(profile: Profile): string {
    return (profile.nodes || []).map(n => ShareLinkEncoder.encode(n)).join("\n");
  }

  static encodeProfiles(profiles: Profile[]): string {
    return profiles.map(p => ShareLinkEncoder.encodeProfile(p)).join("\n\n").trim();
  }

  static encode(node: Node): string {
    if (!node.server || !node.server.trim()) {
      throw new Error("Server host must not be empty");
    }
    if (node.serverPort < 1 || node.serverPort > 65535) {
      throw new Error("Port must be in 1..65535");
    }

    switch (node.type) {
      case Protocol.VLESS:
        return ShareLinkEncoder.encodeUriCredentials("vless", node.uuid || "", node);
      case Protocol.TROJAN:
        return ShareLinkEncoder.encodeUriCredentials("trojan", node.password || "", node);
      case Protocol.VMESS:
        return ShareLinkEncoder.encodeVmess(node);
      case Protocol.HYSTERIA2:
        return ShareLinkEncoder.encodeUriCredentials("hy2", node.password || "", node);
      case Protocol.HTTP:
      case Protocol.SOCKS: {
        const scheme = node.type === Protocol.HTTP && node.tls?.enabled ? "https" : node.type === Protocol.SOCKS ? "socks5" : "http";
        const auth = node.username ? `${ShareLinkEncoder.component(node.username)}:${ShareLinkEncoder.component(node.password || "")}@` : "";
        const query: Array<[string,string]> = [];
        ShareLinkEncoder.addTlsQuery(query, node.tls);
        return ShareLinkEncoder.appendQuery(`${scheme}://${auth}${ShareLinkEncoder.authority(node)}`,query) + `#${ShareLinkEncoder.component(node.name)}`;
      }
      case Protocol.SHADOWSOCKS:
        return ShareLinkEncoder.encodeShadowsocks(node);
      default:
        throw new Error(`Unsupported protocol: ${node.type}`);
    }
  }

  private static encodeUriCredentials(scheme: string, credential: string, node: Node): string {
    if (!credential) {
      throw new Error(`${scheme} credential must not be empty`);
    }

    const query: Array<[string, string]> = [];
    const encryption = node.type === Protocol.VLESS ? node.encryption || "none" : "";
    query.push(["encryption", encryption]);
    query.push(["security", ShareLinkEncoder.securityName(node.tls)]);
    ShareLinkEncoder.addTlsQuery(query, node.tls);
    if (node.type === Protocol.HYSTERIA2 && node.finalMask) {
      const mask = JSON.parse(node.finalMask).udp?.[0];
      if (mask?.type === "salamander" && mask.settings?.password) {
        query.push(["obfs", "salamander"], ["obfs-password", mask.settings.password]);
      }
    }

    if (node.type === Protocol.VLESS && node.flow && node.flow.trim().length > 0) {
      query.push(["flow", node.flow.trim()]);
    }

    ShareLinkEncoder.addTransportQuery(query, node.transport);
    ShareLinkEncoder.addMultiplexQuery(query, node.multiplex);

    let res = `${scheme}://${ShareLinkEncoder.component(credential)}@${ShareLinkEncoder.authority(node)}`;
    res = ShareLinkEncoder.appendQuery(res, query);
    const nodeName = node.name && node.name.trim() ? node.name.trim() : `${scheme} ${node.server}:${node.serverPort}`;
    res += `#${ShareLinkEncoder.component(nodeName)}`;
    return res;
  }

  private static encodeVmess(node: Node): string {
    if (!node.uuid) {
      throw new Error("vmess UUID must not be empty");
    }

    const transport = node.transport;
    let network = "tcp";
    if (transport?.type) {
      const t = transport.type.toLowerCase();
      if (t === "ws" || t === "websocket") network = "ws";
      else if (t === "h2" || t === "http") network = "http";
      else if (t === "grpc") network = "grpc";
      else if (t === "httpupgrade") network = "httpupgrade";
      else if (t === "quic") network = "quic";
      else if (node.network?.includes("udp")) network = "quic";
      else network = "tcp";
    }

    const tls = node.tls?.enabled !== false && node.tls ? node.tls : null;
    const reality = tls?.reality?.enabled !== false && tls?.reality ? tls.reality : null;

    let host = "";
    if (network === "ws") {
      host = transport?.headers?.Host || transport?.host?.[0] || "";
    } else if (network === "http") {
      host = transport?.host?.[0] || "";
    }
    const path = transport?.path || "";

    let security = "none";
    if (reality) security = "reality";
    else if (tls) security = "tls";

    const tlsName = security === "none" ? "" : security;
    const headers = network === "ws" && host ? JSON.stringify({ Host: host }) : "{}";

    const fields: Record<string, string> = {
      v: "2",
      ps: node.name && node.name.trim() ? node.name.trim() : `vmess ${node.server}:${node.serverPort}`,
      add: node.server,
      port: String(node.serverPort),
      id: node.uuid,
      aid: String(node.alterId || 0),
      scy: node.security && node.security.trim() ? node.security.trim() : "auto",
      net: network,
      type: "none",
      host,
      path,
      tls: tlsName,
      security,
      sni: tls?.serverName || "",
      alpn: (tls?.alpn || []).join(","),
      fp: tls?.utls || "",
      pbk: reality?.publicKey || "",
      sid: reality?.shortId || "",
      serviceName: transport?.serviceName || "",
      headers
    };

    const jsonStr = JSON.stringify(fields);
    const b64 = Buffer.from(jsonStr, "utf8").toString("base64").replace(/=+$/, "");
    return `vmess://${b64}`;
  }

  private static encodeShadowsocks(node: Node): string {
    if (!node.method || !node.method.trim()) {
      throw new Error("Shadowsocks method must not be empty");
    }
    if (node.password === undefined || node.password === null) {
      throw new Error("Shadowsocks password must not be empty");
    }

    const creds = `${node.method}:${node.password}`;
    const userInfo = Buffer.from(creds, "utf8").toString("base64url").replace(/=+$/, "");

    const query: Array<[string, string]> = [];
    if (node.plugin && node.plugin.trim()) {
      const plugin = !node.pluginOpts ? node.plugin.trim() : `${node.plugin.trim()};${node.pluginOpts.trim()}`;
      query.push(["plugin", plugin]);
    }
    if (node.network && node.network.length > 0) {
      query.push(["network", node.network.join(",")]);
    }
    ShareLinkEncoder.addMultiplexQuery(query, node.multiplex);

    let res = `ss://${userInfo}@${ShareLinkEncoder.authority(node)}`;
    res = ShareLinkEncoder.appendQuery(res, query);
    const nodeName = node.name && node.name.trim() ? node.name.trim() : `ss ${node.server}:${node.serverPort}`;
    res += `#${ShareLinkEncoder.component(nodeName)}`;
    return res;
  }

  private static addTlsQuery(query: Array<[string, string]>, tls?: TlsConfig | null) {
    if (!tls || tls.enabled === false) return;
    if (tls.serverName && tls.serverName.trim()) {
      query.push(["sni", tls.serverName.trim()]);
    }
    if (tls.insecure) {
      query.push(["allowInsecure", "1"]);
    }
    if (tls.alpn && tls.alpn.length > 0) {
      query.push(["alpn", tls.alpn.join(",")]);
    }
    if (tls.utls && tls.utls.trim()) {
      query.push(["fp", tls.utls.trim()]);
    }

    const reality = tls.reality;
    if (reality && reality.enabled !== false && reality.publicKey) {
      query.push(["pbk", reality.publicKey]);
      if (reality.shortId) {
        query.push(["sid", reality.shortId]);
      }
    }
  }

  private static addTransportQuery(query: Array<[string, string]>, transport?: TransportConfig | null) {
    if (!transport) {
      query.push(["type", "tcp"]);
      return;
    }
    const raw = (transport.type || "tcp").toLowerCase();
    const type = raw === "websocket" ? "ws" : (raw === "h2" ? "http" : raw);
    query.push(["type", type]);

    const host = transport.headers?.Host || transport.host?.[0] || "";
    if (host) query.push(["host", host]);
    if (transport.path) query.push(["path", transport.path]);
    if (transport.serviceName) query.push(["serviceName", transport.serviceName]);
    if (transport.maxEarlyData && transport.maxEarlyData > 0) {
      query.push(["ed", String(transport.maxEarlyData)]);
    }
    if (transport.earlyDataHeaderName) {
      query.push(["eh", transport.earlyDataHeaderName]);
    }
    if (transport.mode) query.push(["mode", transport.mode]);
    if (transport.method) {
      query.push(["method", transport.method]);
    }
  }

  private static addMultiplexQuery(query: Array<[string, string]>, multiplex?: MultiplexConfig | null) {
    if (!multiplex || multiplex.enabled === false) return;
    query.push(["mux", "1"]);
    query.push(["xmux-protocol", multiplex.protocol || "h2mux"]);
    if (multiplex.maxConnections && multiplex.maxConnections > 0) {
      query.push(["xmux-max", String(multiplex.maxConnections)]);
    }
    if (multiplex.padding) {
      query.push(["xmux-padding", "true"]);
    }
  }

  private static securityName(tls?: TlsConfig | null): string {
    if (!tls || tls.enabled === false) return "none";
    if (tls.reality && tls.reality.enabled !== false) return "reality";
    return "tls";
  }

  private static authority(node: Node): string {
    let host = node.server.trim();
    if (host.startsWith("[") && host.endsWith("]")) {
      host = host.slice(1, -1);
    }
    if (host.includes(":")) {
      host = `[${host}]`;
    }
    return `${host}:${node.serverPort}`;
  }

  private static appendQuery(base: string, query: Array<[string, string]>): string {
    const parts = query.filter(([, v]) => Boolean(v && v.length > 0));
    if (parts.length === 0) return base;
    const qStr = parts.map(([k, v]) => `${ShareLinkEncoder.component(k)}=${ShareLinkEncoder.component(v)}`).join("&");
    return `${base}?${qStr}`;
  }

  private static component(value: string): string {
    return encodeURIComponent(value)
      .replace(/%20/g, "%20")
      .replace(/~/g, "~");
  }
}
