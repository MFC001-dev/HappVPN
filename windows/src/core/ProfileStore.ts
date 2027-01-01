import { dataDirectory } from "./DataPaths.js";
import { Profile, ProfileType, Node, getNodeTag, nodeRemovalKey } from "./Models.js";
import { nodeIdentityKey } from "./NodeGroup.js";
import { ProfileAdapter } from "./ProfileAdapter.js";
import { Settings, DEFAULT_SETTINGS } from "./Settings.js";
import { Quota } from "./SubscriptionParser.js";
import * as fs from "node:fs";
import * as path from "node:path";
import * as os from "node:os";

interface StoreData {
  profiles: Profile[];
  selectedId: string | null;
  selectedNodeTag?: string | null;
  selectedNodeKey?: string | null;
  settings: Settings;
  /** One-time flag: the fake-ip rollback was applied to this store (1.0.40). */
  fakeIpRollbackDone?: boolean;
}

export class ProfileStore {
  private filePath: string;
  private data: StoreData = {
    profiles: [],
    selectedId: null,
    selectedNodeTag: null,
    selectedNodeKey: null,
    settings: { ...DEFAULT_SETTINGS }
  };

  constructor(customPath?: string) {
    if (customPath) {
      this.filePath = customPath;
    } else {
      const dir = dataDirectory();
      fs.mkdirSync(dir, { recursive: true });
      this.filePath = path.join(dir, "store.json");
    }
    this.load();
  }

  load(): void {
    try {
      if (fs.existsSync(this.filePath)) {
        const raw = fs.readFileSync(this.filePath, "utf8");
        const parsed = JSON.parse(raw);
        if (parsed) {
          this.data.profiles = Array.isArray(parsed.profiles) ? parsed.profiles : [];
          this.data.selectedId = parsed.selectedId || (this.data.profiles[0]?.id ?? null);
          this.data.selectedNodeTag = parsed.selectedNodeTag || null;
          this.data.selectedNodeKey = parsed.selectedNodeKey || null;
          this.data.settings = { ...DEFAULT_SETTINGS, ...(parsed.settings || {}) };
          // One-time rollback: fake-ip broke most browser sites on this
          // machine (reproduced twice) — switch it off once and remember, so
          // later manual choices are respected.
          if (!parsed.fakeIpRollbackDone) {
            this.data.settings.fakeIpEnabled = false;
            this.data.fakeIpRollbackDone = true;
            this.save();
          }
          return;
        }
      }
    } catch (e) {
      console.error("[ProfileStore] failed to load file:", e);
    }

    this.data = {
      profiles: [],
      selectedId: null,
      selectedNodeTag: null,
      selectedNodeKey: null,
      settings: { ...DEFAULT_SETTINGS },
      fakeIpRollbackDone: true
    };
  }

  save(): void {
    try {
      const dir = path.dirname(this.filePath);
      if (!fs.existsSync(dir)) {
        fs.mkdirSync(dir, { recursive: true });
      }
      fs.writeFileSync(this.filePath, JSON.stringify(this.data, null, 2), "utf8");
    } catch (e) {
      console.error("[ProfileStore] failed to save file:", e);
    }
  }

  getProfiles(): Profile[] {
    return this.data.profiles;
  }

  getSelectedId(): string | null {
    return this.data.selectedId;
  }

  getSelectedNodeTag(): string | null {
    return this.data.selectedNodeTag || null;
  }

  getSelectedNodeKey(): string | null {
    return this.data.selectedNodeKey || null;
  }

  setSelectedNodeTag(tag: string | null, key: string | null = null): void {
    this.data.selectedNodeTag = tag;
    this.data.selectedNodeKey = key;
    this.save();
  }

  selected(): Profile | null {
    return this.data.profiles.find(p => p.id === this.data.selectedId) || null;
  }

  byId(id: string): Profile | null {
    return this.data.profiles.find(p => p.id === id) || null;
  }

  getSettings(): Settings {
    return this.data.settings;
  }

  updateSettings(settings: Partial<Settings>): Settings {
    this.data.settings = { ...this.data.settings, ...settings };
    this.save();
    return this.data.settings;
  }

  add(profile: Profile): Profile {
    const unique = this.dedupeName(profile);
    this.data.profiles.push(unique);
    if (!this.data.selectedId) {
      this.data.selectedId = unique.id;
    }
    this.save();
    return unique;
  }

  addAll(newProfiles: Profile[]): void {
    if (!newProfiles || newProfiles.length === 0) return;
    for (const p of newProfiles) {
      const unique = this.dedupeName(p);
      this.data.profiles.push(unique);
      if (!this.data.selectedId) {
        this.data.selectedId = unique.id;
      }
    }
    this.save();
  }

