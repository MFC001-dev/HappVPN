import { isIP } from "node:net";
import { Node, Profile, Protocol } from "./Models.js";
import { resolveSelectedNode } from "./NodeGroup.js";
import { DEFAULT_SETTINGS, RouteRule, RuleTarget, RoutingMode, PackageMode, Settings, getEffectiveRoutingMode } from "./Settings.js";

/**
 * Builds an Xray-core client configuration.  The Windows client deliberately
 * keeps one active outbound: switching the selected server is deterministic
 * and no background url-test group can silently replace the user's choice.
 */
export class ConfigBuilder {
  static readonly TUN_TAG = "tun-in";
  static readonly DNS_TAG = "dns-out";
  static readonly DNS_REMOTE_TAG = "dns-remote";
  static readonly DNS_BOOTSTRAP_TAG = "dns-bootstrap";
  static readonly HEALTH_TAG = "health-in";
  static readonly HEALTH_PORT = 10086;
  static readonly API_TAG = "api";
  static readonly HTTP_INBOUND_TAG = "http-in";
  static readonly SOCKS_INBOUND_TAG = "socks-in";
  static readonly PROXY_TAG = "proxy";
  static readonly DIRECT_TAG = "direct";
  static readonly BLOCK_TAG = "block";
  static readonly XRAY_API_PORT = 10085;
    // Default routing must work even when an installation has no GeoIP database.
    static PRIVATE_NETWORKS = [
        "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8",
        "169.254.0.0/16", "172.16.0.0/12", "192.168.0.0/16",
        "198.18.0.0/15", "224.0.0.0/4", "::1/128", "fc00::/7", "fe80::/10"
    ];

  static build(profile: Profile, settings: Settings, selectedNodeTag?: string, selectedNodeKey?: string): string {
    return JSON.stringify(ConfigBuilder.buildConfigJson(profile, settings, selectedNodeTag, selectedNodeKey), null, 2);
  }

