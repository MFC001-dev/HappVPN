import { Profile, ProfileType, Node, getNodeTag } from "./Models.js";
import { randomUUID } from "node:crypto";

export interface ExportProfile {
  id: string;
  name: string;
  type: ProfileType;
  subscriptionUrl?: string;
  nodes: Node[];
  excludedNodeKeys?: string[];
}

export interface ExportContainer {
  app: string;
  version: number;
  profiles: ExportProfile[];
}

export class ProfileAdapter {
  static newId(): string {
    return randomUUID();
  }

  static encode(profiles: Profile[]): string {
    const container: ExportContainer = {
      app: "happ",
      version: 1,
      profiles: profiles.map(p => ({
        id: p.id,
        name: p.name,
        type: p.type,
        subscriptionUrl: p.subscriptionUrl || "",
        nodes: p.nodes || [],
        ...(p.excludedNodeKeys?.length ? { excludedNodeKeys: p.excludedNodeKeys } : {})
      }))
    };
    return JSON.stringify(container, null, 2);
  }

  static decode(text: string): Profile[] {
    const trimmed = text.trim();
    if (!trimmed) throw new Error("empty JSON");

    let parsed: any;
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      throw new Error("invalid JSON");
    }

    // 1. Happ App container
    if (parsed && typeof parsed === "object" && Array.isArray(parsed.profiles)) {
      return parsed.profiles.map((p: any) => ({
        id: p.id || ProfileAdapter.newId(),
        name: p.name || ProfileAdapter.defaultName(p.nodes || []),
        type: p.type === "subscription" ? ProfileType.SUBSCRIPTION : ProfileType.LOCAL,
        nodes: p.nodes || [],
        subscriptionUrl: p.subscriptionUrl || "",
        ...(Array.isArray(p.excludedNodeKeys) && p.excludedNodeKeys.length
          ? { excludedNodeKeys: p.excludedNodeKeys }
          : {})
      }));
    }

    // Older Windows builds exported one profile without the Happ container.
    if (parsed && typeof parsed === "object" && Array.isArray(parsed.nodes)) {
      return ProfileAdapter.decode(JSON.stringify({ profiles: [parsed] }));
    }

    // 2. Bare array of nodes
    if (Array.isArray(parsed)) {
      if (parsed.length === 0) throw new Error("empty node list");
      return [
        {
          id: ProfileAdapter.newId(),
          name: ProfileAdapter.defaultName(parsed),
          type: ProfileType.LOCAL,
          nodes: parsed
        }
      ];
    }

    // 3. Single node object
    if (parsed && typeof parsed === "object" && (parsed.server || parsed.type)) {
      return [
        {
          id: ProfileAdapter.newId(),
          name: parsed.name || parsed.server || "Node",
          type: ProfileType.LOCAL,
          nodes: [parsed]
        }
      ];
    }

    throw new Error("unsupported JSON");
  }

  static looksLikeXrayConfig(text: string): boolean {
    const trimmed = text.trim();
    if (!trimmed.startsWith("{")) return false;
    try {
      const obj = JSON.parse(trimmed);
      return Boolean(obj && obj.outbounds && (obj.inbounds || obj.routing));
    } catch {
      return false;
    }
  }

  private static defaultName(nodes: Node[]): string {
    if (!nodes || nodes.length === 0) return "Profile";
    if (nodes.length === 1) return getNodeTag(nodes[0]);
    return `${getNodeTag(nodes[0])} +${nodes.length - 1}`;
  }
}
