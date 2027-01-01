// Non-blocking feedback. Errors stay until dismissed; no native alert dialogs.
function notify(message, kind) {
  const text = String(message);
  const error = kind === "error" || /^(ошиб|не удалось|не распозн|failed|error)/i.test(text);
  const host = document.getElementById("notifications");
  if (!host) return;
  while (host.children.length >= 4) host.firstElementChild.remove();
  const item = document.createElement("div");
  item.className = "notification" + (error ? " notification-error" : "");
  item.setAttribute("role", error ? "alert" : "status");
  const label = document.createElement("span");
  label.textContent = text;
  const close = document.createElement("button");
  close.type = "button";
  close.textContent = "×";
  close.setAttribute("aria-label", "Закрыть уведомление");
  close.onclick = () => item.remove();
  item.append(label, close);
  // An error usually means "check the console" — refresh it right away so the
  // user never opens an empty console (logs fetch only ran on tab open).
  try { document.dispatchEvent(new CustomEvent("happvpn:logs-dirty")); } catch { /* env without CustomEvent */ }
  // TUN without admin: offer a one-click elevated relaunch (keeps all data).
  if (error && /права администратора|правами администратора/.test(text) &&
      window.happVpnNative && typeof window.happVpnNative.relaunchElevated === "function") {
    const elevate = document.createElement("button");
    elevate.type = "button";
    elevate.textContent = "Запустить с правами администратора";
    elevate.className = "btn-elevate";
    elevate.onclick = () => {
      item.remove();
      void window.happVpnNative.relaunchElevated();
    };
    item.append(elevate);
  }
  host.append(item);
  if (!error) setTimeout(() => item.remove(), 4500);
}
window.addEventListener("unhandledrejection", (event) => {
  console.error(event.reason);
  notify(event.reason?.message || "Не удалось выполнить действие", "error");
  event.preventDefault();
});

