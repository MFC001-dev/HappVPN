export enum Protocol {
  VLESS = "vless",
  VMESS = "vmess",
  TROJAN = "trojan",
  SHADOWSOCKS = "shadowsocks",
  HYSTERIA2 = "hysteria2",
  HTTP = "http",
  SOCKS = "socks"
}

export namespace Protocol {
  export function fromScheme(scheme: string): Protocol | null {
    switch (scheme.toLowerCase()) {
      case "vless": return Protocol.VLESS;
      case "vmess": return Protocol.VMESS;
      case "trojan": return Protocol.TROJAN;
      case "ss": return Protocol.SHADOWSOCKS;
      case "hy2":
      case "hysteria2": return Protocol.HYSTERIA2;
      case "http":
      case "https": return Protocol.HTTP;
      case "socks":
      case "socks5": return Protocol.SOCKS;
      default: return null;
    }
  }

  export function fromName(name: string): Protocol | null {
    switch (name.toLowerCase()) {
      case "vless": return Protocol.VLESS;
      case "vmess": return Protocol.VMESS;
      case "trojan": return Protocol.TROJAN;
      case "hysteria": return Protocol.HYSTERIA2;
      case "shadowsocks":
      case "ss": return Protocol.SHADOWSOCKS;
      case "hy2":
      case "hysteria2": return Protocol.HYSTERIA2;
      case "http":
      case "https": return Protocol.HTTP;
      case "socks":
      case "socks5": return Protocol.SOCKS;
      default: return null;
    }
  }

  export function wireName(protocol: Protocol): string {
    return protocol;
  }
}

export interface RealityConfig {
  enabled?: boolean;
  publicKey: string;
  shortId?: string;
}

export interface TlsConfig {
  enabled?: boolean;
  serverName?: string;
  insecure?: boolean;
  alpn?: string[];
  utls?: string;
  ech?: string[];
  /** Hex SHA-256 of the pinned peer certificate; bypasses CA verification. */
  pinnedPeerCertSha256?: string;
  reality?: RealityConfig | null;
}

export interface TransportConfig {
  type: string; // http, ws, httpupgrade, grpc, quic
  host?: string[];
  path?: string;
  method?: string;
  mode?: string;
  headers?: Record<string, string>;
  maxEarlyData?: number;
  earlyDataHeaderName?: string;
  serviceName?: string;
}

export interface MultiplexConfig {
  enabled?: boolean;
  protocol?: string;
  maxConnections?: number;
  padding?: boolean;
}

export interface Node {
  name: string;
  type: Protocol;
  server: string;
  serverPort: number;

  // VLESS
  uuid?: string;
  flow?: string;
  /** VLESS encryption string from the panel ("none" or ML-KEM "mlkem768x25519plus..."). */
  encryption?: string;

  // VMess
  security?: string;
  alterId?: number;
  globalPadding?: boolean;
  authenticatedLength?: boolean;

  // Trojan / Shadowsocks
  username?: string;
  password?: string;
  method?: string;
  plugin?: string;
  pluginOpts?: string;

  // network
  network?: string[];

  // TLS
  tls?: TlsConfig | null;

  // transport
  transport?: TransportConfig | null;

  /** Raw JSON of Xray streamSettings.finalmask (e.g. Sudoku mask); passed through verbatim. */
  finalMask?: string;

  // multiplex
  multiplex?: MultiplexConfig | null;

  // dialer
  tcpFastOpen?: boolean;
  udpFragment?: boolean;
  connectTimeoutSeconds?: number;
}

export function getNodeTag(node: Node): string {
  return node.name && node.name.trim().length > 0 ? node.name.trim() : node.server;
}

/** Stable key used to remember that a server in an online subscription was hidden by the user. */
export function nodeRemovalKey(node: Pick<Node, "name" | "server" | "serverPort" | "type">): string {
  return [node.name.trim().toLowerCase(), node.server.trim().toLowerCase(), node.serverPort, node.type.toLowerCase()].join("\u001f");
}

export enum ProfileType {
  LOCAL = "local",
  SUBSCRIPTION = "subscription"
}

export interface Profile {
  id: string;
  name: string;
  type: ProfileType;
  nodes: Node[];
  /** Node identities explicitly removed from this subscription; kept across refreshes. */
  excludedNodeKeys?: string[];
  subscriptionUrl?: string;
  serverAddressResolveEnabled?: boolean;
  serverAddressResolveDnsDomain?: string;
  serverAddressResolveDnsIp?: string;
  autoUpdate?: boolean;
  autoUpdateIntervalMinutes?: number;
  lastUpdated?: number;
  rawContent?: string;
  uploadBytes?: number;
  downloadBytes?: number;
  totalBytes?: number;
  expireAt?: number;
}

export function isProfileGroup(profile: Profile): boolean {
  return (profile.nodes?.length || 0) > 1;
}
