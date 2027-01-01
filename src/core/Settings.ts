import { DeviceId } from "./DeviceId.js";

export enum RoutingMode {
  GLOBAL = "global",
  BYPASS_PRIVATE = "bypass_private",
  BYPASS_LAN = "bypass_lan",
  BYPASS_CN = "bypass_cn"
}

export enum PackageMode {
  ALL = "all",
  PROXY_ONLY = "proxy_only",
  BYPASS_ONLY = "bypass_only"
}

export enum GroupMode {
  URLTEST = "urltest",
  SELECTOR = "selector"
}

export enum RuleTarget {
  PROXY = "proxy",
  DIRECT = "direct",
  REJECT = "reject"
}

export enum NodeSortOrder {
  DEFAULT = "default",
  NAME = "name",
  PING = "ping"
}

export enum TunStack {
  SYSTEM = "system",
  GVISOR = "gvisor",
  MIXED = "mixed"
}

export enum LogLevel {
  TRACE = "trace",
  DEBUG = "debug",
  INFO = "info",
  WARNING = "warning",
  ERROR = "error",
  FATAL = "fatal",
  PANIC = "panic"
}

export interface RouteRule {
  name?: string;
  domain?: string[];
  domainSuffix?: string[];
  domainKeyword?: string[];
  ipCidr?: string[];
  port?: string[];
  protocol?: string[];
  ruleSet?: string[];
  invert?: boolean;
  target?: RuleTarget;
  enabled?: boolean;
}

export interface RuleSet {
  tag: string;
  url: string;
  format?: "binary" | "source";
  updateIntervalHours?: number;
}

export type TunnelMode = "tun" | "system_proxy";

export interface Settings {
  enableIPv6?: boolean;
  strictRoute?: boolean;
  endpointIndependentNat?: boolean;
  tunAddress4?: string;
  tunAddress6?: string;
  mtu?: number;
  tunStack?: TunStack;
  remoteDns?: string;
  bootstrapDns?: string;
  logLevel?: LogLevel;
  bypassLan?: boolean;
  routingMode?: RoutingMode;
  sniffEnabled?: boolean;
  sniffers?: string[];
  sniffTimeoutSeconds?: number;
  fakeIpEnabled?: boolean;
  fakeIp4Range?: string;
  groupMode?: GroupMode;
  urlTestUrl?: string;
  urlTestIntervalSeconds?: number;
  urlTestToleranceMs?: number;
  packageMode?: PackageMode;
  packages?: string[];
  routeRules?: RouteRule[];
  ruleSets?: RuleSet[];
  nodeSortOrder?: NodeSortOrder;

  // Split tunneling (раздельное туннелирование)
  // When enabled, the rules below are applied on top of the routing mode.
  // Site rules (routeRules) work in both system-proxy and TUN mode.
  // App rules (packages + packageMode) only take effect in TUN mode, where the
  // Xray native TUN can identify the originating Windows process. In system-proxy mode per-app routing is not available.
  splitTunnelEnabled?: boolean;
  // Default policy for traffic that matches no split-tunnel rule. The VPN
  // tunnel is the default, so "proxy" keeps everything inside the tunnel unless
  // a rule sends it direct/reject.
  splitTunnelDefault?: RuleTarget;

  // Proxy sharing
  httpShareEnabled?: boolean;
  /** Auto-request admin rights on every app start (required for TUN mode). */
  elevateOnStart?: boolean;
  httpSharePort?: number;
  socksShareEnabled?: boolean;
  socksSharePort?: number;
  shareUser?: string;
  sharePassword?: string;
  shareBindAllInterfaces?: boolean;

  autoConnect?: boolean;
  autoConnectOnBoot?: boolean;
  showTrafficInNotification?: boolean;

  deviceId?: string;

  // Windows-specific settings
  // Both native TUN/Wintun and local system proxy run on Xray 26.11.9.
  tunnelMode?: TunnelMode;
  xrayApiPort?: number;
}

export const DEFAULT_SETTINGS: Required<Settings> = {
  enableIPv6: false,
  strictRoute: true,
  endpointIndependentNat: false,
  tunAddress4: "172.19.0.1/30",
  tunAddress6: "fdfe:dcba:9876::1/126",
  mtu: 9000,
  tunStack: TunStack.SYSTEM,
  remoteDns: "1.1.1.1",
  bootstrapDns: "1.1.1.1",
  logLevel: LogLevel.WARNING,
  bypassLan: true,
  routingMode: RoutingMode.BYPASS_PRIVATE,
  sniffEnabled: true,
  sniffers: ["tls", "http", "bittorrent"], // no "quic": it breaks YouTube/HTTP3 playback
  sniffTimeoutSeconds: 5,
  // Fake-ip stays OFF by default since 1.0.40: on this machine it broke most
  // browser sites (reproduced twice, 17:33 and 21:17 sessions), while the
  // DoH-over-TCP warm-up path works reliably. The toggle remains in settings.
  fakeIpEnabled: false,
  fakeIp4Range: "198.18.0.0/15",
  groupMode: GroupMode.URLTEST,
  urlTestUrl: "https://www.gstatic.com/generate_204",
  urlTestIntervalSeconds: 180,
  urlTestToleranceMs: 50,
  packageMode: PackageMode.ALL,
  packages: [],
  routeRules: [],
  ruleSets: [],
  nodeSortOrder: NodeSortOrder.DEFAULT,
  splitTunnelEnabled: false,
  splitTunnelDefault: RuleTarget.PROXY,
  httpShareEnabled: false,
  elevateOnStart: false,
  httpSharePort: 8888,
  socksShareEnabled: false,
  socksSharePort: 1080,
  shareUser: "",
  sharePassword: "",
  shareBindAllInterfaces: true,
  autoConnect: false,
  autoConnectOnBoot: false,
  showTrafficInNotification: true,
  deviceId: DeviceId.SHARED,
  tunnelMode: "system_proxy",
  xrayApiPort: 10085
};

export function getEffectiveRoutingMode(settings: Settings): RoutingMode {
  const mode = settings.routingMode ?? DEFAULT_SETTINGS.routingMode;
  const bypassLan = settings.bypassLan ?? DEFAULT_SETTINGS.bypassLan;
  if (mode === RoutingMode.BYPASS_PRIVATE && !bypassLan) {
    return RoutingMode.GLOBAL;
  }
  return mode;
}

export const DNS_PRESETS: string[] = [
  "1.1.1.1",
  "8.8.8.8",
  "9.9.9.9",
  "https://1.1.1.1/dns-query",
  "https://8.8.8.8/dns-query",
  "tls://1.1.1.1",
  "tls://8.8.8.8"
];