  static buildConfigJson(profile: Profile, settings: Settings, selectedNodeTag?: string, selectedNodeKey?: string, runtime: { healthPort?: number } = {}): Record<string, any> {
    // This distribution is IPv4-only, including imported legacy enableIPv6=true.
    // Preserve the stored preferences, but never activate IPv6 at runtime.
    const effective: Settings = { ...DEFAULT_SETTINGS, ...settings, enableIPv6: false };
    const nodes = profile.nodes || [];
    if (nodes.length === 0) {
      throw new Error("В профиле нет серверов для подключения");
    }

    // Exact address wins over the group name: nodes sharing a display name
    // must not silently resolve to the first address with that name.
    // Without an exact key the first address of the group is the safe
    // fallback (callers with ping data resolve the minimum-ping address
    // before calling, see resolveSelectedNode).
    const selected = resolveSelectedNode(nodes, selectedNodeTag, selectedNodeKey) || nodes[0];
    for (const address of [effective.remoteDns, effective.bootstrapDns,
      ...(profile.serverAddressResolveEnabled ? [profile.serverAddressResolveDnsIp] : [])]) {
      if (!address) continue;
      let host = address.trim().replace(/^\[|\]$/g, "");
      try { host = new URL(address).hostname.replace(/^\[|\]$/g, ""); } catch {}
      if (isIP(host) === 6) throw new Error("Сборка IPv4-only: IPv6-адрес DNS не поддерживается. Укажите IPv4 или домен с A-записью.");
    }
    const httpPort = ConfigBuilder.port(effective.httpSharePort, 8888);
    const socksPort = ConfigBuilder.port(effective.socksSharePort, 1080);
    const listen = effective.shareBindAllInterfaces && (effective.httpShareEnabled || effective.socksShareEnabled)
      ? "0.0.0.0"
      : "127.0.0.1";
    const apiPort = ConfigBuilder.port(effective.xrayApiPort, ConfigBuilder.XRAY_API_PORT);

    const tun = effective.tunnelMode === "tun";
    const rules: any[] = [
      { type: "field", inboundTag: [ConfigBuilder.API_TAG], outboundTag: ConfigBuilder.API_TAG },
      // Reject explicit IPv6 destinations on proxy inputs too; never send them to the server.
      { type: "field", ip: ["::/0"], outboundTag: ConfigBuilder.BLOCK_TAG }
    ];
    // Node hostname lookup must not depend on connecting to that same node.
    rules.push({ type: "field", inboundTag: [ConfigBuilder.DNS_REMOTE_TAG], outboundTag: ConfigBuilder.PROXY_TAG });
    rules.push({ type: "field", inboundTag: [ConfigBuilder.DNS_BOOTSTRAP_TAG], outboundTag: ConfigBuilder.DIRECT_TAG });
    if (tun) {
      // Probe is isolated from user policies: a direct default must not fake a working proxy.
      rules.push({ type: "field", inboundTag: [ConfigBuilder.HEALTH_TAG], outboundTag: ConfigBuilder.PROXY_TAG });
      rules.push({ type: "field", inboundTag: [ConfigBuilder.TUN_TAG, "http-in", "socks-in"], port: "53", outboundTag: ConfigBuilder.DNS_TAG });
      // UDP-less VLESS upstream: reject QUIC before app rules; do not enable UoT/XUDP.
      if (selected.type === Protocol.VLESS || selected.type === Protocol.HTTP) rules.push({ type: "field", network: "udp", port: "443", outboundTag: ConfigBuilder.BLOCK_TAG });
    }
    rules.push(...ConfigBuilder.routingRules(effective));
    const inbounds: any[] = tun ? [ConfigBuilder.tunInbound(effective)] : [
      ConfigBuilder.proxyInbound("http", ConfigBuilder.HTTP_INBOUND_TAG, listen, httpPort, effective),
      ConfigBuilder.proxyInbound("socks", ConfigBuilder.SOCKS_INBOUND_TAG, listen, socksPort, effective)
    ];
    if (tun) {
      inbounds.push(ConfigBuilder.proxyInbound("http", ConfigBuilder.HEALTH_TAG, "127.0.0.1", runtime.healthPort || ConfigBuilder.HEALTH_PORT, effective));
      if (effective.httpShareEnabled) inbounds.push(ConfigBuilder.proxyInbound("http", ConfigBuilder.HTTP_INBOUND_TAG,
        effective.shareBindAllInterfaces ? "0.0.0.0" : "127.0.0.1", httpPort, effective, true));
      if (effective.socksShareEnabled) inbounds.push(ConfigBuilder.proxyInbound("socks", ConfigBuilder.SOCKS_INBOUND_TAG,
        effective.shareBindAllInterfaces ? "0.0.0.0" : "127.0.0.1", socksPort, effective, true));
    }
    inbounds.push({listen: "127.0.0.1", port: apiPort, protocol: "dokodemo-door", settings: {address: "127.0.0.1"}, tag: ConfigBuilder.API_TAG});
    const fake = tun && effective.fakeIpEnabled;
    const fakePools = [{ipPool: effective.fakeIp4Range || "198.18.0.0/15", poolSize: 16384},
      ...(effective.enableIPv6 ? [{ipPool: "fc00::/18", poolSize: 16384}] : [])];

    return {
      log: {
        loglevel: ConfigBuilder.xrayLogLevel(effective.logLevel || "warning")
      },
      stats: {},
      policy: {
        system: {
          statsInboundUplink: true,
          statsInboundDownlink: true
        }
      },
      api: {
        tag: ConfigBuilder.API_TAG,
        services: ["StatsService"]
      },
      dns: ConfigBuilder.dns(effective, profile),
      ...(fake ? { fakedns: fakePools } : {}),
      inbounds,
      outbounds: [
        ConfigBuilder.outboundFor(selected, ConfigBuilder.PROXY_TAG,
          tun || (!!profile.serverAddressResolveEnabled && isIP(profile.serverAddressResolveDnsIp || "") !== 0 &&
          (() => { try { return new URL(profile.serverAddressResolveDnsDomain || "").protocol === "https:"; } catch { return false; } })())),
        { protocol: "freedom", tag: ConfigBuilder.DIRECT_TAG, settings: {domainStrategy: "ForceIPv4"} },
        ...(tun ? [{protocol: "dns", tag: ConfigBuilder.DNS_TAG, settings: {rules: [
          ...(!effective.enableIPv6 ? [{action: "return", qType: "28", rCode: 0}] : []),
          {action: "hijack", qType: "1,28"}, {action: "return", rCode: 0}
        ]}}] : []),
        { protocol: "blackhole", tag: ConfigBuilder.BLOCK_TAG }
      ],
      routing: {
        domainStrategy: fake ? "IPOnDemand" : "AsIs",
        rules,
        balancers: []
      }
    };
  }