  update(profile: Profile): void {
    this.data.profiles = this.data.profiles.map(p => (p.id === profile.id ? profile : p));
    this.save();
  }

  remove(id: string): void {
    this.data.profiles = this.data.profiles.filter(p => p.id !== id);
    if (this.data.selectedId === id) {
      const next = this.data.profiles[0] || null;
      this.data.selectedId = next?.id || null;
      this.data.selectedNodeTag = next?.nodes[0] ? getNodeTag(next.nodes[0]) : null;
      this.data.selectedNodeKey = next?.nodes[0] ? nodeIdentityKey(next.nodes[0]) : null;
    }
    this.save();
  }

  /** Remove one server. A removed subscription node stays hidden on future refreshes. */
  removeNode(profileId: string, key: string): boolean {
    const profile = this.byId(profileId);
    if (!profile || !key) return false;
    const removedNode = profile.nodes.find(node => nodeRemovalKey(node) === key);
    const nodes = profile.nodes.filter(node => nodeRemovalKey(node) !== key);
    if (nodes.length === profile.nodes.length) return false;

    // A single-node local profile is itself that server, so removing it removes the profile.
    if (profile.type === ProfileType.LOCAL && nodes.length === 0) {
      this.remove(profileId);
      return true;
    }

    const excludedNodeKeys = profile.type === ProfileType.SUBSCRIPTION
      ? [...new Set([...(profile.excludedNodeKeys || []), key])]
      : profile.excludedNodeKeys;
    this.data.profiles = this.data.profiles.map(item => item.id === profileId
      ? { ...item, nodes, ...(excludedNodeKeys ? { excludedNodeKeys } : {}) }
      : item);

    if (this.data.selectedId === profileId && this.data.selectedNodeTag &&
        !nodes.some(node => getNodeTag(node) === this.data.selectedNodeTag)) {
      this.data.selectedNodeTag = nodes[0] ? getNodeTag(nodes[0]) : null;
      this.data.selectedNodeKey = nodes[0] ? nodeIdentityKey(nodes[0]) : null;
    } else if (this.data.selectedId === profileId && this.data.selectedNodeKey && removedNode &&
        nodeIdentityKey(removedNode) === this.data.selectedNodeKey) {
      // The exact selected address was removed but its group still has other
      // addresses: keep the group selection, drop the stale exact key so the
      // next connect re-resolves by ping / first address.
      this.data.selectedNodeKey = null;
    }
    this.save();
    return true;
  }

  select(id: string): void {
    if (this.data.profiles.some(p => p.id === id)) {
      this.data.selectedId = id;
      this.save();
    }
  }

  refreshSubscription(id: string, nodes: Node[], raw: string, quota?: Quota, metadata?: Pick<Profile, "serverAddressResolveEnabled" | "serverAddressResolveDnsDomain" | "serverAddressResolveDnsIp">): void {
    const profile = this.byId(id);
    if (!profile) return;
    const excluded = new Set(profile.excludedNodeKeys || []);
    const visibleNodes = nodes.filter(node => !excluded.has(nodeRemovalKey(node)));
    this.update({
      ...profile,
      nodes: visibleNodes,
      rawContent: raw,
      lastUpdated: Date.now(),
      uploadBytes: quota?.upload ?? profile.uploadBytes ?? 0,
      downloadBytes: quota?.download ?? profile.downloadBytes ?? 0,
      totalBytes: quota?.total ?? profile.totalBytes ?? 0,
      expireAt: quota?.expire ?? profile.expireAt ?? 0,
      ...(metadata ? {
        serverAddressResolveEnabled: metadata.serverAddressResolveEnabled,
        serverAddressResolveDnsDomain: metadata.serverAddressResolveDnsDomain,
        serverAddressResolveDnsIp: metadata.serverAddressResolveDnsIp
      } : {})
    });
  }

  private dedupeName(profile: Profile): Profile {
    let name = profile.name;
    let suffix = 2;
    while (this.data.profiles.some(p => p.name === name)) {
      name = `${profile.name} #${suffix}`;
      suffix++;
    }
    return name === profile.name ? profile : { ...profile, name };
  }

  exportJson(ids: string[] = []): string {
    const chosen = ids.length === 0 ? this.data.profiles : this.data.profiles.filter(p => ids.includes(p.id));
    return ProfileAdapter.encode(chosen);
  }

  newProfile(name: string, nodes: Node[], type: ProfileType, subscriptionUrl: string = ""): Profile {
    return {
      id: ProfileAdapter.newId(),
      name,
      type,
      nodes,
      subscriptionUrl
    };
  }
}