// HappVPN Windows Client UI Controller
document.addEventListener("DOMContentLoaded", () => {
  // State
  let currentStatus = {
    state: "DISCONNECTED",
    activeProfileId: null,
    activeNodeTag: null,
    activeNodeKey: null,
    traffic: { up: 0, down: 0 },
    sessionTotal: { upload: 0, download: 0 }
  };
  let profiles = [];
  let currentSort = "default";
  let activeTab = "main"; // "main", "settings", "logs"
  // Ping per exact address, keyed by nodeIdentityKey (not by name, so
  // same-named addresses never overwrite each other).
  let nodePingsByKey = {};

  // --- Node grouping helpers (mirror src/core/NodeGroup.ts) ---
  const nodeTag = (node) => (node.name && node.name.trim()) || node.server;
  const normalizeName = (name) => String(name ?? "").trim().toLowerCase();
  const nodeGroupKey = (node) => normalizeName(nodeTag(node));
  const nodeIdentityKey = (node) => [
    nodeGroupKey(node),
    String(node.server || "").trim().toLowerCase(),
    Number(node.serverPort) || 0,
    String(node.type || "").toLowerCase(),
    String(node.uuid || ""),
    String(node.password || ""),
    String(node.method || "")
  ].join("");
  function groupNodes(nodes) {
    const groups = [];
    const byKey = new Map();
    for (const node of nodes || []) {
      const key = nodeGroupKey(node);
      let group = byKey.get(key);
      if (!group) {
        group = { key, displayName: nodeTag(node), nodes: [] };
        byKey.set(key, group);
        groups.push(group);
      }
      group.nodes.push(node);
    }
    return groups;
  }
  function selectNodeInGroup(group) {
    let best = null;
    let bestDelay = Number.POSITIVE_INFINITY;
    for (const node of group.nodes) {
      const delay = nodePingsByKey[nodeIdentityKey(node)];
      if (typeof delay !== "number" || !Number.isFinite(delay) || delay < 0) continue;
      if (delay < bestDelay) {
        bestDelay = delay;
        best = node;
      }
    }
    return best || group.nodes[0];
  }

  // Elements
  const clockDisplay = document.getElementById("clockDisplay");
  const mainView = document.getElementById("mainView");
  const settingsView = document.getElementById("settingsView");
  const logsView = document.getElementById("logsView");

  const btnGoHome = document.getElementById("btnGoHome");
  const btnToggleSettings = document.getElementById("btnToggleSettings");
  const btnToggleLogs = document.getElementById("btnToggleLogs");
  const btnAddMenu = document.getElementById("btnAddMenu");
  const addDropdown = document.getElementById("addDropdown");

  const connectionCard = document.getElementById("connectionCard");
  const btnConnect = document.getElementById("btnConnect");
  const statusLabel = document.getElementById("statusLabel");
  const activeNodeInfo = document.getElementById("activeNodeInfo");
  const speedDown = document.getElementById("speedDown");
  const speedUp = document.getElementById("speedUp");
  const sessionData = document.getElementById("sessionData");

  const profileSelector = document.getElementById("profileSelector");
  const quotaUsedLabel = document.getElementById("quotaUsedLabel");
  const quotaExpireLabel = document.getElementById("quotaExpireLabel");
  const quotaProgressFill = document.getElementById("quotaProgressFill");
  const btnRefreshSub = document.getElementById("btnRefreshSub");
  const btnExportProfile = document.getElementById("btnExportProfile");
  const btnDeleteProfile = document.getElementById("btnDeleteProfile");

  const nodesCount = document.getElementById("nodesCount");
  const nodesList = document.getElementById("nodesList");
  const sortChips = document.querySelectorAll(".sort-chips .chip");
  const btnPingAll = document.getElementById("btnPingAll");

  // Modals
  const modalSub = document.getElementById("modalSub");
  const modalManual = document.getElementById("modalManual");
  const modalJson = document.getElementById("modalJson");
  const modalShare = document.getElementById("modalShare");
  const modalDelete = document.getElementById("modalDelete");
  const deleteModalTitle = document.getElementById("deleteModalTitle");
  const deleteModalMessage = document.getElementById("deleteModalMessage");
  const btnConfirmDelete = document.getElementById("btnConfirmDelete");
  let pendingDelete = null;

  // Digital Clock
  function updateClock() {
    const now = new Date();
    const pad = (n) => String(n).padStart(2, "0");
    clockDisplay.textContent = `${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`;
  }
  setInterval(updateClock, 1000);
  updateClock();

  // Navigation Tabs
  function showTab(tab) {
    activeTab = tab;
    mainView.style.display = tab === "main" ? "flex" : "none";
    settingsView.classList.toggle("show", tab === "settings");
    logsView.classList.toggle("show", tab === "logs");

    btnToggleSettings.classList.toggle("active", tab === "settings");
    btnToggleLogs.classList.toggle("active", tab === "logs");

    if (tab === "logs") {
      fetchLogs();
    } else if (tab === "settings") {
      loadSettings();
    }
  }

  btnGoHome.addEventListener("click", () => showTab("main"));
  btnToggleSettings.addEventListener("click", () => showTab(activeTab === "settings" ? "main" : "settings"));
  btnToggleLogs.addEventListener("click", () => showTab(activeTab === "logs" ? "main" : "logs"));

  // Plus Dropdown
  btnAddMenu.addEventListener("click", (e) => {
    e.stopPropagation();
    addDropdown.classList.toggle("show");
  });

  document.addEventListener("click", () => {
    addDropdown.classList.remove("show");
  });

  // Modal open triggers
  document.getElementById("menuAddSub").addEventListener("click", () => openModal(modalSub));
  document.getElementById("menuAddManual").addEventListener("click", () => openModal(modalManual));
  document.getElementById("menuImportJson").addEventListener("click", () => openModal(modalJson));
  document.getElementById("menuPasteClipboard").addEventListener("click", async () => {
    try {
      const text = await navigator.clipboard.readText();
      if (text) {
        handlePastedLink(text);
      } else {
        notify("Буфер обмена пуст");
      }
    } catch {
      openModal(modalJson);
      document.getElementById("jsonArea").focus();
      notify("Доступ к буферу недоступен. Вставьте текст вручную в поле импорта.");
    }
  });

  function openModal(modal) {
    modal.classList.add("show");
  }

  function closeModal(modal) {
    modal.classList.remove("show");
  }

  document.querySelectorAll(".modal-overlay").forEach((overlay) => {
    overlay.addEventListener("click", (e) => {
      if (e.target === overlay) closeModal(overlay);
    });
  });

  document.getElementById("btnCloseModalSub").addEventListener("click", () => closeModal(modalSub));
  document.getElementById("btnCancelSub").addEventListener("click", () => closeModal(modalSub));
  document.getElementById("btnCloseModalManual").addEventListener("click", () => closeModal(modalManual));
  document.getElementById("btnCancelManual").addEventListener("click", () => closeModal(modalManual));
  document.getElementById("btnCloseModalJson").addEventListener("click", () => closeModal(modalJson));
  document.getElementById("btnCancelJson").addEventListener("click", () => closeModal(modalJson));

  document.getElementById("btnCopyShareLink").addEventListener("click", () => {
    const input = document.getElementById("shareLinkInput");
    input.select();
    navigator.clipboard.writeText(input.value).then(() => {
      notify("Ссылка скопирована в буфер!");
      closeModal(modalShare);
    });
  });

  async function handlePastedLink(text) {
    try {
      const res = await fetch("/api/profiles", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ name: "Импорт из буфера", rawText: text })
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error);
      notify("Узлы успешно импортированы!");
      await loadProfiles();
    } catch (e) {
      notify("Не удалось распознать формат: " + e.message);
    }
  }

  // Split tunneling: per-site rule editor
  let siteRules = [];

  function collectPackages() {
    return document.getElementById("splitPackages").value
      .split(/\r?\n/)
      .map((p) => p.trim())
      .filter(Boolean);
  }

  function escapeHtml(str) {
    return String(str).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  }

  function renderSiteRules(rules) {
    siteRules = Array.isArray(rules) ? rules : [];
    const container = document.getElementById("splitSiteRules");
    container.innerHTML = "";
    siteRules.forEach((rule, idx) => {
      const row = document.createElement("div");
      row.className = "split-rule";
      row.dataset.target = rule.target || "proxy";
      row.dataset.index = String(idx);
      // Matchers stay arrays; only textarea content is a joined string.
      const domains = [
        ...(rule.domainSuffix || []),
        ...(rule.domain || []).map((d) => `full:${d}`),
        ...(rule.domainKeyword || []).map((d) => `keyword:${d}`)
      ].join("\n");
      const port = (rule.port || []).join(", ");
      row.innerHTML = `
        <div class="split-rule-head">
          <span class="rule-label">Правило #${idx + 1}</span>
          <button type="button" class="rule-move" data-direction="-1" data-idx="${idx}" title="Выше">↑</button>
          <button type="button" class="rule-move" data-direction="1" data-idx="${idx}" title="Ниже">↓</button>
          <button type="button" class="rule-remove" data-idx="${idx}" title="Удалить правило">✕</button>
        </div>
        <div class="split-rule-fields">
          <div class="field">
            <label>Домены / суффиксы / ключевые слова (по одному на строку)</label>
            <textarea class="input-field" data-key="domains" rows="3" placeholder="example.com&#10;ads.net&#10;keyword:tracker">${escapeHtml(domains)}</textarea>
          </div>
          <div class="field">
            <label>Направление</label>
            <select class="input-field" data-key="target">
              <option value="proxy" ${rule.target !== "direct" && rule.target !== "reject" ? "selected" : ""}>Через VPN</option>
              <option value="direct" ${rule.target === "direct" ? "selected" : ""}>В обход (напрямую)</option>
              <option value="reject" ${rule.target === "reject" ? "selected" : ""}>Блокировать</option>
            </select>
          </div>
        </div>
        <div class="split-rule-fields" style="grid-template-columns: 1fr 1fr;">
          <div class="field">
            <label>Порты (через запятую, пусто = любые)</label>
            <input type="text" class="input-field" data-key="port" value="${escapeHtml(port)}" placeholder="443, 8443">
          </div>
          <div class="field">
            <label>Протокол (пусто = любые)</label>
            <input type="text" class="input-field" data-key="protocol" value="${escapeHtml((rule.protocol || []).join(", "))}" placeholder="http, tls, bittorrent">
          </div>
        </div>
        <div class="field"><label>IP или CIDR (через запятую)</label>
          <input class="input-field" data-key="ipCidr" value="${escapeHtml((rule.ipCidr || []).join(", "))}" placeholder="10.0.0.0/8"></div>
        <div class="rule-flags">
          <label><input type="checkbox" data-key="invert" ${rule.invert ? "checked" : ""}> Инвертировать (Xray: только одно IP/CIDR-условие)</label>
          <label><input type="checkbox" data-key="enabled" ${rule.enabled === false ? "" : "checked"}> Включено</label>
        </div>`;
      container.appendChild(row);
    });

    container.querySelectorAll(".rule-move").forEach((btn) => {
      btn.addEventListener("click", () => {
        siteRules = readSiteRules();
        const from = Number(btn.dataset.idx), to = from + Number(btn.dataset.direction);
        if (to >= 0 && to < siteRules.length) siteRules.splice(to, 0, siteRules.splice(from, 1)[0]);
        renderSiteRules(siteRules);
      });
    });
    container.querySelectorAll(".rule-remove").forEach((btn) => {
      btn.addEventListener("click", () => {
        const idx = parseInt(btn.dataset.idx, 10);
        siteRules = readSiteRules();
        siteRules.splice(idx, 1);
        renderSiteRules(siteRules);
      });
    });
  }

  function readSiteRules() {
    const rows = document.querySelectorAll("#splitSiteRules .split-rule");
    const out = [];
    rows.forEach((row) => {
      const get = (k) => row.querySelector(`[data-key="${k}"]`);
      const rawDomains = get("domains") ? get("domains").value : "";
      const rawPort = get("port") ? get("port").value : "";
      const rawProto = get("protocol") ? get("protocol").value : "";
      const lines = rawDomains.split(/\r?\n/).map((s) => s.trim()).filter(Boolean);
      const domainSuffix = [];
      const domain = [];
      const domainKeyword = [];
      lines.forEach((l) => {
        if (l.startsWith("keyword:")) domainKeyword.push(l.slice(8));
        else if (l.startsWith("full:")) domain.push(l.slice(5));
        else domainSuffix.push(l);
      });
      const original = siteRules[Number(row.dataset.index)] || {};
      const rule = {
        ...original,
        ipCidr: (get("ipCidr")?.value || "").split(/[,\s]+/).map(s => s.trim()).filter(Boolean),
        domainSuffix,
        domain,
        domainKeyword,
        port: rawPort.split(/[,\s]+/).map((s) => s.trim()).filter(Boolean),
        protocol: rawProto.split(/[,\s]+/).map((s) => s.trim().toLowerCase()).filter(Boolean),
        target: get("target") ? get("target").value : "proxy",
        invert: get("invert") ? get("invert").checked : false,
        enabled: get("enabled") ? get("enabled").checked : true
      };
      // Skip fully-empty rows
      if (!rule.domainSuffix.length && !rule.domain.length && !rule.domainKeyword.length &&
          !rule.port.length && !rule.protocol.length && !rule.ipCidr.length && !(rule.ruleSet || []).length) return;
      out.push(rule);
    });
    return out;
  }

  document.getElementById("btnAddSiteRule").addEventListener("click", () => {
    siteRules = readSiteRules();
    siteRules.push({ domainSuffix: [], domain: [], domainKeyword: [], port: [], protocol: [], target: "proxy", invert: false, enabled: true });
    renderSiteRules(siteRules);
  });

  // App (process) rules only exist in TUN mode — grey them out otherwise.
  function packagesNonEmpty() {
    const pkgs = document.getElementById("splitPackages");
    return Boolean(pkgs && String(pkgs.value).split(/\r?\n/).some((s) => s.trim()));
  }

  // Warn when the process list would be ignored (master toggle off, or the
  // "all" package policy which matches every process anyway).
  function updatePackagesUsageHint() {
    const hint = document.getElementById("packagesUnusedHint");
    if (!hint) return;
    const select = document.getElementById("settingTunnelMode");
    const mode = document.getElementById("settingPackageMode");
    const split = document.getElementById("settingSplitEnabled");
    const isTun = Boolean(select && select.value === "tun");
    const hasPackages = packagesNonEmpty();
    if (!isTun || !hasPackages) {
      hint.hidden = true;
    } else if (split && !split.checked) {
      hint.textContent = "Переключатель «Включить раздельное туннелирование» выше выключен — правила по приложениям не применятся. Включите его и сохраните настройки.";
      hint.hidden = false;
    } else if (mode && mode.value === "all") {
      hint.textContent = "Список применяется при политиках «Только выбранные» и «Все, кроме выбранных». При «Все приложения (без фильтра)» он не используется.";
      hint.hidden = false;
    } else {
      hint.hidden = true;
    }
  }

  function updateAppRuleAvailability() {
    const select = document.getElementById("settingTunnelMode");
    const isTun = select && select.value === "tun";
    const mode = document.getElementById("settingPackageMode");
    const pkgs = document.getElementById("splitPackages");
    if (mode) {
      mode.disabled = !isTun;
      mode.title = isTun ? "" : "Переключите режим подключения на TUN, чтобы задавать правила по приложениям";
    }
    if (pkgs) {
      pkgs.disabled = !isTun;
      pkgs.style.opacity = isTun ? "" : "0.5";
      pkgs.title = mode ? mode.title : "";
    }
    const pick = document.getElementById("btnPickApp");
    if (pick) {
      pick.disabled = !isTun;
      pick.title = mode ? mode.title : "";
    }
    const browse = document.getElementById("btnBrowseExe");
    if (browse && !browse.hidden) {
      browse.disabled = !isTun;
      browse.title = mode ? mode.title : "";
      browse.style.opacity = isTun ? "" : "0.5";
    }
    // The dimmed block is easy to miss: show a visible notice with a
    // one-click action instead of relying on tooltips.
    const notice = document.getElementById("appRulesTunNotice");
    if (notice) notice.hidden = Boolean(isTun);
    updatePackagesUsageHint();
  }

  document.getElementById("settingTunnelMode").addEventListener("change", updateAppRuleAvailability);
  document.getElementById("settingPackageMode").addEventListener("change", updatePackagesUsageHint);
  document.getElementById("splitPackages").addEventListener("input", updatePackagesUsageHint);
  document.getElementById("settingSplitEnabled").addEventListener("change", updatePackagesUsageHint);

  // One-click switch to TUN from the dimmed app-rules block. Also flips the
  // master split-tunneling toggle: with it off the app rules would be ignored
  // even in TUN mode, which users read as "не работает".
  const btnEnableTun = document.getElementById("btnEnableTun");
  if (btnEnableTun) btnEnableTun.addEventListener("click", () => {
    const select = document.getElementById("settingTunnelMode");
    const split = document.getElementById("settingSplitEnabled");
    if (!select) return;
    select.value = "tun";
    if (split && !split.checked) split.checked = true;
    updateAppRuleAvailability();
    notify("Режим TUN и раздельное туннелирование включены. Нажмите «Сохранить настройки», чтобы они применились при подключении.");
    if (select.scrollIntoView) select.scrollIntoView({ behavior: "smooth", block: "center" });
  });

  // ---- App picker: choose a process (.exe) for per-app rules ----
  const appPickerModal = document.getElementById("appPickerModal");
  const appPickerList = document.getElementById("appPickerList");
  const appPickerSearch = document.getElementById("appPickerSearch");
  let appsCatalog = null;

  function appendPackage(name) {
    const ta = document.getElementById("splitPackages");
    if (!ta || !name) return false;
    const lines = ta.value.split(/\r?\n/).map((s) => s.trim()).filter(Boolean);
    if (lines.some((l) => l.toLowerCase() === name.toLowerCase())) return false;
    lines.push(name);
    ta.value = lines.join("\n");
    // Programmatic set fires no `input` — refresh the "list is unused" hint.
    if (typeof updatePackagesUsageHint === "function") updatePackagesUsageHint();
    return true;
  }

  function renderAppPicker() {
    if (!appPickerList) return;
    const q = (appPickerSearch ? appPickerSearch.value : "").trim().toLowerCase();
    const match = (e) =>
      !q || e.name.toLowerCase().includes(q) || (e.display || "").toLowerCase().includes(q);
    const running = ((appsCatalog && appsCatalog.running) || []).filter(match);
    const installed = ((appsCatalog && appsCatalog.installed) || []).filter(match);
    const group = (title, items) => {
      if (!items.length) return "";
      let html = `<div class="modal-group">${title}</div>`;
      for (const e of items) {
        html += `<button type="button" class="modal-item" data-exe="${escapeHtml(e.name)}">
          <span class="modal-item-display">${escapeHtml(e.display || e.name)}</span>
          <span class="modal-item-name">${escapeHtml(e.name)}</span>
        </button>`;
      }
      return html;
    };
    let html = group("Запущены сейчас", running) + group("Установленные", installed);
    if (!html) {
      const off = appsCatalog && appsCatalog.available === false;
      html = `<div class="modal-empty">${
        off
          ? "Список недоступен на этой системе — введите имя процесса вручную."
          : "Ничего не найдено. Введите имя процесса вручную."
      }</div>`;
    }
    appPickerList.innerHTML = html;
    appPickerList.querySelectorAll(".modal-item").forEach((btn) => {
      btn.addEventListener("click", () => {
        if (appendPackage(btn.dataset.exe)) {
          btn.classList.add("picked");
          setTimeout(() => btn.classList.remove("picked"), 700);
        }
      });
    });
  }

  async function openAppPicker() {
    if (!appPickerModal) return;
    appPickerModal.hidden = false;
    if (appPickerSearch) appPickerSearch.value = "";
    if (!appsCatalog) {
      if (appPickerList) appPickerList.innerHTML = `<div class="modal-empty">Загрузка списка…</div>`;
      try {
        const res = await fetch("/api/apps");
        appsCatalog = await res.json();
      } catch (e) {
        appsCatalog = { available: false, running: [], installed: [] };
      }
    }
    renderAppPicker();
    if (appPickerSearch) appPickerSearch.focus();
  }

  const btnPickApp = document.getElementById("btnPickApp");
  if (btnPickApp) btnPickApp.addEventListener("click", openAppPicker);
  const appPickerClose = document.getElementById("appPickerClose");
  if (appPickerClose) appPickerClose.addEventListener("click", () => { appPickerModal.hidden = true; });
  if (appPickerModal) {
    appPickerModal.addEventListener("click", (e) => {
      if (e.target === appPickerModal) appPickerModal.hidden = true;
    });
  }
  if (appPickerSearch) appPickerSearch.addEventListener("input", renderAppPicker);
  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape" && appPickerModal && !appPickerModal.hidden) appPickerModal.hidden = true;
  });

  // Third-party (external) app: native .exe dialog inside the picker itself.
  // Only meaningful inside the Electron shell — hidden in a plain browser.
  const appPickerBrowse = document.getElementById("appPickerBrowse");
  const appPickerBrowseWrap = document.getElementById("appPickerBrowseWrap");
  if (appPickerBrowse) {
    const hasNative = Boolean(window.happVpnNative && typeof window.happVpnNative.chooseExe === "function");
    if (appPickerBrowseWrap) appPickerBrowseWrap.hidden = !hasNative;
    if (hasNative) {
      appPickerBrowse.addEventListener("click", async () => {
        try {
          const exe = await window.happVpnNative.chooseExe();
          if (!exe) return; // dialog canceled
          if (appendPackage(exe)) {
            notify(`Добавлено: ${exe}`);
          } else {
            notify(`${exe} уже в списке правил`);
          }
          appPickerBrowse.classList.add("picked");
          setTimeout(() => appPickerBrowse.classList.remove("picked"), 700);
        } catch (e) {
          console.error("chooseExe failed:", e);
          notify("Не удалось открыть диалог выбора файла", "error");
        }
      });
    }
  }

  // Native .exe chooser — only exists inside the Electron desktop shell.
  const btnBrowseExe = document.getElementById("btnBrowseExe");
  if (btnBrowseExe) {
    if (window.happVpnNative && typeof window.happVpnNative.chooseExe === "function") {
      btnBrowseExe.hidden = false;
    }
    btnBrowseExe.addEventListener("click", async () => {
      try {
        const exe = await window.happVpnNative.chooseExe();
        if (exe) appendPackage(exe);
      } catch (e) {
        console.error("chooseExe failed:", e);
      }
    });
  }

  // Settings
  async function loadSettings() {
    try {
      const res = await fetch("/api/settings");
      const s = await res.json();

      document.getElementById("settingRoutingMode").value = s.routingMode || "bypass_private";
      document.getElementById("settingTunnelMode").value = s.tunnelMode || "system_proxy";
      document.getElementById("settingSplitEnabled").checked = Boolean(s.splitTunnelEnabled);
      document.getElementById("settingPackageMode").value = s.packageMode || "all";
      document.getElementById("settingSplitDefault").value = s.splitTunnelDefault || "proxy";
      document.getElementById("splitPackages").value = Array.isArray(s.packages) ? s.packages.join("\n") : "";
      renderSiteRules(Array.isArray(s.routeRules) ? s.routeRules : []);
      document.getElementById("settingRemoteDns").value = s.remoteDns || "1.1.1.1";
      document.getElementById("settingBootstrapDns").value = s.bootstrapDns || "1.1.1.1";
      document.getElementById("settingFakeIp").checked = Boolean(s.fakeIpEnabled);
      document.getElementById("settingSniff").checked = Boolean(s.sniffEnabled);
      document.getElementById("settingElevateOnStart").checked = Boolean(s.elevateOnStart);
      document.getElementById("settingHttpShare").checked = Boolean(s.httpShareEnabled);
      document.getElementById("settingHttpPort").value = s.httpSharePort || 8888;
      document.getElementById("settingSocksShare").checked = Boolean(s.socksShareEnabled);
      document.getElementById("settingSocksPort").value = s.socksSharePort || 1080;
      document.getElementById("settingShareBind").checked = Boolean(s.shareBindAllInterfaces);
      document.getElementById("settingDeviceId").value = s.deviceId || "configvpn-shared-device";
      updateAppRuleAvailability();
    } catch (e) {
      console.error("Failed to load settings:", e);
    }
  }

  document.getElementById("btnResetDeviceId").addEventListener("click", () => {
    document.getElementById("settingDeviceId").value = "configvpn-shared-device";
  });

  document.getElementById("btnSaveSettings").addEventListener("click", async () => {
    const payload = {
      routingMode: document.getElementById("settingRoutingMode").value,
      tunnelMode: document.getElementById("settingTunnelMode").value,
      splitTunnelEnabled: document.getElementById("settingSplitEnabled").checked,
      packageMode: document.getElementById("settingPackageMode").value,
      splitTunnelDefault: document.getElementById("settingSplitDefault").value,
      packages: collectPackages(),
      routeRules: readSiteRules(),
      remoteDns: document.getElementById("settingRemoteDns").value.trim(),
      bootstrapDns: document.getElementById("settingBootstrapDns").value.trim(),
      fakeIpEnabled: document.getElementById("settingFakeIp").checked,
      sniffEnabled: document.getElementById("settingSniff").checked,
      elevateOnStart: document.getElementById("settingElevateOnStart").checked,
      httpShareEnabled: document.getElementById("settingHttpShare").checked,
      httpSharePort: parseInt(document.getElementById("settingHttpPort").value, 10),
      socksShareEnabled: document.getElementById("settingSocksShare").checked,
      socksSharePort: parseInt(document.getElementById("settingSocksPort").value, 10),
      shareBindAllInterfaces: document.getElementById("settingShareBind").checked,
      deviceId: document.getElementById("settingDeviceId").value.trim()
    };

    try {
      const res = await fetch("/api/settings", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload)
      });
      if (!res.ok) throw new Error("Ошибка сохранения");
      notify("Настройки успешно сохранены!");
      showTab("main");
    } catch (e) {
      notify(e.message, "error");
    }
  });

  // ---- Formatting helpers ----
  function formatSpeed(bytesPerSecond) {
    const bps = Number(bytesPerSecond) || 0;
    if (bps < 0) return "0.0 KB/s";
    if (bps >= 1024 * 1024) return `${(bps / 1024 / 1024).toFixed(1)} MB/s`;
    return `${(bps / 1024).toFixed(1)} KB/s`;
  }

  function formatBytes(bytes) {
    const units = ["B", "KB", "MB", "GB", "TB"];
    let value = Number(bytes) || 0;
    let unit = 0;
    while (value >= 1024 && unit < units.length - 1) { value /= 1024; unit++; }
    return `${value.toFixed(unit === 0 ? 0 : 1)} ${units[unit]}`;
  }

  function formatQuota(bytes) {
    const gb = (Number(bytes) || 0) / (1024 * 1024 * 1024);
    if (gb >= 100) return `${Math.round(gb)} GB`;
    return `${gb.toFixed(1)} GB`;
  }

  // ---- Connection status ----
  const STATUS_LABELS = {
    DISCONNECTED: "ОТКЛЮЧЕНО",
    STARTING: "ПОДКЛЮЧЕНИЕ…",
    CONNECTED: "ПОДКЛЮЧЕНО",
    STOPPING: "ОТКЛЮЧЕНИЕ…"
  };

  function updateStatusUi(state) {
    currentStatus.state = state;
    connectionCard.className = `card connection-card state-${String(state || "DISCONNECTED")}`;
    statusLabel.textContent = STATUS_LABELS[state] || state;
    const busy = state === "STARTING" || state === "STOPPING";
    btnConnect.disabled = busy;
    btnConnect.title = busy ? "Подождите: идёт смена состояния" : "Включить / Выключить VPN";
  }

  function updateActiveNodeInfo(data) {
    const profile = (data && data.selectedProfile) || profiles.find(p => p.id === (data && data.activeProfileId)) || currentProfile();
    const tag = (data && (data.activeNodeTag || data.selectedNodeTag)) || null;
    if (currentStatus.state === "CONNECTED") {
      activeNodeInfo.textContent = tag ? `${tag} — подключено` : "Подключено";
    } else if (profile && tag) {
      activeNodeInfo.textContent = `${profile.name} · ${tag}`;
    } else if (profile) {
      activeNodeInfo.textContent = `${profile.name} · выберите узел`;
    } else {
      activeNodeInfo.textContent = "Выберите узел для подключения";
    }
  }

  async function refreshStatus() {
    try {
      const res = await fetch("/api/status");
      const data = await res.json();
      const fallbackNow = Boolean(data.proxyFallback && data.state === "CONNECTED");
      if (fallbackNow && !currentStatus.proxyFallback) {
        notify("TUN поднять не удалось — подключено через системный прокси (политика приложений не применяется). Для возврата TUN запустите приложение с правами администратора.", "error");
      }
      currentStatus = {
        ...currentStatus,
        state: data.state || "DISCONNECTED",
        activeProfileId: data.activeProfileId ?? null,
        activeNodeTag: data.activeNodeTag ?? null,
        activeNodeKey: data.activeNodeKey ?? null,
        traffic: data.traffic || currentStatus.traffic,
        sessionTotal: data.sessionTotal || currentStatus.sessionTotal,
        proxyFallback: fallbackNow
      };
      updateStatusUi(currentStatus.state);
      updateActiveNodeInfo(data);
    } catch (e) {
      console.error("Failed to fetch status:", e);
    }
  }

  // ---- Profiles & nodes ----
  let selectedId = null;
  let selectedGroupKey = null;
  // Exact address chosen inside a group (nodeIdentityKey). When set, connect
  // uses that address verbatim; otherwise the group resolves by ping (auto).
  let selectedAddressKey = null;
  // Groups expanded to show every address (Set of group keys).
  const expandedGroups = new Set();

  function delayOfNode(node) {
    const d = nodePingsByKey[nodeIdentityKey(node)];
    return typeof d === "number" ? d : null;
  }

  function bestNodeOf(group) {
    return selectNodeInGroup(group, delayOfNode);
  }

  function currentProfile() {
    return profiles.find(p => p.id === selectedId) || profiles[0] || null;
  }

  function renderProfiles() {
    profileSelector.innerHTML = "";
    profiles.forEach((p) => {
      const opt = document.createElement("option");
      opt.value = p.id;
      opt.textContent = p.name;
      if (p.id === selectedId) opt.selected = true;
      profileSelector.appendChild(opt);
    });

    const profile = currentProfile();
    const quotaContainer = document.getElementById("quotaContainer");
    if (!profile) {
      quotaContainer.style.display = "none";
      return;
    }
    const used = Number(profile.downloadBytes || 0) + Number(profile.uploadBytes || 0);
    const total = Number(profile.totalBytes || 0);
    if (total > 0) {
      quotaContainer.style.display = "";
      quotaUsedLabel.textContent = `Трафик: ${formatQuota(used)} / ${formatQuota(total)}`;
      quotaProgressFill.style.width = `${Math.min(100, Math.round((used / total) * 100))}%`;
    } else {
      quotaContainer.style.display = "none";
    }
    if (profile.expireAt) {
      const d = new Date(Number(profile.expireAt) * 1000);
      quotaExpireLabel.textContent = `Истекает: ${d.toLocaleDateString("ru-RU")}`;
    } else {
      quotaExpireLabel.textContent = "Истекает: —";
    }
  }

  function pingClassOf(delay) {
    if (typeof delay !== "number") return "ping-none";
    if (delay < 0) return "ping-none";
    if (delay <= 120) return "ping-fast";
    if (delay <= 350) return "ping-medium";
    return "ping-slow";
  }

  function pingTextOf(delay) {
    if (typeof delay !== "number") return "—";
    if (delay < 0) return "н/д";
    return `${delay} ms`;
  }

  // Reachable < untested < unreachable; ties keep natural name order.
  function sortGroupsForDisplay(groups) {
    const rankOf = (group) => {
      const node = bestNodeOf(group);
      const delay = node ? delayOfNode(node) : null;
      if (typeof delay === "number" && delay >= 0) return delay;
      if (typeof delay === "number" && delay < 0) return Number.MAX_SAFE_INTEGER;
      return Number.MAX_SAFE_INTEGER - 1;
    };
    const byName = (a, b) => a.displayName.localeCompare(b.displayName, undefined, { numeric: true });
    if (currentSort === "name") return [...groups].sort(byName);
    if (currentSort === "ping") return [...groups].sort((a, b) => (rankOf(a) - rankOf(b)) || byName(a, b));
    return [...groups];
  }

  function renderNodes() {
    const profile = currentProfile();
    const groups = sortGroupsForDisplay(groupNodes((profile && profile.nodes) || []));
    nodesCount.textContent = String(groups.length);
    nodesList.innerHTML = "";

    if (!profile) {
      nodesList.innerHTML = `<div class="modal-empty">Добавьте профиль через меню «+» в шапке.</div>`;
      return;
    }
    if (groups.length === 0) {
      nodesList.innerHTML = `<div class="modal-empty">В профиле нет серверов. Обновите подписку или добавьте узел вручную.</div>`;
      return;
    }

    const trashSvg = `<svg viewBox="0 0 24 24" width="16" height="16" stroke="currentColor" stroke-width="2" fill="none" stroke-linecap="round" stroke-linejoin="round"><polyline points="3 6 5 6 21 6"></polyline><path d="M19 6l-1 14H6L5 6"></path><path d="M10 11v6M14 11v6"></path><path d="M9 6V4h6v2"></path></svg>`;
    const shareSvg = `<svg viewBox="0 0 24 24" width="16" height="16" stroke="currentColor" stroke-width="2" fill="none"><path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71"></path><path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71"></path></svg>`;

    groups.forEach((group) => {
      const best = bestNodeOf(group);
      const delay = best ? delayOfNode(best) : null;
      const type = String((best && best.type) || "").toLowerCase();
      const pillClass = ["vless", "vmess", "trojan", "shadowsocks"].includes(type) ? `pill-${type}` : "pill-extra";
      const exactInGroup = Boolean(selectedAddressKey && group.nodes.some((n) => nodeIdentityKey(n) === selectedAddressKey));
      const isSelected = group.key === selectedGroupKey && !exactInGroup;
      const tag = group.displayName;
      const bestHost = best ? `${best.server}:${best.serverPort}` : "";
      const multi = group.nodes.length > 1;

      const card = document.createElement("div");
      card.className = "node-card" + (isSelected ? " selected" : "");
      card.innerHTML = `
        <div class="node-left">
          <div class="node-radio"><div class="node-radio-inner"></div></div>
          <div class="node-details">
            <div class="node-name">${escapeHtml(tag)}</div>
            <div class="node-tags">
              <span class="pill ${pillClass}">${escapeHtml(type || "node")}</span>
              ${multi ? `<span class="pill pill-extra">адресов: ${group.nodes.length}</span>` : ""}
              ${bestHost && bestHost !== tag ? `<span class="pill pill-extra">${escapeHtml(bestHost)}</span>` : ""}
            </div>
          </div>
        </div>
        <div class="node-right">
          ${multi ? `<button type="button" class="btn-icon node-expand" title="Показать все адреса узла">${expandedGroups.has(group.key) ? "▴" : "▾"}</button>` : ""}
          <div class="ping-control">
            <button type="button" class="ping-symbol-button ping-node-button ${pingClassOf(delay)}" title="Проверить задержку сервера">
              <img class="ping-symbol" src="assets/ping-symbol.png" alt="">
              <span class="sr-only">Проверить задержку</span>
            </button>
            <span class="ping-result ${pingClassOf(delay)}">${escapeHtml(pingTextOf(delay))}</span>
          </div>
          <button type="button" class="btn-icon btn-share-node" title="Ссылка на узел (share link)">${shareSvg}</button>
          <button type="button" class="btn-icon btn-icon-danger btn-delete-node" title="Удалить сервер">${trashSvg}</button>
        </div>`;
      nodesList.appendChild(card);

      card.addEventListener("click", () => selectGroup(group));
      card.querySelector(".ping-node-button").addEventListener("click", (e) => {
        e.stopPropagation();
        pingGroup(group);
      });
      const expandBtn = card.querySelector(".node-expand");
      if (expandBtn) expandBtn.addEventListener("click", (e) => {
        e.stopPropagation();
        toggleGroupExpanded(group.key);
      });
      card.querySelector(".btn-share-node").addEventListener("click", (e) => {
        e.stopPropagation();
        shareNode(group);
      });
      card.querySelector(".btn-delete-node").addEventListener("click", (e) => {
        e.stopPropagation();
        requestDeleteNode(profile, group);
      });

      // Expanded group: every address on its own row — panels often collapse
      // many servers under one name (e.g. «Авто»), hiding the rest.
      if (multi && expandedGroups.has(group.key)) {
        const rowsWrap = document.createElement("div");
        rowsWrap.className = "node-addr-list";
        group.nodes.forEach((node) => {
          const key = nodeIdentityKey(node);
          const nodeDelay = nodePingsByKey[key];
          const row = document.createElement("div");
          row.className = "node-addr-row" + (key === selectedAddressKey ? " selected" : "");
          row.innerHTML = `
            <span class="node-addr-host">${escapeHtml(`${node.server}:${node.serverPort}`)}</span>
            <span class="ping-result ${pingClassOf(nodeDelay)}">${escapeHtml(pingTextOf(nodeDelay))}</span>`;
          row.title = "Выбрать этот адрес для подключения";
          row.addEventListener("click", (e) => {
            e.stopPropagation();
            selectExactAddress(group, node);
          });
          rowsWrap.appendChild(row);
        });
        nodesList.appendChild(rowsWrap);
      }
    });
  }

  function toggleGroupExpanded(key) {
    if (expandedGroups.has(key)) expandedGroups.delete(key);
    else expandedGroups.add(key);
    renderNodes();
  }

  async function selectExactAddress(group, node) {
    selectedGroupKey = group.key;
    selectedAddressKey = nodeIdentityKey(node);
    const profile = currentProfile();
    try {
      await fetch("/api/profiles/select", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ id: profile.id, nodeTag: group.displayName, nodeKey: selectedAddressKey })
      });
    } catch {}
    renderNodes();
    updateActiveNodeInfo({ selectedProfile: profile, selectedNodeTag: group.displayName });
  }

  async function selectGroup(group) {
    selectedGroupKey = group.key;
    selectedAddressKey = null; // card click = auto (best by ping)
    const profile = currentProfile();
    const node = bestNodeOf(group);
    try {
      await fetch("/api/profiles/select", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ id: profile.id, nodeTag: group.displayName, nodeKey: node ? nodeIdentityKey(node) : null })
      });
    } catch {}
    renderNodes();
    updateActiveNodeInfo({ selectedProfile: profile, selectedNodeTag: group.displayName });
  }

  async function loadProfiles() {
    try {
      const res = await fetch("/api/profiles");
      const data = await res.json();
      profiles = Array.isArray(data.profiles) ? data.profiles : [];
      selectedId = data.selectedId || (profiles[0] && profiles[0].id) || null;
      selectedGroupKey = null;
      selectedAddressKey = null; // default to auto after reload
      const profile = currentProfile();
      if (profile) {
        const byKey = (profile.nodes || []).find(n => n && nodeIdentityKey(n) === data.selectedNodeKey);
        if (byKey) {
          selectedGroupKey = nodeGroupKey(byKey);
        } else if (data.selectedNodeTag) {
          selectedGroupKey = normalizeName(data.selectedNodeTag);
        }
      }
      renderProfiles();
      renderNodes();
      updateActiveNodeInfo(data);
    } catch (e) {
      console.error("Failed to load profiles:", e);
    }
  }

  // Refresh every subscription profile; silent on network errors (offline panel).
  async function autoRefreshAllSubscriptions() {
    const subs = profiles.filter(p => p.type === "subscription" && p.subscriptionUrl);
    for (const p of subs) {
      try {
        await fetch(`/api/profiles/${p.id}/refresh`, { method: "POST" });
      } catch {}
    }
    await loadProfiles();
  }

  // ---- Per-node actions ----
  // Pings every address of the group (up to 12) so the expanded rows and the
  // auto-select both have fresh data; re-renders after each result.
  async function pingGroup(group) {
    const targets = group.nodes.slice(0, 12);
    if (!targets.length) return;
    for (const node of targets) {
      const key = nodeIdentityKey(node);
      try {
        const res = await fetch("/api/nodes/ping", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ server: node.server, port: node.serverPort })
        });
        const data = await res.json();
        nodePingsByKey[key] = typeof data.delay === "number" ? data.delay : -1;
      } catch {
        nodePingsByKey[key] = -1;
      }
      (currentProfile().nodes || []).forEach((n) => {
        if (nodeIdentityKey(n) === key) nodePingsByKey[key] = nodePingsByKey[key];
      });
      renderNodes();
    }
  }

  btnPingAll.addEventListener("click", async () => {
    const profile = currentProfile();
    if (!profile || !(profile.nodes || []).length) {
      notify("Нет серверов для проверки", "error");
      return;
    }
    btnPingAll.disabled = true;
    try {
      const res = await fetch(`/api/profiles/${profile.id}/ping-all`, { method: "POST" });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || "Ошибка проверки");
      (data.nodeResults || []).forEach((r) => {
        if (r && r.nodeKey) nodePingsByKey[r.nodeKey] = r.delay;
      });
      renderNodes();
    } catch (e) {
      notify(e.message, "error");
    } finally {
      btnPingAll.disabled = false;
    }
  });

  async function shareNode(group) {
    const node = bestNodeOf(group);
    if (!node) return;
    try {
      const res = await fetch("/api/nodes/share-link", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ node })
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || "Ошибка экспорта");
      document.getElementById("shareLinkInput").value = data.link || "";
      openModal(modalShare);
    } catch (e) {
      notify(e.message, "error");
    }
  }

  document.getElementById("btnCloseModalShare").addEventListener("click", () => closeModal(modalShare));

  function requestDeleteNode(profile, group) {
    const node = bestNodeOf(group);
    if (!node) return;
    const multi = group.nodes.length > 1
      ? " Это один из нескольких адресов узла, остальные останутся."
      : "";
    openDeleteModal(
      "Удалить сервер?",
      `${node.server}:${node.serverPort} будет удалён из профиля «${profile.name}».${multi}`,
      { type: "node", profileId: profile.id, node }
    );
  }

  // ---- Delete confirmation modal ----
  function openDeleteModal(title, message, job) {
    deleteModalTitle.textContent = title;
    deleteModalMessage.textContent = message;
    pendingDelete = job;
    openModal(modalDelete);
  }

  document.getElementById("btnCloseModalDelete").addEventListener("click", () => closeModal(modalDelete));
  document.getElementById("btnCancelDelete").addEventListener("click", () => closeModal(modalDelete));

  btnConfirmDelete.addEventListener("click", async () => {
    const job = pendingDelete;
    pendingDelete = null;
    closeModal(modalDelete);
    if (!job) return;
    try {
      if (job.type === "profile") {
        const res = await fetch(`/api/profiles/${job.profileId}`, { method: "DELETE" });
        const data = await res.json();
        if (!res.ok) throw new Error(data.error || "Ошибка удаления");
        notify("Профиль удалён");
      } else if (job.type === "node") {
        const res = await fetch(`/api/profiles/${job.profileId}/nodes`, {
          method: "DELETE",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ node: job.node })
        });
        const data = await res.json();
        if (!res.ok) throw new Error(data.error || "Ошибка удаления");
        notify(data.disconnected ? "Сервер удалён, подключение остановлено" : "Сервер удалён");
      }
      await refreshStatus();
      await loadProfiles();
    } catch (e) {
      notify(e.message, "error");
    }
  });

  // ---- Profile toolbar ----
  profileSelector.addEventListener("change", async () => {
    selectedId = profileSelector.value;
    selectedGroupKey = null;
    try {
      await fetch("/api/profiles/select", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ id: selectedId })
      });
    } catch {}
    renderProfiles();
    renderNodes();
  });

  btnRefreshSub.addEventListener("click", async () => {
    const profile = currentProfile();
    if (!profile) return;
    if (profile.type !== "subscription" || !profile.subscriptionUrl) {
      notify("Обновление доступно только для профилей-подписок", "error");
      return;
    }
    btnRefreshSub.disabled = true;
    try {
      const res = await fetch(`/api/profiles/${profile.id}/refresh`, { method: "POST" });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || "Ошибка обновления");
      notify(`Подписка обновлена: серверов ${data.nodeCount ?? "?"}`);
      await refreshStatus();
      await loadProfiles();
    } catch (e) {
      notify(e.message, "error");
    } finally {
      btnRefreshSub.disabled = false;
    }
  });

  btnExportProfile.addEventListener("click", async () => {
    const profile = currentProfile();
    if (!profile) {
      notify("Нет профиля для экспорта", "error");
      return;
    }
    try {
      const links = [];
      for (const node of profile.nodes || []) {
        try {
          const res = await fetch("/api/nodes/share-link", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ node })
          });
          const data = await res.json();
          if (data.link) links.push(data.link);
        } catch {}
      }
      const text = links.length ? links.join("\n") : JSON.stringify(profile, null, 2);
      await navigator.clipboard.writeText(text);
      notify("Профиль скопирован в буфер обмена");
    } catch (e) {
      notify("Не удалось экспортировать профиль: " + e.message, "error");
    }
  });

  btnDeleteProfile.addEventListener("click", () => {
    const profile = currentProfile();
    if (!profile) {
      notify("Нет профиля для удаления", "error");
      return;
    }
    openDeleteModal(
      "Удалить профиль?",
      `Профиль «${profile.name}» и все его серверы будут удалены.`,
      { type: "profile", profileId: profile.id }
    );
  });

  // ---- Connect / disconnect ----
  btnConnect.addEventListener("click", async () => {
    if (currentStatus.state === "STARTING" || currentStatus.state === "STOPPING") return;
    try {
      if (currentStatus.state === "CONNECTED") {
        updateStatusUi("STOPPING");
        const res = await fetch("/api/disconnect", { method: "POST" });
        const data = await res.json();
        if (!res.ok) throw new Error(data.error || "Ошибка отключения");
        await refreshStatus();
      } else {
        const profile = currentProfile();
        if (!profile || !(profile.nodes || []).length) {
          notify("Добавьте профиль и выберите узел", "error");
          return;
        }
        const groups = groupNodes(profile.nodes || []);
        const group = groups.find(g => g.key === selectedGroupKey) || groups[0];
        // An explicitly picked address connects verbatim (no ping override);
        // an auto-selected group resolves to the best address by ping.
        const exactNode = selectedAddressKey
          ? group.nodes.find(n => nodeIdentityKey(n) === selectedAddressKey) || null
          : null;
        const node = exactNode || bestNodeOf(group);
        updateStatusUi("STARTING");
        const res = await fetch("/api/connect", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(exactNode
            ? { profileId: profile.id, nodeTag: group.displayName, nodeKey: nodeIdentityKey(exactNode) }
            : {
                profileId: profile.id,
                nodeTag: group.displayName,
                nodeKey: node ? nodeIdentityKey(node) : null,
                nodePings: nodePingsByKey
              })
        });
        const data = await res.json();
        if (!res.ok) throw new Error(data.error || "Ошибка подключения");
        await refreshStatus();
        notify(`Подключено: ${data.selectedServer || group.displayName}`);
      }
    } catch (e) {
      notify(e.message, "error");
      await refreshStatus();
    }
  });

  // ---- Sort chips ----
  sortChips.forEach((chip) => {
    chip.addEventListener("click", () => {
      currentSort = chip.dataset.sort || "default";
      sortChips.forEach((c) => c.classList.toggle("active", c === chip));
      renderNodes();
    });
  });

  // ---- Add subscription / manual node / JSON import ----
  function buildManualLink(protocol, name, server, port, credential, pbk) {
    const label = encodeURIComponent(name || `${protocol} ${server}:${port}`);
    if (protocol === "vless") {
      const q = new URLSearchParams();
      q.set("encryption", "none");
      if (pbk) {
        q.set("security", "reality");
        q.set("pbk", pbk);
        q.set("fp", "chrome");
        q.set("flow", "xtls-rprx-vision");
      }
      return `vless://${encodeURIComponent(credential)}@${server}:${port}?${q.toString()}#${label}`;
    }
    if (protocol === "trojan") {
      const q = new URLSearchParams();
      q.set("encryption", "none");
      if (pbk) {
        q.set("security", "reality");
        q.set("pbk", pbk);
        q.set("fp", "chrome");
      } else {
        q.set("security", "tls");
      }
      return `trojan://${encodeURIComponent(credential)}@${server}:${port}?${q.toString()}#${label}`;
    }
    if (protocol === "vmess") {
      const payload = {
        v: "2",
        ps: name || `vmess ${server}:${port}`,
        add: server,
        port: String(port),
        id: credential,
        aid: "0",
        scy: "auto",
        net: "tcp",
        type: "none",
        security: ""
      };
      return `vmess://${btoa(JSON.stringify(payload))}`;
    }
    if (protocol === "hysteria2") return `hy2://${encodeURIComponent(credential)}@${server}:${port}#${label}`;
    if (["http", "https", "socks5"].includes(protocol)) {
      const auth = credential.split(":");
      return `${protocol}://${credential ? `${encodeURIComponent(auth.shift())}:${encodeURIComponent(auth.join(":"))}@` : ""}${server}:${port}#${label}`;
    }
    // shadowsocks: ss://base64(method:password)@host:port#name
    const userInfo = btoa(`aes-128-gcm:${credential}`);
    return `ss://${userInfo}@${server}:${port}#${label}`;
  }

  document.getElementById("btnConfirmSub").addEventListener("click", async () => {
    const name = document.getElementById("subNameInput").value.trim();
    const url = document.getElementById("subUrlInput").value.trim();
    try {
      const res = await fetch("/api/profiles", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ name, url })
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || "Ошибка добавления");
      notify("Подписка добавлена!");
      closeModal(modalSub);
      document.getElementById("subNameInput").value = "";
      document.getElementById("subUrlInput").value = "";
      await loadProfiles();
    } catch (e) {
      notify(e.message, "error");
    }
  });

  document.getElementById("btnConfirmManual").addEventListener("click", async () => {
    const protocol = document.getElementById("manualProtocol").value;
    const name = document.getElementById("manualName").value.trim();
    const server = document.getElementById("manualServer").value.trim();
    const port = parseInt(document.getElementById("manualPort").value, 10);
    const credential = document.getElementById("manualAuth").value.trim();
    const pbk = document.getElementById("manualPbk").value.trim();
    try {
      if (!server) throw new Error("Укажите адрес сервера");
      if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error("Укажите корректный порт (1–65535)");
      if (!credential && !["http", "https", "socks5"].includes(protocol)) throw new Error("Укажите UUID или пароль");
      const link = buildManualLink(protocol, name, server, port, credential, pbk);
      const res = await fetch("/api/profiles", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ name: name || "Ручной узел", rawText: link })
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || "Ошибка добавления узла");
      notify("Узел добавлен!");
      closeModal(modalManual);
      document.getElementById("manualName").value = "";
      document.getElementById("manualServer").value = "";
      document.getElementById("manualPort").value = "443";
      document.getElementById("manualAuth").value = "";
      document.getElementById("manualPbk").value = "";
      await loadProfiles();
    } catch (e) {
      notify(e.message, "error");
    }
  });

  document.getElementById("btnConfirmJson").addEventListener("click", async () => {
    const rawText = document.getElementById("jsonArea").value.trim();
    if (!rawText) {
      notify("Поле импорта пустое", "error");
      return;
    }
    try {
      const res = await fetch("/api/profiles", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ rawText })
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || "Ошибка импорта");
      notify("Импорт выполнен!");
      closeModal(modalJson);
      document.getElementById("jsonArea").value = "";
      await loadProfiles();
    } catch (e) {
      notify(e.message, "error");
    }
  });

  // Logs
  document.addEventListener("happvpn:logs-dirty", () => { void fetchLogs(); });
  async function fetchLogs() {
    try {
      const res = await fetch("/api/logs");
      const logs = await res.json();
      const consoleEl = document.getElementById("logsConsole");
      consoleEl.innerHTML = "";
      logs.forEach((log) => {
        const line = document.createElement("div");
        line.className = "log-line";
        line.innerHTML = `<span class="log-time">[${log.time}]</span><span class="log-level-${log.level}">${log.message}</span>`;
        consoleEl.appendChild(line);
      });
      consoleEl.scrollTop = consoleEl.scrollHeight;
    } catch (e) {
      console.error("Failed to fetch logs:", e);
    }
  }

  document.getElementById("btnClearLogs").addEventListener("click", async () => {
    await fetch("/api/logs/clear", { method: "POST" });
    document.getElementById("logsConsole").innerHTML = "";
  });

  document.getElementById("btnCopyLogs").addEventListener("click", () => {
    const text = document.getElementById("logsConsole").innerText;
    navigator.clipboard.writeText(text).then(() => notify("Логи скопированы в буфер!"));
  });

  // Live WebSocket
  function connectWs() {
    const protocol = window.location.protocol === "https:" ? "wss:" : "ws:";
    const wsUrl = `${protocol}//${window.location.host}/ws/live`;
    const socket = new WebSocket(wsUrl);

    socket.onmessage = (event) => {
      try {
        const data = JSON.parse(event.data);
        if (data.type === "telemetry") {
          if (data.state && data.state !== currentStatus.state) {
            updateStatusUi(data.state);
          }
          if (data.traffic) {
            speedDown.textContent = formatSpeed(data.traffic.down);
            speedUp.textContent = formatSpeed(data.traffic.up);
          }
          if (data.sessionTotal) {
            const total = (data.sessionTotal.download || 0) + (data.sessionTotal.upload || 0);
            sessionData.textContent = formatBytes(total);
          }
        }
      } catch {}
    };

    socket.onclose = () => {
      setTimeout(connectWs, 3000);
    };
  }

  // Init: status + profiles now, subscriptions at startup and hourly.
  void (async () => {
    await refreshStatus();
    await loadProfiles();
    await autoRefreshAllSubscriptions();
    setInterval(refreshStatus, 5000);
    setInterval(autoRefreshAllSubscriptions, 60 * 60 * 1000);
  })();
  connectWs();
});