  static outboundFor(node: Node, tag: string = ConfigBuilder.PROXY_TAG, resolveServerAddress = false): any {
    if (isIP(node.server.replace(/^\[|\]$/g, "")) === 6) throw new Error("Сборка IPv4-only: выбранный сервер имеет IPv6-адрес. Выберите IPv4-адрес или домен с A-записью.");
    const streamSettings = ConfigBuilder.streamSettings(node, resolveServerAddress);
    let settings: any;

    switch (node.type) {
      case Protocol.VLESS:
        settings = {
          vnext: [{
            address: node.server,
            port: node.serverPort,
            users: [{
              id: node.uuid || "",
              // Panels may require ML-KEM post-quantum encryption; "none" is
              // only the fallback for plain VLESS nodes.
              encryption: node.encryption || "none",
              ...(node.flow ? { flow: node.flow } : {})
            }]
          }]
        };
        break;
      case Protocol.VMESS:
        settings = {
          vnext: [{
            address: node.server,
            port: node.serverPort,
            users: [{
              id: node.uuid || "",
              alterId: node.alterId ?? 0,
              security: node.security && node.security !== "auto" ? node.security : "auto"
            }]
          }]
        };
        break;
      case Protocol.TROJAN:
        settings = {
          servers: [{ address: node.server, port: node.serverPort, password: node.password || "" }]
        };
        break;
      case Protocol.HYSTERIA2:
        settings = {version: 2, address: node.server, port: node.serverPort};
        streamSettings.network = "hysteria";
        streamSettings.hysteriaSettings = {version: 2, auth: node.password || ""};
        if (streamSettings.security !== "tls") throw new Error("Hysteria2 требует TLS");
        break;
      case Protocol.HTTP:
      case Protocol.SOCKS:
        settings = {address: node.server, port: node.serverPort,
          ...(node.username ? {user: node.username, pass: node.password || ""} : {})};
        break;
      case Protocol.SHADOWSOCKS:
        settings = {
          servers: [{
            address: node.server,
            port: node.serverPort,
            method: node.method || "aes-128-gcm",
            password: node.password || ""
          }]
        };
        break;
      default:
        throw new Error(`Неподдерживаемый протокол: ${String(node.type)}`);
    }

    const outbound: any = { tag, protocol: node.type === Protocol.HYSTERIA2 ? "hysteria" : node.type, settings, targetStrategy: "ForceIPv4" };
    if (Object.keys(streamSettings).length > 0) outbound.streamSettings = streamSettings;
    if (node.multiplex?.enabled && node.type !== Protocol.HYSTERIA2) {
      outbound.mux = {
        enabled: true,
        concurrency: Math.max(1, Math.min(node.multiplex.maxConnections || 8, 1024))
      };
    }
    return outbound;
  }

  private static proxyInbound(protocol: "http" | "socks", tag: string, listen: string, port: number, settings: Settings, sharing = false): any {
    const inbound: any = {
      listen,
      port,
      protocol,
      tag,
      settings: protocol === "socks" ? { auth: "noauth", udp: true } : {},
      sniffing: ConfigBuilder.sniffing(settings)

    };
    if (sharing && settings.shareUser?.trim()) {
      const accounts = [{user: settings.shareUser.trim(), pass: settings.sharePassword || ""}];
      inbound.settings = protocol === "socks" ? {auth: "password", accounts, udp: true} : {accounts};
    }
    return inbound;
  }

  private static streamSettings(node: Node, resolveServerAddress = false): Record<string, any> {
    const tls = node.tls;
    const transport = node.transport;
    const result: Record<string, any> = {};
    // Force (not Prefer/Use) avoids an OS/remote DNS fallback to IPv6 on lookup failure.
    result.sockopt = { domainStrategy: "ForceIPv4" };
    // Sudoku finalmask from the panel must reach the core verbatim.
    if (node.finalMask) {
      try { result.finalmask = JSON.parse(node.finalMask); } catch { /* ignore malformed mask */ }
    }

    if (transport?.type) {
      const network = ["http", "h2"].includes(transport.type) ? "xhttp" : transport.type;
      if (!["tcp", "raw", "ws", "grpc", "httpupgrade", "xhttp"].includes(network)) throw new Error("Неподдерживаемый Xray-транспорт: " + network);
      // Current Xray versions permit REALITY only over RAW, XHTTP and gRPC.
      // Never emit an invalid configuration when a subscription incorrectly
      // combines Reality with WebSocket/HTTP; fall back to Xray's raw default.
      const transportAllowed = !tls?.reality?.enabled || ["grpc", "xhttp", "raw", "tcp"].includes(network);
      if (transportAllowed && ["ws", "grpc", "http", "httpupgrade", "quic", "xhttp"].includes(network)) {
        result.network = network;
      }
      if (!transportAllowed) throw new Error("Reality несовместим с транспортом " + network);
      if (transportAllowed && network === "xhttp") result.xhttpSettings = {path: transport.path || "/", ...(transport.host?.[0] ? {host: transport.host[0]} : {}), mode: transport.mode || (["http", "h2"].includes(transport.type) ? "stream-one" : "auto")};
      if (transportAllowed && network === "ws") {
        result.wsSettings = {
          ...(transport.path ? { path: transport.path } : {}),
          ...(transport.headers && Object.keys(transport.headers).length > 0 ? { headers: transport.headers } : {})
        };
      } else if (transportAllowed && network === "grpc") {
        result.grpcSettings = { serviceName: transport.serviceName || transport.path || "" };
      } else if (transportAllowed && network === "http") {
        result.httpSettings = {
          ...(transport.host?.length ? { host: transport.host } : {}),
          ...(transport.path ? { path: transport.path } : {})
        };
      } else if (transportAllowed && network === "httpupgrade") {
        result.httpupgradeSettings = {
          ...(transport.host?.[0] ? { host: transport.host[0] } : {}),
          ...(transport.path ? { path: transport.path } : {})
        };
      }
    }

    if (!tls?.enabled) return result;

    if (tls.reality?.enabled) {
      result.security = "reality";
      result.realitySettings = {
        show: false,
        fingerprint: tls.utls || "chrome",
        serverName: tls.serverName || node.server,
        publicKey: tls.reality.publicKey,
        ...(tls.reality.shortId ? { shortId: tls.reality.shortId } : {})
      };
      return result;
    }

    result.security = "tls";
    result.tlsSettings = {
      ...(tls.serverName ? { serverName: tls.serverName } : {}),
      ...(tls.insecure ? { allowInsecure: true } : {}),
      ...(tls.alpn?.length ? { alpn: tls.alpn } : {}),
      ...(tls.utls ? { fingerprint: tls.utls } : {}),
      ...(tls.pinnedPeerCertSha256 ? { pinnedPeerCertSha256: tls.pinnedPeerCertSha256 } : {})
    };
    return result;
  }

  private static routingRules(settings: Settings): any[] {
    const mode = getEffectiveRoutingMode(settings);
    const rules: any[] = [];
    if (settings.splitTunnelEnabled) {
      if (settings.tunnelMode === "tun" && settings.packageMode !== PackageMode.ALL) {
        const names = [...new Set((settings.packages || []).map(p => p.trim()).filter(Boolean))];
        if (names.length) rules.push({type: "field", inboundTag: [ConfigBuilder.TUN_TAG], process: names,
          outboundTag: settings.packageMode === PackageMode.PROXY_ONLY ? ConfigBuilder.PROXY_TAG : ConfigBuilder.DIRECT_TAG});
      }
      for (const rule of settings.routeRules || []) {
        const field = ConfigBuilder.routeRuleToXrayField(rule);
        if (field) rules.push(field);
      }
    }
    const privateIps = ConfigBuilder.PRIVATE_NETWORKS.filter(p => p !== "198.18.0.0/15");
    if (mode === RoutingMode.BYPASS_CN) {
      // Separate rules: Xray combines domain+IP fields with AND, not OR.
      rules.push({type: "field", ip: ["geoip:cn", ...privateIps], outboundTag: ConfigBuilder.DIRECT_TAG});
      rules.push({type: "field", domain: ["geosite:cn"], outboundTag: ConfigBuilder.DIRECT_TAG});
    } else if (mode === RoutingMode.BYPASS_PRIVATE || mode === RoutingMode.BYPASS_LAN) {
      rules.push({type: "field", ip: mode === RoutingMode.BYPASS_LAN ? [...privateIps, "192.0.0.0/24", "240.0.0.0/4", "ff00::/8"] : privateIps,
        outboundTag: ConfigBuilder.DIRECT_TAG});
    }
    if (settings.splitTunnelEnabled) {
      const subset = settings.tunnelMode === "tun" && settings.packageMode === PackageMode.PROXY_ONLY && (settings.packages || []).some(p => p.trim());
      const target = subset ? RuleTarget.DIRECT : (settings.splitTunnelDefault || RuleTarget.PROXY);
      if (target !== RuleTarget.PROXY) rules.push({type: "field", network: "tcp,udp",
        outboundTag: target === RuleTarget.REJECT ? ConfigBuilder.BLOCK_TAG : ConfigBuilder.DIRECT_TAG});
    }
    return rules;
  }

  private static sniffing(settings: Settings): any {
    const hasSites = settings.splitTunnelEnabled && (settings.routeRules || []).some(r => r.enabled !== false &&
      ((r.domain?.length || 0) + (r.domainSuffix?.length || 0) + (r.domainKeyword?.length || 0) + (r.ruleSet?.length || 0) > 0));
    const fake = settings.tunnelMode === "tun" && settings.fakeIpEnabled;
    const sniffers = [...new Set([...(settings.sniffEnabled ? settings.sniffers || ["http", "tls"] : []),
      ...(hasSites ? ["http", "tls"] : [])])].filter(p => ["http", "tls", "quic"].includes(p));
    if (fake) sniffers.unshift("fakedns");
    return { enabled: sniffers.length > 0, destOverride: sniffers,
      routeOnly: !fake };
  }

  private static tunInbound(settings: Settings): any {
    const addresses = [settings.tunAddress4 || DEFAULT_SETTINGS.tunAddress4];
    for (const a of addresses) {
      const [ip, prefix, extra] = a.split("/");
      const n = Number(prefix);
      if (extra || isIP(ip) !== 4 || !Number.isInteger(n) || n < 1 || n > 32) throw new Error("Некорректный адрес TUN: " + a);
    }
    // Xray owns its network stack. Legacy sing-box stack/NAT fields are preserved in the store, not emitted.
    return {tag: ConfigBuilder.TUN_TAG, protocol: "tun", sniffing: ConfigBuilder.sniffing(settings), settings: {
      mtu: Math.max(1280, Math.min(Number(settings.mtu) || 1500, 1500)),
      gateway: addresses, dns: ["1.1.1.1"],
      autoSystemRoutingTable: ["0.0.0.0/0"], autoOutboundsInterface: "auto",
      autoSystemWfpBlockLeak: settings.strictRoute ? ["dns", "misconfigtun"] : ["dns"]
    }};
  }

  /**
   * Converts a flexible RouteRule (domain / ipCidr / port / protocol) into an
   * Xray `type: field` routing rule with an explicit outbound tag.
   * Returns null when the rule has no matchable criteria.
   */
  static routeRuleToXrayField(rule: RouteRule): any | null {
    if (rule.enabled === false) return null;
    const domains: string[] = [];
    // Xray matches a plain domain AND its subdomains, which is exactly the
    // "domainSuffix" semantics. Exact domains use the `full:` prefix.
    if (rule.domainSuffix && rule.domainSuffix.length > 0) domains.push(...rule.domainSuffix.map(d => `domain:${d.replace(/^\./, "")}`));
    if (rule.domain && rule.domain.length > 0) domains.push(...rule.domain.map((d) => `full:${d}`));
    if (rule.domainKeyword && rule.domainKeyword.length > 0) domains.push(...rule.domainKeyword.map((d) => `keyword:${d}`));

    for (const tag of rule.ruleSet || []) {
      if (tag === "geosite-cn") domains.push("geosite:cn");
      else if (tag.startsWith("geosite:")) domains.push(tag);
      else if (tag !== "geoip-cn" && !tag.startsWith("geoip:")) throw new Error(`Правило «${rule.name || "сайт"}»: .srs-набор ${tag} не поддерживается Xray. Выберите geosite:/geoip: или отключите правило.`);
    }
    const ip = rule.ipCidr && rule.ipCidr.length > 0 ? [...rule.ipCidr] : [];
    for (const tag of rule.ruleSet || []) {
      if (tag === "geoip-cn") ip.push("geoip:cn"); else if (tag.startsWith("geoip:")) ip.push(tag);
    }
    if ((rule.ruleSet || []).some(t => t === "geoip-cn" || t.startsWith("geoip:")) &&
        (rule.ruleSet || []).some(t => t === "geosite-cn" || t.startsWith("geosite:"))) {
      throw new Error("Разделите смешанный geosite/geoip-набор на два последовательных правила с одинаковым действием.");
    }
    // Xray expects port matchers as strings ("53", "8000-9000"), not numbers.
    const ports: string[] = [];
    for (const raw of rule.port || []) {
      const value = String(raw).trim();
      if (/^\d+$/.test(value)) {
        const n = parseInt(value, 10);
        if (n >= 1 && n <= 65535) ports.push(String(n)); else throw new Error("Некорректный порт: " + value);
      } else if (/^\d+-\d+$/.test(value)) {
        const [from, to] = value.split("-").map((n) => parseInt(n, 10));
        if (from >= 1 && to <= 65535 && from <= to) ports.push(`${from}-${to}`); else throw new Error("Некорректный диапазон портов: " + value);
      } else { throw new Error("Некорректный диапазон портов: " + value); }
    }
    const protocols = rule.protocol && rule.protocol.length > 0 ? rule.protocol : [];

    const matchers: Record<string, any> = {};
    if (domains.length > 0) matchers.domain = domains;
    if (ip.length > 0) matchers.ip = ip;
    // Xray's `port` accepts a number or a string ("53", "53-53", "53,443"),
    // but NOT an array — so multiple ports are comma-joined.
    if (ports.length > 0) matchers.port = ports.join(",");
    if (protocols.length > 0) matchers.protocol = protocols;
    if (Object.keys(matchers).length === 0) return null;

    const target = rule.target ?? RuleTarget.DIRECT;
    switch (target) {
      case RuleTarget.PROXY:
        matchers.outboundTag = ConfigBuilder.PROXY_TAG;
        break;
      case RuleTarget.REJECT:
        matchers.outboundTag = ConfigBuilder.BLOCK_TAG;
        break;
      case RuleTarget.DIRECT:
      default:
        matchers.outboundTag = ConfigBuilder.DIRECT_TAG;
        break;
    }
    if (rule.invert) {
      // The JSON key `invert` is silently ignored by Xray. Never reverse a policy silently.
      const keys = Object.keys(matchers).filter(k => k !== "outboundTag");
      if (keys.length !== 1 || keys[0] !== "ip" || ip.length !== 1) throw new Error(`Правило «${rule.name || "сайт"}»: Xray поддерживает здесь инверсию только одного IP/CIDR. Отключите правило или измените условия.`);
      matchers.ip = ["!" + ip[0]];
    }
    if (rule.name) matchers.ruleTag = rule.name;
    return { type: "field", ...matchers };
  }

  /** True when any enabled split-tunnel rule rejects traffic (needs a blackhole outbound). */
  static needsBlockOutbound(settings: Settings): boolean {
    if (!settings.splitTunnelEnabled) return false;
    if (settings.splitTunnelDefault === RuleTarget.REJECT) return true;
    return (settings.routeRules || []).some(
      (r) => r.enabled !== false && (r.target ?? RuleTarget.DIRECT) === RuleTarget.REJECT
    );
  }

  private static dns(settings: Settings, profile: Profile): Record<string, any> {
    const supportsIpDoh = (ip: string) => ["1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4"].includes(ip);
    let remote = (settings.remoteDns || "1.1.1.1").trim() || "1.1.1.1";
    if (isIP(remote) === 4) remote = supportsIpDoh(remote) ? `https://${remote}/dns-query` : `tcp://${remote}`;
    if (remote === "local") remote = "localhost";
    if (remote.startsWith("tls://")) remote = "tcp+" + remote;
    const bootstrap = isIP(settings.bootstrapDns || "") === 4 ? settings.bootstrapDns! : "localhost";
    const domains = profile.nodes.map(n => n.server).filter(n => !isIP(n)).map(n => "full:" + n);
    try { const host = new URL(remote).hostname.replace(/^\[|\]$/g, ""); if (!isIP(host)) domains.push("full:" + host); } catch {}
    const result: Record<string, any> = {tag: ConfigBuilder.DNS_REMOTE_TAG,
      queryStrategy: settings.enableIPv6 ? "UseIP" : "UseIPv4",
      servers: [
        ...(domains.length ? [
          ...(supportsIpDoh(bootstrap) ? [{address: `https://${bootstrap}/dns-query`, domains: [...new Set(domains)],
            skipFallback: true, tag: ConfigBuilder.DNS_BOOTSTRAP_TAG}] : []),
          {address: bootstrap, domains: [...new Set(domains)], skipFallback: true,
            ...(bootstrap === "localhost" ? {finalQuery: true} : {}), tag: ConfigBuilder.DNS_BOOTSTRAP_TAG},
          ...(bootstrap === "localhost" ? [] : [{address: `tcp://${bootstrap}`, domains: [...new Set(domains)],
            skipFallback: true, finalQuery: true, tag: ConfigBuilder.DNS_BOOTSTRAP_TAG}])
        ] : []),
        ...(settings.tunnelMode === "tun" && settings.fakeIpEnabled ? ["fakedns"] : []),
        {address: remote, tag: ConfigBuilder.DNS_REMOTE_TAG}
      ]};
    if (profile.serverAddressResolveEnabled && isIP(profile.serverAddressResolveDnsIp || "")) {
      try {
        const u = new URL(profile.serverAddressResolveDnsDomain || "");
        if (u.protocol === "https:") {
          result.hosts = {[u.hostname]: profile.serverAddressResolveDnsIp};
          const nodes = profile.nodes.map(n => n.server).filter(n => !isIP(n)).map(n => "full:" + n);
          if (nodes.length) result.servers.unshift({address: u.toString(), domains: nodes, skipFallback: true,
            tag: ConfigBuilder.DNS_BOOTSTRAP_TAG});
        }
      } catch {}
    }
    return result;
  }

  private static xrayLogLevel(level: string): string {
    const normal = level.toLowerCase();
    if (["none", "debug", "info", "warning", "error"].includes(normal)) return normal;
    if (normal === "trace") return "debug";
    if (["fatal", "panic"].includes(normal)) return "error";
    return "warning";
  }

  private static port(value: number | undefined, fallback: number): number {
    const n = Number(value);
    return Number.isInteger(n) && n >= 1 && n <= 65535 ? n : fallback;
  }
}
