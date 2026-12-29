const TOKEN_KEY = "sanka_admin_access";
const REFRESH_KEY = "sanka_admin_refresh";
const USER_KEY = "sanka_admin_user";

let state = {
  accessToken: sessionStorage.getItem(TOKEN_KEY) || "",
  refreshToken: sessionStorage.getItem(REFRESH_KEY) || "",
  me: JSON.parse(sessionStorage.getItem(USER_KEY) || "null"),
  tab: "overview",
  overview: null,
  users: [],
  invites: [],
  logs: [],
  retentionDays: 30,
  logFilter: "",
  userFilter: "all",
  userQuery: "",
  userSortBy: "joined",
  userSortDir: "desc",
  userPage: 1,
  detailUserId: null,
  lastInvite: null,
  planTarget: null,
  resetPwTarget: null,
  deleteTarget: null,
  settingsDirty: false,
  retentionDirty: false,
  autoRefreshTimer: null,
  dirtyTabs: new Set(),
  chartSig: "",
  planSig: ""
};

const $ = (id) => document.getElementById(id);
const content = document.querySelector(".content");
const tabs = { overview: "Overview", users: "Users", invites: "Invites", logs: "Activity logs", system: "System" };
let refreshId = 0;

// WebKit doesn't focus clicked buttons, so the dialog otherwise has no return target.
document.addEventListener("click", event => {
  event.target.closest('button[aria-haspopup="dialog"]')?.focus({ preventScroll: true });
}, true);

document.querySelectorAll("dialog").forEach(dialog => {
  const error = document.createElement("p");
  error.className = "error-banner";
  error.setAttribute("role", "alert");
  dialog.querySelector(".modal-card").append(error);
  dialog.addEventListener("close", () => error.textContent = "");
  dialog.querySelector("[data-close]").addEventListener("click", () => dialog.close());
  dialog.addEventListener("click", event => {
    if (event.target === dialog) dialog.close();
  });
});

document.addEventListener("keydown", event => {
  if (event.key === "/" && state.tab === "users" && !document.querySelector("dialog[open]") &&
      !["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement?.tagName || "")) {
    event.preventDefault();
    $("userSearch").focus();
  }
});

// Browsers shrink large photos to tiny avatars in one pass, which aliases on 1x screens.
// Halve the image step by step on a canvas down to the exact device-pixel size instead.
const smoothAvatars = new Map();
function avatarKey(img) {
  const px = Math.round(img.getBoundingClientRect().width * (devicePixelRatio || 1));
  return px > 0 ? `${img.dataset.src || img.src}@${px}` : "";
}
function smoothAvatar(img) {
  if (img.dataset.smoothed) return;
  const key = avatarKey(img);
  if (!key) return;
  const cached = smoothAvatars.get(key);
  if (cached) {
    img.dataset.src ||= img.src;
    img.dataset.smoothed = "1";
    img.src = cached;
    return;
  }
  const target = Number(key.split("@").pop());
  let w = img.naturalWidth, h = img.naturalHeight;
  if (!w || !h || Math.min(w, h) <= target * 1.5) return;
  try {
    const side = Math.min(w, h);
    let canvas = document.createElement("canvas");
    canvas.width = canvas.height = side;
    let ctx = canvas.getContext("2d");
    ctx.drawImage(img, (w - side) / 2, (h - side) / 2, side, side, 0, 0, side, side);
    let size = side;
    while (size / 2 >= target) {
      const next = document.createElement("canvas");
      size = Math.max(target, Math.floor(size / 2));
      next.width = next.height = size;
      const nctx = next.getContext("2d");
      nctx.imageSmoothingQuality = "high";
      nctx.drawImage(canvas, 0, 0, size, size);
      canvas = next;
    }
    if (size !== target) {
      const last = document.createElement("canvas");
      last.width = last.height = target;
      const lctx = last.getContext("2d");
      lctx.imageSmoothingQuality = "high";
      lctx.drawImage(canvas, 0, 0, target, target);
      canvas = last;
    }
    const url = canvas.toDataURL("image/png");
    smoothAvatars.set(key, url);
    img.dataset.src = img.src;
    img.dataset.smoothed = "1";
    img.src = url;
  } catch { /* cross-origin or decode failure: keep the original image */ }
}
document.addEventListener("load", event => {
  if (event.target.matches?.(".avatar img")) smoothAvatar(event.target);
}, true);

function esc(str) {
  return String(str ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

let toastTimer = null;
function showToast(msg, isErr = false) {
  const inlineError = document.querySelector("dialog[open] .error-banner");
  if (isErr && inlineError) {
    inlineError.textContent = msg;
    return;
  }
  const el = $("toast");
  el.textContent = msg;
  el.className = "toast" + (isErr ? " err" : "");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.add("hidden"), 3200);
}

function saveSession(pair) {
  state.accessToken = pair.access_token;
  state.refreshToken = pair.refresh_token;
  state.me = pair.user;
  sessionStorage.setItem(TOKEN_KEY, pair.access_token);
  sessionStorage.setItem(REFRESH_KEY, pair.refresh_token);
  sessionStorage.setItem(USER_KEY, JSON.stringify(pair.user));
}

function clearSession() {
  refreshId++;
  clearInterval(state.autoRefreshTimer);
  $("autoRefreshBtn").checked = false;
  state.overview = null;
  state.lastInvite = null;
  state.dirtyTabs.clear();
  document.querySelectorAll("[data-sig]").forEach(list => delete list.dataset.sig);
  state.chartSig = "";
  state.planSig = "";
  state.retentionDirty = state.settingsDirty = false;
  $("inviteCreatedBox").hidden = true;
  $("inviteForm").reset();
  $("toast").classList.add("hidden");
  state.accessToken = "";
  state.refreshToken = "";
  state.me = null;
  sessionStorage.removeItem(TOKEN_KEY);
  sessionStorage.removeItem(REFRESH_KEY);
  sessionStorage.removeItem(USER_KEY);
}

async function tryRefresh() {
  if (!state.refreshToken) return false;
  const res = await fetch("/api/v1/auth/refresh", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ refresh_token: state.refreshToken, device_id: "sanka-admin-web" })
  });
  if (!res.ok) return false;
  const pair = await res.json();
  if (!pair.user || pair.user.role !== "admin") return false;
  saveSession(pair);
  return true;
}

async function api(method, path, body, retry = true) {
  const headers = { "Accept": "application/json" };
  if (state.accessToken) headers["Authorization"] = "Bearer " + state.accessToken;
  if (body !== undefined) headers["Content-Type"] = "application/json";

  const res = await fetch(path, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined
  });
  if (res.status === 401 && retry && state.refreshToken) {
    if (await tryRefresh()) return api(method, path, body, false);
    clearSession();
    showLogin("Session expired. Please sign in again.");
    throw new Error("Session expired");
  }
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.error || `Request failed (${res.status})`);
  return data;
}

async function loadPublicStatus() {
  $("retryStatus").hidden = true;
  $("loginServerText").textContent = "Connecting to Sanka...";
  try {
    const res = await fetch("/api/v1/system/status");
    if (!res.ok) throw new Error("Server unavailable");
    const st = await res.json();
    if (typeof st.initialized !== "boolean") throw new Error("Missing server status");
    const mode = st.registration_mode === "open" ? "Sanka Cloud" : "Self-hosted";
    $("loginServerText").textContent = st.initialized
      ? `${mode} · Admin console` : "Create the first admin for this server.";
    $("loginForm").classList.toggle("hidden", !st.initialized);
    $("bootstrapForm").classList.toggle("hidden", st.initialized);
    $("authHeroHeading").textContent = st.initialized ? "Admin sign in" : "Set up Sanka";
  } catch {
    $("loginServerText").textContent = "Unable to check server status. Check your connection.";
    $("retryStatus").hidden = false;
  }
}

function showLogin(errMsg = "") {
  document.querySelectorAll("dialog[open]").forEach(dialog => dialog.close());
  $("appView").classList.add("hidden");
  $("loginView").classList.remove("hidden");
  $("loginError").textContent = errMsg;
  $("loginError").classList.toggle("hidden", !errMsg);
  loadPublicStatus();
}

function showApp() {
  $("loginView").classList.add("hidden");
  $("appView").classList.remove("hidden");
  content.hidden = true;
  $("loadStatus").hidden = false;
  $("loadStatus").textContent = "Loading dashboard...";
  renderAdminIdentity();
  setTab("overview");
}

function renderTab(tab) {
  if (!state.overview) return;
  state.dirtyTabs.delete(tab);
  if (tab === "overview") renderOverview();
  else if (tab === "users") renderUsers();
  else if (tab === "invites") renderInvites();
  else if (tab === "logs") renderLogs();
  else if (tab === "system") renderSystem();
}

function setTab(tab) {
  state.tab = tab;
  if (state.dirtyTabs.has(tab)) renderTab(tab);
  document.querySelectorAll(".tab-panel").forEach(panel => panel.classList.toggle("hidden", panel.id !== `tab-${tab}`));
  document.querySelectorAll(".nav-btn").forEach(button => {
    const selected = button.dataset.tab === tab;
    button.classList.toggle("active", selected);
    if (selected) button.setAttribute("aria-current", "page");
    else button.removeAttribute("aria-current");
  });
  $("pageTitle").textContent = tabs[tab];
  $("pageTitle").focus({ preventScroll: true });
  window.scrollTo(0, 0);
  smoothVisibleAvatars();
}

function smoothVisibleAvatars() {
  document.querySelectorAll(".avatar img:not([data-smoothed])").forEach(img => img.complete && smoothAvatar(img));
}

$("retryStatus").addEventListener("click", loadPublicStatus);
$("accountBtn").addEventListener("click", () => { $("accountModal").showModal(); smoothVisibleAvatars(); });
document.querySelectorAll(".nav-btn").forEach(button => {
  button.addEventListener("click", () => setTab(button.dataset.tab));
});

function renderAdminIdentity() {
  if (!state.me) return;
  $("adminName").textContent = state.me.display_name || state.me.username;
  $("adminHandle").textContent = "@" + state.me.username;
  const av = $("adminAvatar");
  av.style.background = state.me.avatar_color || "#0D9488";
  if (state.me.avatar_url) {
    av.innerHTML = `<img src="${esc(state.me.avatar_url)}" alt="" />`;
  } else {
    av.textContent = (state.me.display_name || state.me.username || "A").slice(0, 1).toUpperCase();
  }
}

async function refreshAll() {
  const id = ++refreshId;
  $("refreshBtn").disabled = true;
  try {
    const logPath = state.logFilter
      ? `/api/v1/admin/logs?limit=150&action=${encodeURIComponent(state.logFilter)}`
      : "/api/v1/admin/logs?limit=150";
    const [ov, usersRes, invRes, logsRes, fakeLocRes, fakeJourneyRes] = await Promise.all([
      api("GET", "/api/v1/admin/overview"),
      api("GET", "/api/v1/admin/users"),
      api("GET", "/api/v1/admin/invites"),
      api("GET", logPath),
      api("GET", "/api/v1/admin/my-location").catch(() => ({ enabled: false, activity_type: "stationary" })),
      api("GET", "/api/v1/admin/my-journey").catch(() => ({ active: false, status: "none" }))
    ]);
    if (id !== refreshId) return;
    state.overview = ov;
    state.users = usersRes.users || [];
    state.invites = invRes.invites || [];
    state.logs = logsRes.logs || [];
    state.fakeLocation = fakeLocRes || { enabled: false, activity_type: "stationary" };
    state.fakeJourney = fakeJourneyRes || { active: false, status: "none" };
    state.retentionDays = logsRes.audit_log_retention_days ?? ov.audit_log_retention_days ?? 30;
    const s = ov.stats || {};
    const mode = ov.registration_mode === "open" ? "Sanka Cloud" : "Self-hosted";
    $("sidebarVersion").textContent = `Admin · v${ov.version}`;
    $("accountServer").textContent = `${mode} · v${ov.version}`;
    setCount("badgeUsers", s.total_users ?? state.users.length);
    setCount("badgeInvites", s.active_invites ?? 0);
    setCount("badgeLogs", state.logs.length);
    state.dirtyTabs = new Set(["overview", "users", "invites", "logs", "system"]);
    renderTab(state.tab);
    $("loadStatus").hidden = true;
    content.hidden = false;
    $("lastUpdated").textContent = `Updated ${new Date().toLocaleTimeString()}`;
  } catch (err) {
    if (id !== refreshId) return;
    $("loadStatus").textContent = `Could not refresh dashboard: ${err.message}. Select Refresh to retry.`;
    $("loadStatus").hidden = false;
  } finally {
    if (id === refreshId) $("refreshBtn").disabled = false;
  }
}

function renderSignupsChart(series) {
  const data = Array.isArray(series) && series.length ? series : [];
  const total = data.reduce((acc, d) => acc + (d.count || 0), 0);
  const defaultPill = `${total} total`;
  $("chart14dTotal").textContent = defaultPill;
  const sig = data.map(d => `${d.date}:${d.count || 0}`).join("|");
  if (sig === state.chartSig && $("signupsChart").firstElementChild) return;
  state.chartSig = sig;
  if (!data.length) {
    $("signupsChart").innerHTML = `<div style="padding:28px;text-align:center;color:var(--muted);font-size:13px">No signup data yet.</div>`;
    return;
  }
  const W = 540, H = 192, padL = 34, padR = 26, padT = 16, padB = 32;
  const plotW = W - padL - padR;
  const plotH = H - padT - padB;
  const plotBottom = padT + plotH;
  const maxVal = Math.max(4, ...data.map((d) => d.count || 0));
  const stepX = plotW / Math.max(1, data.length - 1);
  const barW = Math.max(10, Math.min(20, (plotW / data.length) * 0.56));
  const hitW = Math.max(barW + 6, stepX);

  const pts = data.map((d, i) => {
    const x = padL + i * stepX;
    const y = padT + plotH - ((d.count || 0) / maxVal) * plotH;
    return { x, y, ...d };
  });
  const linePath = pts.map((p, i) => `${i === 0 ? "M" : "L"}${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(" ");
  const areaPath = `${linePath} L${pts[pts.length - 1].x.toFixed(1)},${plotBottom.toFixed(1)} L${pts[0].x.toFixed(1)},${plotBottom.toFixed(1)} Z`;

  const gridLines = [0, 0.5, 1].map((frac) => {
    const y = padT + plotH - frac * plotH;
    const val = Math.round(frac * maxVal);
    return `
      <line x1="${padL}" y1="${y.toFixed(1)}" x2="${W - padR}" y2="${y.toFixed(1)}" stroke="var(--border)" stroke-dasharray="4 4" stroke-width="1" />
      <text x="${padL - 6}" y="${(y + 4).toFixed(1)}" text-anchor="end" fill="var(--muted)" font-size="10.5">${val}</text>
    `;
  }).join("");

  const barRects = pts.map((p) => {
    const h = Math.max(2, plotBottom - p.y);
    return `<rect class="chart-bar" data-idx="${esc(p.date)}" x="${(p.x - barW / 2).toFixed(1)}" y="${p.y.toFixed(1)}" width="${barW.toFixed(1)}" height="${h.toFixed(1)}" rx="4" fill="var(--brand)" opacity="0.22" />`;
  }).join("");

  const cols = pts.map((p, i) => {
    const h = Math.max(2, plotBottom - p.y);
    const label = p.date ? p.date.slice(5) : "";
    const showLabel = i === 0 || i === pts.length - 1 || (i % 3 === 0 && i < pts.length - 2);
    return `
      <g class="chart-col" data-date="${esc(p.date)}" data-count="${p.count || 0}">
        <rect x="${(p.x - hitW / 2).toFixed(1)}" y="${padT}" width="${hitW.toFixed(1)}" height="${plotH}" fill="transparent" />
        <rect class="chart-bar" x="${(p.x - barW / 2).toFixed(1)}" y="${p.y.toFixed(1)}" width="${barW.toFixed(1)}" height="${h.toFixed(1)}" rx="4" fill="var(--brand)" opacity="0" />
        <circle class="chart-dot" cx="${p.x.toFixed(1)}" cy="${p.y.toFixed(1)}" r="3.4" fill="var(--brand)">
          <title>${esc(p.date)}: ${p.count} signup(s)</title>
        </circle>
        ${showLabel ? `<text class="${i % 6 && i !== pts.length - 1 ? "minor-label" : ""}" x="${p.x.toFixed(1)}" y="${H - 7}" text-anchor="middle" fill="var(--muted)">${esc(label)}</text>` : ""}
      </g>
    `;
  }).join("");

  $("signupsChart").innerHTML = `
    <svg class="chart-svg is-fresh" style="--plot-bottom:${plotBottom}px" viewBox="0 0 ${W} ${H}" role="img" aria-label="${esc(pts.map(p => `${p.date}: ${p.count}`).join(", "))}">
      <defs>
        <linearGradient id="sankaAreaGrad" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="var(--brand)" stop-opacity="0.26" />
          <stop offset="100%" stop-color="var(--brand)" stop-opacity="0.01" />
        </linearGradient>
      </defs>
      ${gridLines}
      <g class="chart-bars-group">${barRects}</g>
      <g class="chart-trace-group">
        <path d="${areaPath}" fill="url(#sankaAreaGrad)" />
        <path d="${linePath}" fill="none" stroke="var(--brand)" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" />
        ${cols}
      </g>
    </svg>
  `;
  const svg = $("signupsChart").querySelector("svg");
  setTimeout(() => svg.classList.remove("is-fresh"), 480);
  svg.addEventListener("mouseover", e => {
    const col = e.target.closest(".chart-col");
    if (!col) return;
    const c = Number(col.dataset.count) || 0;
    $("chart14dTotal").textContent = `${col.dataset.date.slice(5)} · ${c} ${c === 1 ? "signup" : "signups"}`;
  });
  svg.addEventListener("mouseleave", () => {
    $("chart14dTotal").textContent = defaultPill;
  });
}

function renderPlansAndAuth(s) {
  const total = Math.max(0, s.total_users || 0);
  const pro = s.pro_individual_subs || 0;
  const circle = s.pro_circle_subs || 0;
  const free = Math.max(0, total - pro - circle);
  const denom = Math.max(1, free + pro + circle);
  const apple = s.oauth_apple_users || 0;
  const google = s.oauth_google_users || 0;
  const pw = s.password_users || 0;
  const sig = `${total}:${pro}:${circle}:${apple}:${google}:${pw}`;
  if (sig === state.planSig && $("plansDonutWrap").firstElementChild) return;
  state.planSig = sig;

  const R = 46, C = 2 * Math.PI * R;
  const segs = [
    { label: "Free Plan", count: free, color: "#94A3B8" },
    { label: "Sanka Pro", count: pro, color: "#2563EB" },
    { label: "Family Plan (Circle Pass)", count: circle, color: "#7C3AED" }
  ];
  let offset = 0;
  const arcs = segs.map((seg) => {
    const len = (seg.count / denom) * C;
    const dash = `${len.toFixed(1)} ${(C - len).toFixed(1)}`;
    const el = `<circle class="donut-arc" cx="60" cy="60" r="${R}" fill="none" stroke="${seg.color}" stroke-width="13" stroke-dasharray="${dash}" stroke-dashoffset="${(-offset).toFixed(1)}" />`;
    offset += len;
    return el;
  }).join("");

  $("plansDonutWrap").innerHTML = `
    <svg class="donut-svg is-fresh" width="112" height="112" viewBox="0 0 120 120" style="flex-shrink:0">
      <circle cx="60" cy="60" r="${R}" fill="none" stroke="var(--elevated)" stroke-width="13" />
      ${arcs}
      <text x="60" y="57" text-anchor="middle" fill="var(--text)" font-size="19" font-weight="700">${total}</text>
      <text x="60" y="72" text-anchor="middle" fill="var(--muted)" font-size="10" font-weight="600">USERS</text>
    </svg>
    <div class="donut-legend">
      ${segs.map((seg) => {
        const pct = total > 0 ? Math.round((seg.count / total) * 100) : 0;
        return `<div class="legend-row"><span><span class="legend-dot" style="background:${seg.color}"></span>${seg.label}</span><strong>${seg.count} <span style="color:var(--muted);font-weight:500">(${pct}%)</span></strong></div>`;
      }).join("")}
    </div>
  `;
  const donutSvg = $("plansDonutWrap").querySelector("svg");
  setTimeout(() => donutSvg?.classList.remove("is-fresh"), 420);

  const aDen = Math.max(1, apple + google + pw);
  const authSegs = [
    { label: "Apple ID", count: apple, color: "#10B981" },
    { label: "Google", count: google, color: "#2563EB" },
    { label: "Password", count: pw, color: "#64748B" }
  ];
  $("authMixLegend").innerHTML = authSegs.map((x) =>
    `<span class="pill pill-muted"><span class="legend-dot" style="background:${x.color};margin-right:5px"></span>${x.label}: <strong>${x.count}</strong></span>`
  ).join("");
  const barEl = $("authMixBar");
  barEl.innerHTML = authSegs.map((x) =>
    `<div style="width:${((x.count / aDen) * 100).toFixed(1)}%;background:${x.color}" title="${x.label}: ${x.count}"></div>`
  ).join("");
  barEl.classList.add("is-fresh");
  setTimeout(() => barEl.classList.remove("is-fresh"), 420);
}

function actionPillClass(action) {
  if (action.includes("delete") || action.includes("suspend") || action.includes("revoke") || action.includes("clear")) return "pill-danger";
  if (action.includes("plan") || action.includes("role")) return "pill-indigo";
  if (action.includes("settings")) return "pill-violet";
  if (action.includes("create") || action.includes("register") || action.includes("reactivate") || action.includes("bootstrap")) return "pill-ok";
  return "pill-teal";
}

function logTable(entries, label) {
  return `
    <table class="log-table" aria-label="${label}">
      <thead>
        <tr>
          <th scope="col">Action</th>
          <th scope="col">Actor</th>
          <th scope="col">Target</th>
          <th scope="col">Details</th>
          <th scope="col">Date &amp; time</th>
        </tr>
      </thead>
      <tbody>${entries.map((entry, idx) => {
        const { action, actor_username, target_label, details, created_at } = entry;
        const event = action.replace(/[._]/g, " ").replace(/\boauth\b/g, "OAuth").replace(/^./, c => c.toUpperCase());
        const date = fmtDate(created_at);
        const time = date && new Date(created_at).toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit" });
        return `
          <tr style="--i:${Math.min(idx, 12)}">
            <td><span class="pill ${actionPillClass(action)}" title="${esc(action)}">${esc(event || "—")}</span></td>
            <td class="log-actor" data-label="Actor">@${esc(actor_username || "system")}</td>
            <td class="log-target" data-label="Target">${esc(target_label || "—")}</td>
            <td class="log-detail" data-label="Details">${esc(details || "—")}</td>
            <td class="log-time">${date ? `<time datetime="${esc(created_at)}">${esc(date)}<br>${esc(time)}</time>` : "—"}</td>
          </tr>`;
      }).join("")}</tbody>
    </table>
  `;
}

function renderLogs() {
  setCount("badgeLogs", state.logs.length);
  if (!state.retentionDirty) $("retentionDaysInput").value = state.retentionDays;
  $("retentionDesc").textContent = state.retentionDays > 0
    ? `Logs older than ${state.retentionDays} days are removed. Set 0 to keep them indefinitely.`
    : "Auto-clear is disabled (logs are kept until manually cleared).";

  if (state.logs.length === 0) {
    $("logsList").innerHTML = `<p class="empty">${state.logFilter ? "No matching activity." : "No activity recorded yet."}</p>`;
    return;
  }
  $("logsList").innerHTML = logTable(state.logs, "Activity logs");
  revealOnChange($("logsList"), state.logFilter + "|" + state.logs.map(l => l.id ?? `${l.created_at}${l.action}`).join(","));
}

function animateStat(el, target) {
  const next = Number(target) || 0;
  const rawPrev = el.dataset.val;
  el.dataset.val = String(next);
  if (rawPrev === undefined || Number(rawPrev) === next) {
    el.textContent = String(next);
    return;
  }
  const from = Number(rawPrev) || 0;
  const start = performance.now();
  const duration = 260;
  function frame(now) {
    const t = Math.min(1, (now - start) / duration);
    const eased = 1 - Math.pow(1 - t, 3);
    el.textContent = String(Math.round(from + (next - from) * eased));
    if (t < 1) requestAnimationFrame(frame);
  }
  requestAnimationFrame(frame);
}

function renderOverview() {
  const ov = state.overview;
  if (!ov) return;
  const s = ov.stats || {};
  const mode = ov.registration_mode === "open" ? "Sanka Cloud" : "Self-hosted";
  $("sidebarVersion").textContent = `Admin · v${ov.version}`;
  $("heroModeTitle").textContent = mode;
  $("accountServer").textContent = `${mode} · v${ov.version}`;
  $("heroBannerSub").textContent = `${mode} server`;
  setCount("badgeUsers", s.total_users ?? 0);
  setCount("badgeInvites", s.active_invites ?? 0);

  animateStat($("statTotalUsers"), s.total_users ?? 0);
  $("statUsersSub").textContent = `${s.active_users ?? 0} active • +${s.new_users_7d ?? 0} last 7d`;
  const onlineWS = ov.online_ws_users ?? 0;
  animateStat($("statOnlineWS"), onlineWS);
  $("onlineLiveDot").classList.toggle("hidden", onlineWS <= 0);
  animateStat($("statSubs"), s.total_active_subs ?? 0);
  $("statSubsSub").textContent = `${s.pro_individual_subs ?? 0} Pro • ${s.pro_circle_subs ?? 0} Circle`;
  animateStat($("statGroups"), s.total_groups ?? 0);
  animateStat($("statBubbles"), s.total_bubbles ?? 0);
  animateStat($("statInvites"), s.active_invites ?? 0);

  renderSignupsChart(s.signups_14d);
  renderPlansAndAuth(s);
  if (state.logs.length === 0) {
    $("recentLogsList").innerHTML = `<div style="padding:18px;text-align:center;color:var(--muted);font-size:13.5px">No recent events yet.</div>`;
  } else {
    $("recentLogsList").innerHTML = logTable(state.logs.slice(0, 5), "Recent activity");
  }

  const providers = ov.oauth_providers || [];
  const hasApple = providers.includes("apple");
  const hasGoogle = providers.includes("google");

  const healthItems = [
    ["APNs iOS Push", ov.apns_enabled ? "Active" : "Not configured", ov.apns_enabled ? "pill-ok" : "pill-warn", "Background iOS alerts"],
    ["FCM Android Push", ov.fcm_enabled ? "Active" : "WebSocket only", ov.fcm_enabled ? "pill-ok" : "pill-muted", "Background Android alerts"],
    ["Redis Pub/Sub", ov.redis_connected ? "Connected" : "Local fallback", ov.redis_connected ? "pill-ok" : "pill-warn", "Real-time WS fanout"],
    ["Sign in with Apple", hasApple ? "Enabled" : "Disabled", hasApple ? "pill-ok" : "pill-muted", "Apple OIDC JWKS"],
    ["Sign in with Google", hasGoogle ? "Enabled" : "Disabled", hasGoogle ? "pill-ok" : "pill-muted", "Google OIDC JWKS"],
    ["Billing & Plans", ov.billing_enabled ? "Enabled" : "Unlimited", ov.billing_enabled ? "pill-indigo" : "pill-teal", ov.registration_mode === "open" ? "Open Cloud signup" : "Invite-only mode"]
  ];
  $("healthGrid").innerHTML = healthItems.map(([name, badge, cls, desc], idx) => `
    <div class="health-item" style="--i:${idx}">
      <div>
        <div class="h-name">${esc(name)}</div>
        <div class="h-desc">${esc(desc)}</div>
      </div>
      <span class="pill ${cls}">${cls === "pill-ok" ? '<span class="live-dot" style="width:6px;height:6px" aria-hidden="true"></span>' : ""}${esc(badge)}</span>
    </div>
  `).join("");

  const lim = ov.limits || {};
  const rows = [
    ["Registration Mode", ov.registration_mode === "open" ? "Open (Cloud SaaS)" : "Invite Only"],
    ["Free History / Pro History", `${lim.free_history_days ?? 3} days / ${lim.pro_history_days ?? 30} days`],
    ["Free Limits", `${lim.free_max_groups ?? 2} groups • ${lim.free_max_bubbles ?? 2} place alerts (Bubbles)`],
    ["Family Plan (Circle Pass)", `Up to ${lim.circle_max_members ?? 6} members per boosted group`],
    ["OAuth Linked Users", `${s.oauth_apple_users ?? 0} Apple ID • ${s.oauth_google_users ?? 0} Google`],
    ["Suspended / Admins", `${s.disabled_users ?? 0} suspended • ${s.admin_users ?? 0} admin(s)`]
  ];
  $("limitsTable").innerHTML = rows.map(([k, v]) => `
    <div class="kv-row"><span class="k">${esc(k)}</span><span class="v">${esc(v)}</span></div>
  `).join("");
}

function fmtDate(iso) {
  if (!iso) return "";
  const d = new Date(iso);
  return isNaN(d) ? "" : d.toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
}

function fmtDateTime(iso) {
  if (!iso) return "";
  const d = new Date(iso);
  return isNaN(d) ? "" : d.toLocaleString(undefined, { month: "short", day: "numeric", year: "numeric", hour: "numeric", minute: "2-digit" });
}

function fmtRelative(iso) {
  if (!iso) return "Never";
  const ts = Date.parse(iso);
  if (isNaN(ts)) return "Never";
  const sec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (sec < 60) return "Just now";
  const min = Math.floor(sec / 60);
  if (min < 60) return `${min}m ago`;
  const hr = Math.floor(min / 60);
  if (hr < 24) return `${hr}h ago`;
  const days = Math.floor(hr / 24);
  if (days < 30) return `${days}d ago`;
  return fmtDate(iso);
}

const badgeIcons = {
  admin: "M12 2 3 6v5q0 7 9 11 9-4 9-11V6Z M8 12l3 3 5-6",
  suspended: "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M5 5l14 14",
  pro: "M12 2l3 6.5 7 1-5 5 1.2 7L12 18l-6.2 3.5L7 14.5l-5-5 7-1Z",
  circle: "M12 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0M1 21v-2a4 4 0 0 1 4-4h6a4 4 0 0 1 4 4v2M16 4a4 4 0 0 1 0 8M18 15q5 0 5 6",
  outdated: "M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0ZM12 9v4M12 17h.01"
};

function userBadge(kind, label, extraClass = "", title = "") {
  return `<span class="user-badge badge-${kind}${extraClass ? " " + extraClass : ""}"${title ? ` title="${esc(title)}"` : ""}>
    <svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"><path d="${badgeIcons[kind]}"/></svg>
    ${esc(label)}
  </span>`;
}

function compareVersions(a, b) {
  const pa = String(a).split(/[.+-]/).map(n => parseInt(n, 10) || 0);
  const pb = String(b).split(/[.+-]/).map(n => parseInt(n, 10) || 0);
  for (let i = 0; i < 3; i++) {
    if ((pa[i] || 0) !== (pb[i] || 0)) return (pa[i] || 0) - (pb[i] || 0);
  }
  return 0;
}

function isOutdatedApp(u) {
  const latest = state.overview?.version || "";
  return Boolean(u.app_version && latest && compareVersions(u.app_version, latest) < 0);
}

function appBadge(u) {
  if (!u.app_version) return `<span class="cell-quiet cell-quiet-empty" title="No app sign-in reported yet">—</span>`;
  const latest = state.overview?.version || "";
  const outdated = isOutdatedApp(u);
  const label = u.app_platform ? `${u.app_platform} ${u.app_version}` : `v${u.app_version}`;
  if (outdated) {
    return userBadge("outdated", label, "badge-app", `Outdated — older than server v${latest}`);
  }
  return `<span class="cell-quiet cell-app" title="Up to date">${esc(label)}</span>`;
}

// Plays the one-shot row entrance only when the list's underlying data changes.
function revealOnChange(el, sig) {
  if (el.dataset.sig === sig) return;
  el.dataset.sig = sig;
  el.classList.add("rows-fresh");
  clearTimeout(el._revealTimer);
  el._revealTimer = setTimeout(() => el.classList.remove("rows-fresh"), 700);
}

function setCount(id, value) {
  const el = $(id);
  const next = String(value);
  if (el.textContent !== next) el.textContent = next;
}

function subBadge(u) {
  const circle = u.subscription_tier === "pro_circle";
  if (!circle && u.subscription_tier !== "pro_individual") return `<span class="cell-quiet">Free</span>`;
  const manual = u.subscription_provider === "manual" ? " Manual" : "";
  const name = circle ? userBadge("circle", "Family Plan" + manual) : userBadge("pro", "Pro" + manual);
  const info = [];
  if (u.subscription_expires_at) info.push(`Expires ${fmtDate(u.subscription_expires_at)}`);
  return name + (info.length ? `<span class="plan-info">${esc(info.join(" · "))}</span>` : "");
}

function providerText(u) {
  const names = (u.auth_providers || []).map(provider =>
    provider === "password" ? "Password" : provider.replace(/^./, c => c.toUpperCase())
  );
  return names.join(" · ");
}

function userSearchHaystack(u) {
  const plan = u.subscription_tier === "pro_circle" ? "circle pass paid pro"
    : u.subscription_tier === "pro_individual" ? "pro paid individual" : "free";
  return [
    u.username,
    "@" + u.username,
    u.display_name || "",
    u.role,
    u.is_active ? "active" : "suspended disabled",
    plan,
    u.subscription_provider || "",
    ...(u.auth_providers || []),
    u.app_platform || "",
    u.app_version ? `v${u.app_version} ${u.app_version}` : "",
    isOutdatedApp(u) ? "outdated" : ""
  ].join(" ").toLowerCase();
}

function sortUsers(list) {
  const dir = state.userSortDir === "asc" ? 1 : -1;
  const by = state.userSortBy;
  return [...list].sort((a, b) => {
    if (by === "last_active") {
      const ta = a.last_active_at ? Date.parse(a.last_active_at) : NaN;
      const tb = b.last_active_at ? Date.parse(b.last_active_at) : NaN;
      if (isNaN(ta) && isNaN(tb)) return 0;
      if (isNaN(ta)) return 1;
      if (isNaN(tb)) return -1;
      return (ta - tb) * dir;
    }
    if (by === "version") {
      if (!a.app_version && !b.app_version) return 0;
      if (!a.app_version) return 1;
      if (!b.app_version) return -1;
      const cmp = compareVersions(a.app_version, b.app_version);
      if (cmp !== 0) return cmp * dir;
      return (a.app_platform || "").localeCompare(b.app_platform || "") * dir;
    }
    if (by === "name") {
      return (a.display_name || a.username).localeCompare(b.display_name || b.username, undefined, { sensitivity: "base" }) * dir;
    }
    return ((Date.parse(a.created_at) || 0) - (Date.parse(b.created_at) || 0)) * dir;
  });
}

const USERS_PER_PAGE = 25;

function sortButton(key, label) {
  const active = state.userSortBy === key;
  const arrow = active ? (state.userSortDir === "asc" ? "↑" : "↓") : "↕";
  const ariaSort = active ? (state.userSortDir === "asc" ? "ascending" : "descending") : "none";
  return `<button type="button" class="sort-btn${active ? " is-sorted" : ""}" data-sort="${key}" aria-sort="${ariaSort}">
    <span>${label}</span><span class="sort-arrow" aria-hidden="true">${arrow}</span>
  </button>`;
}

function renderUsers() {
  const terms = state.userQuery.trim().toLowerCase().split(/\s+/).filter(Boolean);
  const filtered = state.users.filter((u) => {
    if (state.userFilter === "active" && !u.is_active) return false;
    if (state.userFilter === "disabled" && u.is_active) return false;
    if (state.userFilter === "pro" && u.subscription_tier !== "pro_individual" && u.subscription_tier !== "pro_circle") return false;
    if (state.userFilter === "admin" && u.role !== "admin") return false;
    if (state.userFilter === "outdated" && !isOutdatedApp(u)) return false;
    if (terms.length) {
      const hay = userSearchHaystack(u);
      for (const term of terms) {
        if (!hay.includes(term)) return false;
      }
    }
    return true;
  });

  const sortVal = `${state.userSortBy}:${state.userSortDir}`;
  if ($("userSortSelect") && $("userSortSelect").value !== sortVal) {
    $("userSortSelect").value = sortVal;
  }

  if (filtered.length === 0) {
    $("usersList").innerHTML = `<p class="empty">${state.users.length ? "No matching users. Try another search or filter." : "No users yet."}</p>`;
    return;
  }

  const sorted = sortUsers(filtered);
  const total = sorted.length;
  const totalPages = Math.max(1, Math.ceil(total / USERS_PER_PAGE));
  if (state.userPage > totalPages) state.userPage = totalPages;
  if (state.userPage < 1) state.userPage = 1;
  const start = (state.userPage - 1) * USERS_PER_PAGE;
  const pageItems = sorted.slice(start, start + USERS_PER_PAGE);

  const focused = document.activeElement?.dataset || {};
  const headings = `<div class="user-grid user-head">
    <span>${sortButton("name", "Account")}</span>
    <span>Plan</span>
    <span>${sortButton("joined", "Joined")}</span>
    <span>${sortButton("last_active", "Last active")}</span>
    <span>${sortButton("version", "Version")}</span>
    <span class="sr-only">Actions</span>
  </div>`;

  const rowsHtml = pageItems.map((u, idx) => {
    const avatarInner = u.avatar_url
      ? `<img src="${esc(u.avatar_url)}" alt="" />`
      : esc((u.display_name || u.username || "?").slice(0, 1).toUpperCase());
    const flags = [];
    if (u.role === "admin") flags.push(userBadge("admin", "Admin"));
    if (!u.is_active) flags.push(userBadge("suspended", "Suspended"));
    const providers = providerText(u);
    const lastActiveTitle = u.last_active_at ? fmtDateTime(u.last_active_at) : "No sign-in recorded";

    return `
      <div class="user-grid user-row is-clickable" tabindex="0" role="button" data-user-detail="${esc(u.id)}" aria-label="View details for ${esc(u.display_name || u.username)} (@${esc(u.username)})" style="--i:${Math.min(idx, 12)}">
        <div class="row-left">
          <div class="avatar" style="background:${esc(u.avatar_color || "#0D9488")}">${avatarInner}</div>
          <div class="row-info">
            <div class="row-title">
              <span>${esc(u.display_name || u.username)}</span>
              <span class="muted">@${esc(u.username)}</span>
              ${flags.join("")}
            </div>
            <div class="row-meta">${providers ? esc(providers) : "No sign-in linked"}</div>
          </div>
        </div>
        <div class="badges cell-plan" role="group" aria-label="Plan">${subBadge(u)}</div>
        <div class="cell-quiet cell-joined" title="${esc(fmtDateTime(u.created_at))}">${esc(fmtDate(u.created_at))}</div>
        <div class="cell-quiet cell-active" title="${esc(lastActiveTitle)}">
          <span class="mobile-col-label">Active </span>${esc(fmtRelative(u.last_active_at))}
        </div>
        <div class="badges cell-version" role="group" aria-label="Installed app version">${appBadge(u)}</div>
        <div class="actions">
          <button type="button" class="btn btn-sm btn-secondary row-more-btn" data-actions="${esc(u.id)}" aria-haspopup="dialog" aria-label="More actions for @${esc(u.username)}" title="Actions">
            <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><circle cx="5" cy="12" r="1.9"/><circle cx="12" cy="12" r="1.9"/><circle cx="19" cy="12" r="1.9"/></svg>
          </button>
        </div>
      </div>
    `;
  }).join("");

  const rangeText = total > USERS_PER_PAGE
    ? `Showing ${start + 1}–${start + pageItems.length} of ${total} users`
    : `${total} ${total === 1 ? "user" : "users"}`;
  const pagerHtml = `<div class="pager">
    <span class="muted">${rangeText}</span>
    ${totalPages > 1 ? `<div class="pager-controls">
      <button type="button" class="btn btn-sm btn-secondary" data-page="${state.userPage - 1}"${state.userPage <= 1 ? " disabled" : ""}>Previous</button>
      <span class="pager-num">Page ${state.userPage} of ${totalPages}</span>
      <button type="button" class="btn btn-sm btn-secondary" data-page="${state.userPage + 1}"${state.userPage >= totalPages ? " disabled" : ""}>Next</button>
    </div>` : ""}
  </div>`;

  $("usersList").innerHTML = headings + rowsHtml + pagerHtml;
  revealOnChange($("usersList"), `${state.userFilter}|${state.userSortBy}:${state.userSortDir}|p${state.userPage}|` + pageItems.map(u =>
    [u.id, u.role, u.is_active, u.subscription_tier, u.app_version, u.last_active_at || ""].join(":")).join(","));
  smoothVisibleAvatars();
  if ($("userDetailModal").open && state.detailUserId) {
    const refreshed = state.users.find(u => u.id === state.detailUserId);
    if (refreshed) populateUserDetail(refreshed);
    else $("userDetailModal").close();
  }
  if (focused.actions) {
    const target = $("usersList").querySelector(`[data-actions="${CSS.escape(focused.actions)}"]`);
    (target || $("userSearch")).focus({ preventScroll: true });
  }
}

function confirmAction(title, description, label, action) {
  $("confirmTitle").textContent = title;
  $("confirmText").textContent = description;
  $("confirmBtn").textContent = label;
  $("confirmBtn").onclick = async () => {
    $("confirmBtn").disabled = true;
    try {
      const message = await action();
      $("confirmModal").close();
      showToast(message);
      await refreshAll();
    } catch (err) {
      showToast(err.message, true);
    } finally {
      $("confirmBtn").disabled = false;
    }
  };
  $("confirmModal").showModal();
}

const userActionIcons = {
  detail: "M12 22a10 10 0 1 1 0-20 10 10 0 0 1 0 20ZM12 16v-4M12 8h.01",
  plan: "M12 2l3 6.5 7 1-5 5 1.2 7L12 18l-6.2 3.5L7 14.5l-5-5 7-1Z",
  edit: "M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z",
  key: "M14 4a6 6 0 1 1-2 10l-2 2v2H7v3H3v-4l7-7a6 6 0 0 1 4-6ZM17 8h.1",
  shield: "M12 2 3 6v5q0 7 9 11 9-4 9-11V6Z M8 12l3 3 5-6",
  ban: "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M5 5l14 14",
  check: "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M7.5 12l3 3 6-6",
  trash: "M3 6h18M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2m3 0v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6M10 11v6M14 11v6"
};

function userActionDefinitions(user) {
  const target = `@${user.username}`;
  const path = `/api/v1/admin/users/${encodeURIComponent(user.id)}`;
  const list = [
    { label: "Manage plan", icon: "plan", run: () => openPlanModal(user.id) },
    { label: "Change display name", icon: "edit", run: () => openEditNameModal(user.id) },
    { label: "Reset password", icon: "key", run: () => openResetPwModal(user.id) }
  ];
  if (user.id !== state.me.id) {
    const admin = user.role === "admin";
    const roleLabel = admin ? "Remove admin role" : "Promote to admin";
    list.push({
      label: roleLabel,
      icon: "shield",
      run: () => confirmAction(`${roleLabel}?`,
        `${target} will ${admin ? "lose" : "gain"} access to the admin console.`, roleLabel, async () => {
          await api("PATCH", path, { role: admin ? "member" : "admin" });
          return `Role updated for ${target}`;
        })
    });
    const activeLabel = user.is_active ? "Suspend account" : "Reactivate account";
    list.push({
      label: activeLabel,
      icon: user.is_active ? "ban" : "check",
      danger: user.is_active,
      run: () => confirmAction(`${activeLabel}?`,
        `${target} will ${user.is_active ? "lose access to Sanka" : "be able to sign in again"}.`, activeLabel, async () => {
          await api("PATCH", path, { is_active: !user.is_active });
          return user.is_active ? "Account suspended" : "Account reactivated";
        })
    });
    list.push({
      label: "Delete account",
      icon: "trash",
      danger: true,
      run: () => openDeleteModal(user.id)
    });
  }
  return list;
}

function openActionMenu(userId) {
  const user = state.users.find(u => u.id === userId);
  if (!user) return;
  $("actionTitle").textContent = `@${user.username}`;
  $("actionItems").replaceChildren();
  const items = [
    { label: "View details", icon: "detail", run: () => openUserDetail(user.id) },
    ...userActionDefinitions(user)
  ];
  items.forEach(({ label, icon, run, danger }) => {
    const item = document.createElement("button");
    item.type = "button";
    item.innerHTML = `<svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="${userActionIcons[icon]}"/></svg><span>${esc(label)}</span>`;
    if (danger) item.className = "err";
    item.addEventListener("click", () => {
      $("actionMenu").close();
      run();
    });
    $("actionItems").append(item);
  });
  $("actionMenu").showModal();
}

function populateUserDetail(user) {
  state.detailUserId = user.id;
  const avatarEl = $("detailAvatar");
  avatarEl.style.background = user.avatar_color || "#0D9488";
  avatarEl.innerHTML = user.avatar_url
    ? `<img src="${esc(user.avatar_url)}" alt="" />`
    : esc((user.display_name || user.username || "?").slice(0, 1).toUpperCase());
  $("detailName").textContent = user.display_name || user.username;
  $("detailHandle").textContent = `@${user.username}`;

  const badges = [];
  if (user.role === "admin") badges.push(userBadge("admin", "Admin"));
  if (!user.is_active) badges.push(userBadge("suspended", "Suspended"));
  if (user.subscription_tier === "pro_circle") badges.push(userBadge("circle", "Family Plan" + (user.subscription_provider === "manual" ? " Manual" : "")));
  else if (user.subscription_tier === "pro_individual") badges.push(userBadge("pro", "Pro" + (user.subscription_provider === "manual" ? " Manual" : "")));
  if (isOutdatedApp(user)) {
    const lbl = user.app_platform ? `${user.app_platform} ${user.app_version}` : `v${user.app_version}`;
    badges.push(userBadge("outdated", `${lbl} · Outdated`));
  }
  $("detailBadges").innerHTML = badges.join("");
  $("detailBadges").hidden = badges.length === 0;

  const planLabel = user.subscription_tier === "pro_circle" ? "Family Plan (Circle Pass)"
    : user.subscription_tier === "pro_individual" ? "Sanka Pro" : "Free";
  const planExtra = [];
  if (user.subscription_provider) planExtra.push(user.subscription_provider);
  if (user.subscription_expires_at) planExtra.push(`expires ${fmtDate(user.subscription_expires_at)}`);
  const appText = user.app_version
    ? `${user.app_platform ? user.app_platform + " " : "v"}${user.app_version}${isOutdatedApp(user) ? ` (server v${state.overview?.version || ""})` : " (up to date)"}`
    : "No app sign-in yet";
  const lastActiveText = user.last_active_at
    ? `${fmtRelative(user.last_active_at)} · ${fmtDateTime(user.last_active_at)}`
    : "Never";

  const rows = [
    ["Status", user.is_active ? "Active" : "Suspended"],
    ["Role", user.role === "admin" ? "Admin" : "Member"],
    ["Plan", planExtra.length ? `${planLabel} (${planExtra.join(", ")})` : planLabel],
    ["Sign-in", providerText(user) || "—"],
    ["App", appText],
    ["Last active", lastActiveText],
    ["Joined", fmtDateTime(user.created_at) || fmtDate(user.created_at)]
  ];
  $("detailFields").innerHTML = rows.map(([k, v]) => `
    <div class="kv-row"><span class="k">${esc(k)}</span><span class="v">${esc(v)}</span></div>
  `).join("") + `
    <div class="kv-row">
      <span class="k">Account ID</span>
      <span class="v detail-id-val">
        <code class="detail-uuid">${esc(user.id)}</code>
        <button type="button" class="btn btn-sm btn-secondary" data-copy-id="${esc(user.id)}">Copy</button>
      </span>
    </div>
  `;

  $("detailActions").replaceChildren();
  userActionDefinitions(user).forEach(({ label, icon, run, danger }) => {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = danger ? "btn btn-sm btn-danger" : "btn btn-sm btn-secondary";
    btn.innerHTML = `<svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="${userActionIcons[icon]}"/></svg><span>${esc(label)}</span>`;
    btn.addEventListener("click", () => {
      $("userDetailModal").close();
      run();
    });
    $("detailActions").append(btn);
  });
}

function openUserDetail(userId) {
  const user = state.users.find(u => u.id === userId);
  if (!user) return;
  populateUserDetail(user);
  $("userDetailModal").showModal();
}

$("userDetailModal").addEventListener("close", () => { state.detailUserId = null; });
$("detailFields").addEventListener("click", event => {
  const copyBtn = event.target.closest("[data-copy-id]");
  if (copyBtn) copyText(copyBtn.dataset.copyId, "Account ID copied", copyBtn);
});

$("usersList").addEventListener("click", event => {
  const sortBtn = event.target.closest("button[data-sort]");
  if (sortBtn) {
    const key = sortBtn.dataset.sort;
    if (state.userSortBy === key) {
      state.userSortDir = state.userSortDir === "asc" ? "desc" : "asc";
    } else {
      state.userSortBy = key;
      state.userSortDir = key === "name" ? "asc" : "desc";
    }
    state.userPage = 1;
    renderUsers();
    return;
  }
  const pageBtn = event.target.closest("button[data-page]");
  if (pageBtn && !pageBtn.disabled) {
    state.userPage = parseInt(pageBtn.dataset.page, 10) || 1;
    renderUsers();
    $("tab-users").scrollIntoView({ behavior: "smooth", block: "start" });
    return;
  }
  const actionBtn = event.target.closest("button[data-actions]");
  if (actionBtn) {
    event.stopPropagation();
    openActionMenu(actionBtn.dataset.actions);
    return;
  }
  const row = event.target.closest("[data-user-detail]");
  if (row) openUserDetail(row.dataset.userDetail);
});

$("usersList").addEventListener("keydown", event => {
  if (event.key !== "Enter" && event.key !== " ") return;
  if (event.target.closest("button")) return;
  const row = event.target.closest("[data-user-detail]");
  if (!row) return;
  event.preventDefault();
  openUserDetail(row.dataset.userDetail);
});

function renderInvites() {
  $("clearAllInvBtn").disabled = !state.invites.length;
  $("clearInactiveBtn").disabled = !state.invites.some(inv => !isActiveInvite(inv));
  if (state.lastInvite && !state.invites.some(inv => inv.id === state.lastInvite.id && isActiveInvite(inv))) {
    $("inviteCreatedBox").hidden = true;
    state.lastInvite = null;
  }
  if (state.invites.length === 0) {
    $("invitesList").innerHTML = `<p class="empty">No invite links yet. Generate one above to get started.</p>`;
    return;
  }
  const now = Date.now();
  $("invitesList").innerHTML = state.invites.map((inv, idx) => {
    const expired = new Date(inv.expires_at).getTime() <= now;
    const usedUp = inv.use_count >= inv.max_uses;
    let badge = `<span class="pill pill-ok">Active</span>`;
    if (inv.revoked_at) badge = `<span class="pill pill-danger">Revoked</span>`;
    else if (usedUp) badge = `<span class="pill pill-muted">Redeemed</span>`;
    else if (expired) badge = `<span class="pill pill-warn">Expired</span>`;

    const canRevoke = isActiveInvite(inv);
    return `
      <div class="row-card" style="--i:${Math.min(idx, 12)}">
        <div class="row-info">
          <div class="row-title">
            <span style="font-family:ui-monospace,monospace">${esc(inv.short_code)}</span>
            ${inv.label ? `<span class="muted">${esc(inv.label)}</span>` : ""}
            ${badge}
          </div>
          <div class="row-meta">
            <span>Uses: ${inv.use_count}/${inv.max_uses}</span>
            <span>Expires ${esc(fmtDate(inv.expires_at))}</span>
          </div>
        </div>
        <div class="actions" data-invite="${esc(inv.id)}">
          <button class="btn btn-secondary btn-sm" data-action="copy">Copy code</button>
          ${canRevoke ? '<button class="btn btn-secondary btn-sm" data-action="revoke" aria-haspopup="dialog">Revoke</button>' : ""}
          <button class="btn btn-sm err" data-action="delete" aria-haspopup="dialog">Delete</button>
        </div>
      </div>
    `;
  }).join("");
  revealOnChange($("invitesList"), state.invites.map(inv => `${inv.id}:${inv.use_count}:${inv.revoked_at || ""}`).join(","));
}

function isActiveInvite(invite) {
  return !invite.revoked_at && invite.use_count < invite.max_uses && Date.parse(invite.expires_at) > Date.now();
}

$("invitesList").addEventListener("click", event => {
  const button = event.target.closest("button");
  if (!button) return;
  const invite = state.invites.find(inv => inv.id === button.parentElement.dataset.invite);
  if (button.dataset.action === "copy") return copyText(invite.short_code, "Short code copied", button);
  const revoke = button.dataset.action === "revoke";
  const label = revoke ? "Revoke invite" : "Delete invite";
  const path = `/api/v1/admin/invites/${encodeURIComponent(invite.id)}`;
  confirmAction(`${label}?`, revoke
    ? `The link and code ${invite.short_code} will stop working.`
    : `The link and code ${invite.short_code} will be permanently removed.`, label, async () => {
    if (revoke) await api("POST", `${path}/revoke`);
    else await api("DELETE", path);
    return revoke ? "Invite revoked" : "Invite deleted";
  });
});

$("clearInactiveBtn").addEventListener("click", () => confirmAction("Clear inactive invites?",
  "Permanently delete all expired, redeemed and revoked invites. Active links will keep working.", "Clear inactive", async () => {
    const res = await api("DELETE", "/api/v1/admin/invites?scope=inactive");
    return `Removed ${res.deleted} inactive invites`;
  }));
$("clearAllInvBtn").addEventListener("click", () => confirmAction("Delete all invites?",
  "All invite links and codes will be permanently deleted, including active ones.", "Delete all", async () => {
    const res = await api("DELETE", "/api/v1/admin/invites?scope=all");
    return `Deleted ${res.deleted} invites`;
  }));
$("clearAllLogsBtn").addEventListener("click", () => confirmAction("Clear all activity logs?",
  "Permanently delete every log entry, including those outside the current filter.", "Clear all logs", async () => {
    const res = await api("DELETE", "/api/v1/admin/logs");
    return `Cleared ${res.deleted} log entries`;
  }));

function renderSystem() {
  const ov = state.overview;
  if (!state.settingsDirty) {
    const lim = ov.limits || {};
    $("cfgAllowPwSignup").checked = Boolean(ov.allow_password_signup);
    $("cfgAllowUsernameChange").checked = ov.allow_username_change !== false;
    $("cfgRegMode").value = ov.registration_mode || "invite_only";
    $("cfgSupportEmail").value = ov.support_email || "";
    $("cfgFreeHistory").value = lim.free_history_days ?? 2;
    $("cfgFreeFriendHistory").value = lim.free_friend_history_days ?? 1;
    $("cfgPlusHistory").value = lim.plus_history_days ?? 30;
    $("cfgProHistory").value = lim.pro_history_days ?? 90;
    $("cfgFreeGroups").value = lim.free_max_groups ?? 1;
    $("cfgFreeBubbles").value = lim.free_max_bubbles ?? 1;
    $("cfgPlusBubbles").value = lim.plus_max_bubbles ?? 5;
    $("cfgCircleMembers").value = lim.circle_max_members ?? 10;
    $("settingsHint").textContent = "Changes apply immediately when saved.";
  }
  if (!state.retentionDirty) $("cfgAuditRetention").value = state.retentionDays;
  renderFakeLocation();
  renderFakeJourney();

  const origin = window.location.origin;
  const rows = [
    ["Server Base URL", origin],
    ["System Status", `${origin}/api/v1/system/status`],
    ["Apple App Store Webhook (v2)", `${origin}/api/v1/billing/apple/webhook`],
    ["Google Play RTDN Webhook", `${origin}/api/v1/billing/google/webhook`],
    ["WebSocket Stream", `${origin.replace(/^http/, "ws")}/api/v1/ws`],
    ["Privacy Policy", `${origin}/privacy`],
    ["Terms of Service", `${origin}/terms`],
    ["Support Page", `${origin}/support`],
    ["Support Email", state.overview?.support_email || "support@sanka.app"]
  ];
  $("endpointsTable").innerHTML = rows.map(([k, v]) => `
    <div class="kv-row">
      <span class="k">${esc(k)}</span>
      <span class="v" style="display:flex;align-items:center;gap:8px">
        <span style="font-family:ui-monospace,monospace;font-size:12.5px">${esc(v)}</span>
        <button class="btn btn-sm btn-secondary" data-copy="${esc(v)}" aria-label="Copy ${esc(k)}">Copy</button>
      </span>
    </div>
  `).join("");
}

// DEBUGGING / TESTING ONLY: Web Admin fake location controls are kept for debugging,
// QA testing, and backward compatibility with earlier debug app builds (<= v0.1.71);
// fake location UI has been removed from the consumer iOS and Android apps.
function renderFakeLocation() {
  const fl = state.fakeLocation || { enabled: false, activity_type: "stationary" };
  const badge = $("fakeLocBadge");
  const status = $("fakeLocStatus");
  const disableBtn = $("disableFakeLocBtn");
  const saveBtn = $("saveFakeLocBtn");
  if (!badge || !status) return;
  if (fl.enabled) {
    badge.textContent = "Active";
    badge.className = "pill pill-teal";
    const expText = fl.expires_at ? ` · ends ${fmtDateTime(fl.expires_at)}` : " · until turned off";
    const note = fl.label ? ` (${fl.label})` : "";
    status.textContent = `Active at ${Number(fl.latitude).toFixed(5)}, ${Number(fl.longitude).toFixed(5)}${note}${expText}`;
    disableBtn.hidden = false;
    saveBtn.textContent = "Update fake location";
  } else {
    badge.textContent = "Off";
    badge.className = "pill pill-muted";
    status.textContent = "Off — sharing your real GPS when location sharing is enabled.";
    disableBtn.hidden = true;
    saveBtn.textContent = "Set fake location";
  }
  if (!state.fakeLocDirty) {
    if (fl.latitude || fl.longitude) {
      $("fakeLat").value = fl.latitude;
      $("fakeLng").value = fl.longitude;
      const note = fl.label ? `${fl.label} · ` : "";
      $("fakeSelectedSpot").textContent = `Selected: ${note}${Number(fl.latitude).toFixed(5)}, ${Number(fl.longitude).toFixed(5)}`;
    } else {
      $("fakeSelectedSpot").textContent = "Search for any place above or use your current location.";
    }
    $("fakeActivity").value = fl.activity_type || "stationary";
    $("fakeLabel").value = fl.label || "";
  }
}

let fakeSearchTimer = null;
$("fakePlaceQuery").addEventListener("input", () => {
  clearTimeout(fakeSearchTimer);
  const q = $("fakePlaceQuery").value.trim();
  const box = $("fakeSearchResults");
  if (q.length < 2) {
    box.hidden = true;
    box.innerHTML = "";
    return;
  }
  fakeSearchTimer = setTimeout(async () => {
    try {
      const lat = parseFloat($("fakeLat").value);
      const lng = parseFloat($("fakeLng").value);
      const bias = (!isNaN(lat) && !isNaN(lng)) ? `&lat=${encodeURIComponent(lat)}&lng=${encodeURIComponent(lng)}` : "";
      const data = await api("GET", `/api/v1/places/search?q=${encodeURIComponent(q)}&limit=6${bias}`);
      const results = data.results || [];
      if ($("fakePlaceQuery").value.trim() !== q) return;
      if (!results.length) {
        box.innerHTML = `<p class="muted" style="font-size:12.5px">No places found for "${esc(q)}".</p>`;
        box.hidden = false;
        return;
      }
      box.innerHTML = results.map((r, i) => `
        <button type="button" class="btn btn-secondary" data-fake-pick="${i}" style="justify-content:flex-start;text-align:left;width:100%;height:auto;padding:8px 12px">
          <span><strong>${esc(r.name)}</strong>${r.subtitle ? `<br><span class="muted" style="font-size:12px;font-weight:400">${esc(r.subtitle)}</span>` : ""}</span>
        </button>
      `).join("");
      box._results = results;
      box.hidden = false;
    } catch {
      box.hidden = true;
    }
  }, 320);
});

$("fakeSearchResults").addEventListener("click", (e) => {
  const btn = e.target.closest("[data-fake-pick]");
  if (!btn) return;
  const box = $("fakeSearchResults");
  const r = (box._results || [])[parseInt(btn.dataset.fakePick, 10)];
  if (!r) return;
  $("fakeLat").value = r.latitude;
  $("fakeLng").value = r.longitude;
  if (!$("fakeLabel").value.trim()) $("fakeLabel").value = r.name.slice(0, 80);
  $("fakePlaceQuery").value = r.name;
  $("fakeSelectedSpot").textContent = `Selected: ${r.name}${r.subtitle ? ` (${r.subtitle})` : ""} · ${Number(r.latitude).toFixed(5)}, ${Number(r.longitude).toFixed(5)}`;
  state.fakeLocDirty = true;
  box.hidden = true;
  box.innerHTML = "";
});

$("fakeUseGeoBtn").addEventListener("click", () => {
  if (!navigator.geolocation) {
    showToast("Browser location unavailable", true);
    return;
  }
  $("fakeUseGeoBtn").disabled = true;
  navigator.geolocation.getCurrentPosition((pos) => {
    $("fakeUseGeoBtn").disabled = false;
    $("fakeLat").value = pos.coords.latitude.toFixed(6);
    $("fakeLng").value = pos.coords.longitude.toFixed(6);
    $("fakeSelectedSpot").textContent = `Selected: Current location · ${pos.coords.latitude.toFixed(5)}, ${pos.coords.longitude.toFixed(5)}`;
    state.fakeLocDirty = true;
  }, () => {
    $("fakeUseGeoBtn").disabled = false;
    showToast("Could not get browser location", true);
  }, { enableHighAccuracy: true, timeout: 10000 });
});

$("fakeLocationForm").addEventListener("input", () => { state.fakeLocDirty = true; });
$("fakeLocationForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const lat = parseFloat($("fakeLat").value);
  const lng = parseFloat($("fakeLng").value);
  if (isNaN(lat) || isNaN(lng)) {
    showToast("Search and select a place first", true);
    $("fakePlaceQuery").focus();
    return;
  }
  $("saveFakeLocBtn").disabled = true;
  try {
    const dur = parseInt($("fakeDuration").value, 10) || 0;
    const payload = {
      enabled: true,
      latitude: lat,
      longitude: lng,
      activity_type: $("fakeActivity").value || "stationary",
      label: $("fakeLabel").value.trim()
    };
    if (dur > 0) payload.duration_minutes = dur;
    state.fakeLocation = await api("PUT", "/api/v1/admin/my-location", payload);
    state.fakeJourney = await api("GET", "/api/v1/admin/my-journey").catch(() => ({ active: false, status: "none" }));
    state.fakeLocDirty = false;
    renderFakeLocation();
    renderFakeJourney();
    showToast("Fake location active");
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("saveFakeLocBtn").disabled = false;
  }
});
$("disableFakeLocBtn").addEventListener("click", async () => {
  $("disableFakeLocBtn").disabled = true;
  try {
    state.fakeLocation = await api("DELETE", "/api/v1/admin/my-location");
    state.fakeJourney = await api("GET", "/api/v1/admin/my-journey").catch(() => ({ active: false, status: "none" }));
    state.fakeLocDirty = false;
    renderFakeLocation();
    renderFakeJourney();
    showToast("Fake location turned off — real GPS resumed");
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("disableFakeLocBtn").disabled = false;
  }
});

let fjPollTimer = null;
let fjPreviewTimer = null;

function fmtJourneyDur(sec) {
  sec = Math.max(0, Math.round(sec || 0));
  if (sec < 60) return `${sec}s`;
  const h = Math.floor(sec / 3600);
  const m = Math.ceil((sec % 3600) / 60);
  return h > 0 ? `${h}h ${m}m` : `${m} min`;
}

function fmtJourneyDist(m) {
  if (!m || m <= 0) return "0 m";
  return m >= 1000 ? `${(m / 1000).toFixed(2)} km` : `${Math.round(m)} m`;
}

// DEBUGGING / TESTING ONLY: Web Admin fake journey simulator controls are kept for
// debugging, QA testing, and backward compatibility with earlier debug app builds
// (<= v0.1.71); fake journey UI has been removed from the consumer iOS and Android apps.
function renderFakeJourney() {
  const fj = state.fakeJourney || { active: false, status: "none" };
  const badge = $("fjBadge");
  const status = $("fjStatus");
  const progWrap = $("fjProgressWrap");
  const progBar = $("fjProgressBar");
  const progText = $("fjProgressText");
  const stopHoldBtn = $("fjStopHoldBtn");
  const stopRealBtn = $("fjStopRealBtn");
  const startBtn = $("fjStartBtn");
  if (!badge || !status) return;

  if (fj.active) {
    const pct = Math.round((fj.progress || 0) * 100);
    badge.textContent = `Moving · ${pct}%`;
    badge.className = "pill pill-teal";
    const routeTitle = `${fj.from_label || "Start"} → ${fj.to_label || "Destination"}`;
    status.textContent = `${routeTitle} · ${fj.activity_type} at avg ${Number(fj.avg_speed_kmh || 0).toFixed(1)} km/h`;
    progWrap.hidden = false;
    progBar.style.width = `${pct}%`;
    const curKmh = ((fj.current_speed_mps || 0) * 3.6).toFixed(1);
    progText.textContent = `${fmtJourneyDist(fj.distance_m)} total · ${fmtJourneyDur(fj.remaining_sec)} left · now ${curKmh} km/h` +
      (fj.eta_at ? ` · ETA ${fmtDateTime(fj.eta_at)}` : "");
    stopHoldBtn.hidden = false;
    stopRealBtn.hidden = false;
    startBtn.textContent = "Restart with new route";
    if (!fjPollTimer) {
      fjPollTimer = setInterval(async () => {
        try {
          const fresh = await api("GET", "/api/v1/admin/my-journey");
          state.fakeJourney = fresh;
          if (!fresh.active) {
            clearInterval(fjPollTimer);
            fjPollTimer = null;
            state.fakeLocation = await api("GET", "/api/v1/admin/my-location").catch(() => state.fakeLocation);
            renderFakeLocation();
          }
          renderFakeJourney();
        } catch {
          // ignore transient poll errors
        }
      }, 8000);
    }
  } else {
    if (fjPollTimer) {
      clearInterval(fjPollTimer);
      fjPollTimer = null;
    }
    progWrap.hidden = true;
    stopHoldBtn.hidden = true;
    stopRealBtn.hidden = true;
    startBtn.textContent = "Start fake journey";
    if (fj.status === "completed") {
      badge.textContent = "Arrived";
      badge.className = "pill pill-teal";
      const routeTitle = `${fj.from_label || "Start"} → ${fj.to_label || "Destination"}`;
      status.textContent = `Completed ${routeTitle} (${fmtJourneyDist(fj.distance_m)} at ${Number(fj.avg_speed_kmh || 0).toFixed(1)} km/h).`;
    } else if (fj.status === "cancelled") {
      badge.textContent = "Stopped";
      badge.className = "pill pill-muted";
      status.textContent = "Last fake journey stopped early.";
    } else {
      badge.textContent = "Off";
      badge.className = "pill pill-muted";
      status.textContent = "Off — simulate a natural road-following trip between two places.";
    }
  }

  if (!state.fjDirty && (fj.from_latitude || fj.from_longitude || fj.to_latitude || fj.to_longitude)) {
    $("fjFromLat").value = fj.from_latitude;
    $("fjFromLng").value = fj.from_longitude;
    $("fjToLat").value = fj.to_latitude;
    $("fjToLng").value = fj.to_longitude;
    $("fjFromQuery").value = fj.from_label || "";
    $("fjToQuery").value = fj.to_label || "";
    $("fjFromPicked").textContent = `${fj.from_label ? `${fj.from_label} · ` : ""}${Number(fj.from_latitude).toFixed(5)}, ${Number(fj.from_longitude).toFixed(5)}`;
    $("fjToPicked").textContent = `${fj.to_label ? `${fj.to_label} · ` : ""}${Number(fj.to_latitude).toFixed(5)}, ${Number(fj.to_longitude).toFixed(5)}`;
    if (fj.activity_type) $("fjActivity").value = fj.activity_type;
    if (fj.avg_speed_kmh) $("fjAvgSpeed").value = fj.avg_speed_kmh;
    $("fjHoldAtDest").checked = fj.hold_at_destination !== false;
  }
}

function scheduleFakeJourneyPreview() {
  clearTimeout(fjPreviewTimer);
  const fLat = parseFloat($("fjFromLat").value);
  const fLng = parseFloat($("fjFromLng").value);
  const tLat = parseFloat($("fjToLat").value);
  const tLng = parseFloat($("fjToLng").value);
  const spd = parseFloat($("fjAvgSpeed").value);
  const summary = $("fjPreviewSummary");
  if ([fLat, fLng, tLat, tLng, spd].some(isNaN)) {
    summary.textContent = "Pick a start and destination to preview road distance and travel time.";
    return;
  }
  summary.textContent = "Calculating road route…";
  fjPreviewTimer = setTimeout(async () => {
    try {
      const prev = await api("POST", "/api/v1/admin/my-journey/preview", {
        from_latitude: fLat,
        from_longitude: fLng,
        to_latitude: tLat,
        to_longitude: tLng,
        activity_type: $("fjActivity").value || "driving",
        avg_speed_kmh: spd
      });
      const via = prev.route_source === "osrm" ? "Road route" : "Direct route";
      summary.textContent = `${via} · ${fmtJourneyDist(prev.distance_m)} · ~${fmtJourneyDur(prev.duration_sec)} at avg ${Number(prev.avg_speed_kmh).toFixed(1)} km/h`;
    } catch (err) {
      summary.textContent = err.message || "Could not preview route.";
    }
  }, 320);
}

function bindJourneyPlaceSearch(queryId, resultsId, latId, lngId, pickedId) {
  let timer = null;
  $(queryId).addEventListener("input", () => {
    clearTimeout(timer);
    state.fjDirty = true;
    const q = $(queryId).value.trim();
    const box = $(resultsId);
    if (q.length < 2) {
      box.hidden = true;
      box.innerHTML = "";
      return;
    }
    timer = setTimeout(async () => {
      try {
        const bLat = parseFloat($(latId).value);
        const bLng = parseFloat($(lngId).value);
        const bias = (!isNaN(bLat) && !isNaN(bLng)) ? `&lat=${encodeURIComponent(bLat)}&lng=${encodeURIComponent(bLng)}` : "";
        const data = await api("GET", `/api/v1/places/search?q=${encodeURIComponent(q)}&limit=6${bias}`);
        const results = data.results || [];
        if ($(queryId).value.trim() !== q) return;
        if (!results.length) {
          box.innerHTML = `<p class="muted" style="font-size:12px">No places found for "${esc(q)}".</p>`;
          box.hidden = false;
          return;
        }
        box.innerHTML = results.map((r, i) => `
          <button type="button" class="btn btn-secondary" data-fj-pick="${i}" style="justify-content:flex-start;text-align:left;width:100%;height:auto;padding:8px 12px">
            <span><strong>${esc(r.name)}</strong>${r.subtitle ? `<br><span class="muted" style="font-size:12px;font-weight:400">${esc(r.subtitle)}</span>` : ""}</span>
          </button>
        `).join("");
        box._results = results;
        box.hidden = false;
      } catch {
        box.hidden = true;
      }
    }, 320);
  });

  $(resultsId).addEventListener("click", (e) => {
    const btn = e.target.closest("[data-fj-pick]");
    if (!btn) return;
    const box = $(resultsId);
    const r = (box._results || [])[parseInt(btn.dataset.fjPick, 10)];
    if (!r) return;
    $(latId).value = r.latitude;
    $(lngId).value = r.longitude;
    $(queryId).value = r.name;
    $(pickedId).textContent = `${r.name}${r.subtitle ? ` (${r.subtitle})` : ""} · ${Number(r.latitude).toFixed(5)}, ${Number(r.longitude).toFixed(5)}`;
    state.fjDirty = true;
    box.hidden = true;
    box.innerHTML = "";
    scheduleFakeJourneyPreview();
  });
}

bindJourneyPlaceSearch("fjFromQuery", "fjFromResults", "fjFromLat", "fjFromLng", "fjFromPicked");
bindJourneyPlaceSearch("fjToQuery", "fjToResults", "fjToLat", "fjToLng", "fjToPicked");

$("fjFromUseHereBtn").addEventListener("click", () => {
  const fl = state.fakeLocation;
  if (fl && (fl.latitude || fl.longitude) && fl.enabled) {
    $("fjFromLat").value = fl.latitude;
    $("fjFromLng").value = fl.longitude;
    $("fjFromQuery").value = fl.label || "Current fake spot";
    $("fjFromPicked").textContent = `${fl.label || "Current fake spot"} · ${Number(fl.latitude).toFixed(5)}, ${Number(fl.longitude).toFixed(5)}`;
    state.fjDirty = true;
    scheduleFakeJourneyPreview();
    return;
  }
  if (!navigator.geolocation) {
    showToast("Browser location unavailable", true);
    return;
  }
  $("fjFromUseHereBtn").disabled = true;
  navigator.geolocation.getCurrentPosition((pos) => {
    $("fjFromUseHereBtn").disabled = false;
    $("fjFromLat").value = pos.coords.latitude.toFixed(6);
    $("fjFromLng").value = pos.coords.longitude.toFixed(6);
    $("fjFromQuery").value = "Current location";
    $("fjFromPicked").textContent = `Current location · ${pos.coords.latitude.toFixed(5)}, ${pos.coords.longitude.toFixed(5)}`;
    state.fjDirty = true;
    scheduleFakeJourneyPreview();
  }, () => {
    $("fjFromUseHereBtn").disabled = false;
    showToast("Could not get browser location", true);
  }, { enableHighAccuracy: true, timeout: 10000 });
});

$("fjSwapBtn").addEventListener("click", () => {
  const pairs = [
    ["fjFromLat", "fjToLat"],
    ["fjFromLng", "fjToLng"],
    ["fjFromQuery", "fjToQuery"],
    ["fjFromPicked", "fjToPicked"]
  ];
  for (const [a, b] of pairs) {
    if (a.endsWith("Picked")) {
      const tmp = $(a).textContent;
      $(a).textContent = $(b).textContent;
      $(b).textContent = tmp;
    } else {
      const tmp = $(a).value;
      $(a).value = $(b).value;
      $(b).value = tmp;
    }
  }
  state.fjDirty = true;
  scheduleFakeJourneyPreview();
});

$("fjActivity").addEventListener("change", () => {
  const defaults = { walking: 5, running: 10, driving: 40 };
  const act = $("fjActivity").value;
  if (defaults[act]) $("fjAvgSpeed").value = defaults[act];
  state.fjDirty = true;
  scheduleFakeJourneyPreview();
});

document.querySelectorAll("[data-fj-speed]").forEach((btn) => {
  btn.addEventListener("click", () => {
    $("fjAvgSpeed").value = btn.dataset.fjSpeed;
    state.fjDirty = true;
    scheduleFakeJourneyPreview();
  });
});

["fjAvgSpeed", "fjFromLat", "fjFromLng", "fjToLat", "fjToLng"].forEach((id) => {
  $(id).addEventListener("input", () => {
    state.fjDirty = true;
    scheduleFakeJourneyPreview();
  });
});

$("fakeJourneyForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const fLat = parseFloat($("fjFromLat").value);
  const fLng = parseFloat($("fjFromLng").value);
  const tLat = parseFloat($("fjToLat").value);
  const tLng = parseFloat($("fjToLng").value);
  const spd = parseFloat($("fjAvgSpeed").value);
  if ([fLat, fLng].some(isNaN)) {
    showToast("Pick a start place first", true);
    $("fjFromQuery").focus();
    return;
  }
  if ([tLat, tLng].some(isNaN)) {
    showToast("Pick a destination first", true);
    $("fjToQuery").focus();
    return;
  }
  if (isNaN(spd) || spd < 1 || spd > 180) {
    showToast("Enter an average speed between 1 and 180 km/h", true);
    $("fjAvgSpeed").focus();
    return;
  }
  $("fjStartBtn").disabled = true;
  try {
    state.fakeJourney = await api("POST", "/api/v1/admin/my-journey", {
      from_latitude: fLat,
      from_longitude: fLng,
      from_label: $("fjFromQuery").value.trim().slice(0, 80),
      to_latitude: tLat,
      to_longitude: tLng,
      to_label: $("fjToQuery").value.trim().slice(0, 80),
      activity_type: $("fjActivity").value || "driving",
      avg_speed_kmh: spd,
      hold_at_destination: $("fjHoldAtDest").checked
    });
    state.fakeLocation = await api("GET", "/api/v1/admin/my-location").catch(() => state.fakeLocation);
    state.fjDirty = false;
    renderFakeLocation();
    renderFakeJourney();
    showToast("Fake journey started");
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("fjStartBtn").disabled = false;
  }
});

async function stopFakeJourney(resumeReal) {
  $("fjStopHoldBtn").disabled = true;
  $("fjStopRealBtn").disabled = true;
  try {
    const q = resumeReal ? "?resume_real_gps=true" : "";
    state.fakeJourney = await api("DELETE", `/api/v1/admin/my-journey${q}`);
    state.fakeLocation = await api("GET", "/api/v1/admin/my-location").catch(() => state.fakeLocation);
    state.fjDirty = false;
    renderFakeLocation();
    renderFakeJourney();
    showToast(resumeReal ? "Journey stopped — real GPS resumed" : "Journey stopped — holding at current spot");
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("fjStopHoldBtn").disabled = false;
    $("fjStopRealBtn").disabled = false;
  }
}

$("fjStopHoldBtn").addEventListener("click", () => stopFakeJourney(false));
$("fjStopRealBtn").addEventListener("click", () => stopFakeJourney(true));

$("endpointsTable").addEventListener("click", event => {
  const btn = event.target.closest("[data-copy]");
  if (btn) copyText(btn.dataset.copy, "Copied", btn);
});

async function copyText(text, label, btn) {
  try {
    await navigator.clipboard.writeText(text);
    showToast(label);
    if (btn && !btn.dataset.origLabel) {
      btn.dataset.origLabel = btn.textContent;
      btn.textContent = "✓ Copied";
      btn.classList.add("is-copied");
      setTimeout(() => {
        btn.textContent = btn.dataset.origLabel;
        delete btn.dataset.origLabel;
        btn.classList.remove("is-copied");
      }, 1600);
    }
  } catch {
    showToast("Clipboard unavailable. Select the text and copy it manually.", true);
  }
}

function openPlanModal(userId) {
  const u = state.users.find((x) => x.id === userId);
  if (!u) return;
  state.planTarget = u;
  $("planModalUser").textContent = `${u.display_name || u.username} (@${u.username})`;
  $("planTier").value = u.subscription_tier === "pro_circle" ? "pro_circle" : "pro_individual";
  $("planDuration").value = "30";
  updatePlanControls();
  $("planModal").showModal();
}

function updatePlanControls() {
  const revoke = $("planTier").value === "free";
  $("planDurationWrap").classList.toggle("hidden", revoke);
  $("planSaveBtn").textContent = revoke ? "Revoke manual plan" : "Save plan";
  $("planSaveBtn").classList.toggle("btn-danger-solid", revoke);
}
$("planTier").addEventListener("change", updatePlanControls);
$("planSaveBtn").addEventListener("click", async () => {
  if (!state.planTarget) return;
  $("planSaveBtn").disabled = true;
  try {
    const tier = $("planTier").value;
    const duration_days = tier === "free" ? 0 : parseInt($("planDuration").value, 10) || 0;
    await api("POST", `/api/v1/admin/users/${encodeURIComponent(state.planTarget.id)}/subscription`, { tier, duration_days });
    $("planModal").close();
    showToast(tier === "free" ? "Manual plan revoked" : "Subscription updated");
    await refreshAll();
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("planSaveBtn").disabled = false;
  }
});

function openDeleteModal(userId) {
  const u = state.users.find((x) => x.id === userId);
  if (!u) return;
  state.deleteTarget = u;
  $("deleteModalDesc").textContent = `Permanently delete @${u.username} (${u.display_name || u.username}) and all associated data?`;
  $("deleteConfirmInput").value = "";
  $("deleteConfirmInput").placeholder = u.username;
  $("deleteConfirmBtn").disabled = true;
  $("deleteModal").showModal();
}
function deleteConfirmed() {
  return state.deleteTarget && $("deleteConfirmInput").value.trim().toLowerCase() === state.deleteTarget.username.toLowerCase();
}
$("deleteConfirmInput").addEventListener("input", () => $("deleteConfirmBtn").disabled = !deleteConfirmed());
$("deleteConfirmBtn").addEventListener("click", async () => {
  if (!deleteConfirmed()) return;
  $("deleteConfirmBtn").disabled = true;
  $("deleteConfirmInput").disabled = true;
  try {
    await api("DELETE", `/api/v1/admin/users/${encodeURIComponent(state.deleteTarget.id)}`);
    $("deleteModal").close();
    showToast(`Deleted @${state.deleteTarget.username}`);
    await refreshAll();
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("deleteConfirmInput").disabled = false;
    $("deleteConfirmBtn").disabled = !deleteConfirmed();
  }
});

$("inviteForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if ($("generateBtn").disabled) return;
  $("generateBtn").disabled = true;
  try {
    const inv = await api("POST", "/api/v1/admin/invites", {
      label: $("invLabel").value.trim(),
      max_uses: $("invUses").valueAsNumber,
      ttl_hours: $("invTTL").valueAsNumber
    });
    state.lastInvite = inv;
    $("inviteCreatedURL").textContent = inv.invite_url;
    $("inviteCreatedCode").textContent = inv.short_code;
    $("inviteCreatedBox").hidden = false;
    $("copyInvURLBtn").focus();
    $("invLabel").value = "";
    showToast("Invite link created");
    await refreshAll();
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("generateBtn").disabled = false;
  }
});

$("copyInvURLBtn").addEventListener("click", (e) => state.lastInvite && copyText(state.lastInvite.invite_url, "Invite URL copied", e.currentTarget));
$("copyInvCodeBtn").addEventListener("click", (e) => state.lastInvite && copyText(state.lastInvite.short_code, "Short code copied", e.currentTarget));

$("userSearch").addEventListener("input", (e) => {
  state.userQuery = e.target.value;
  state.userPage = 1;
  renderUsers();
});
$("userFilters").addEventListener("click", (e) => {
  const btn = e.target.closest("button[data-filter]");
  if (!btn) return;
  state.userFilter = btn.dataset.filter;
  state.userPage = 1;
  selectFilter(btn);
  renderUsers();
});
$("userSortSelect").addEventListener("change", (e) => {
  const [by, dir] = e.target.value.split(":");
  if (by && dir) {
    state.userSortBy = by;
    state.userSortDir = dir;
    state.userPage = 1;
    renderUsers();
  }
});

$("refreshBtn").addEventListener("click", refreshAll);

$("logoutBtn").addEventListener("click", async () => {
  if (state.refreshToken) {
    fetch("/api/v1/auth/logout", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ refresh_token: state.refreshToken })
    }).catch(() => {});
  }
  clearSession();
  showLogin();
});

$("loginForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("loginBtn").disabled = true;
  $("loginError").classList.add("hidden");
  try {
    const res = await fetch("/api/v1/auth/login", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        username: $("loginUsername").value.trim(),
        password: $("loginPassword").value,
        device_id: "sanka-admin-web"
      })
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || "Invalid username or password");
    if (!data.user || data.user.role !== "admin") {
      throw new Error("This account does not have Admin permissions.");
    }
    saveSession(data);
    $("loginPassword").value = "";
    showApp();
    await refreshAll();
  } catch (err) {
    $("loginError").textContent = err.message;
    $("loginError").classList.remove("hidden");
  } finally {
    $("loginBtn").disabled = false;
  }
});

// Create User modal
function openCreateUserModal() {
  $("newUsername").value = "";
  $("newDisplayName").value = "";
  $("newPassword").value = "";
  $("newRole").value = "member";
  $("createUserModal").showModal();
}
$("openCreateUserBtn").addEventListener("click", openCreateUserModal);
$("quickCreateUserBtn").addEventListener("click", openCreateUserModal);
$("quickInviteBtn").addEventListener("click", () => {
  setTab("invites");
  $("invLabel").focus();
});
$("quickLogsBtn").addEventListener("click", () => setTab("logs"));
$("createUserForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("createUserSubmitBtn").disabled = true;
  try {
    await api("POST", "/api/v1/admin/users", {
      username: $("newUsername").value.trim(),
      display_name: $("newDisplayName").value.trim(),
      password: $("newPassword").value,
      role: $("newRole").value
    });
    $("createUserModal").close();
    showToast("User account created");
    await refreshAll();
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("createUserSubmitBtn").disabled = false;
  }
});

// Edit Display Name modal
function openEditNameModal(userId) {
  const u = state.users.find((x) => x.id === userId);
  if (!u) return;
  state.editNameTarget = u;
  $("editNameUser").textContent = `@${u.username}`;
  $("editNameInput").value = u.display_name || "";
  $("editNameModal").showModal();
}
$("editNameForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!state.editNameTarget) return;
  $("editNameSaveBtn").disabled = true;
  try {
    await api("PATCH", `/api/v1/admin/users/${encodeURIComponent(state.editNameTarget.id)}`, {
      display_name: $("editNameInput").value.trim()
    });
    $("editNameModal").close();
    showToast(`Display name updated for @${state.editNameTarget.username}`);
    await refreshAll();
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("editNameSaveBtn").disabled = false;
  }
});

// Reset Password modal
function openResetPwModal(userId) {
  const u = state.users.find((x) => x.id === userId);
  if (!u) return;
  state.resetPwTarget = u;
  $("resetPwUser").textContent = `${u.display_name || u.username} (@${u.username})`;
  $("resetPwInput").value = "";
  $("resetPwModal").showModal();
}
$("resetPwForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!state.resetPwTarget) return;
  $("resetPwSaveBtn").disabled = true;
  try {
    await api("POST", `/api/v1/admin/users/${encodeURIComponent(state.resetPwTarget.id)}/password`, {
      password: $("resetPwInput").value
    });
    $("resetPwModal").close();
    showToast(`Password reset for @${state.resetPwTarget.username}`);
    await refreshAll();
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("resetPwSaveBtn").disabled = false;
  }
});

// Activity Logs & Auto-Clear Retention controls
function changeRetention(value) {
  state.retentionDirty = true;
  $("retentionDaysInput").value = value;
  $("cfgAuditRetention").value = value;
}
$("retentionDaysInput").addEventListener("input", e => changeRetention(e.target.value));
document.querySelectorAll("[data-days]").forEach(button => {
  button.addEventListener("click", () => changeRetention(button.dataset.days));
});
$("retentionForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  const days = $("retentionDaysInput").valueAsNumber;
  $("saveRetentionBtn").disabled = true;
  try {
    const res = await api("PATCH", "/api/v1/admin/settings", { audit_log_retention_days: days });
    state.retentionDirty = false;
    state.retentionDays = res.audit_log_retention_days;
    showToast(days === 0 ? "Auto-clear disabled" : `Auto-clear saved (${days} days)`);
    await refreshAll();
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("saveRetentionBtn").disabled = false;
  }
});
function selectFilter(button) {
  button.parentElement.querySelectorAll("button").forEach(item => {
    item.classList.toggle("active", item === button);
    item.setAttribute("aria-pressed", item === button);
  });
}
document.querySelectorAll(".chip-group .active").forEach(selectFilter);
$("logFilters").addEventListener("click", async (e) => {
  const btn = e.target.closest("button[data-logfilter]");
  if (!btn) return;
  state.logFilter = btn.dataset.logfilter;
  selectFilter(btn);
  await refreshAll();
});

// Save full live server configuration
$("settingsForm").addEventListener("input", event => {
  if (event.target === $("cfgAuditRetention")) changeRetention(event.target.value);
  else state.settingsDirty = true;
  $("settingsHint").textContent = "Unsaved changes";
});
$("settingsForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  $("saveServerConfigBtn").disabled = true;
  try {
    await api("PATCH", "/api/v1/admin/settings", {
      registration_mode: $("cfgRegMode").value,
      allow_password_signup: $("cfgAllowPwSignup").checked,
      allow_username_change: $("cfgAllowUsernameChange").checked,
      support_email: $("cfgSupportEmail").value.trim(),
      free_history_days: $("cfgFreeHistory").valueAsNumber,
      free_friend_history_days: $("cfgFreeFriendHistory").valueAsNumber,
      plus_history_days: $("cfgPlusHistory").valueAsNumber,
      pro_history_days: $("cfgProHistory").valueAsNumber,
      free_max_groups: $("cfgFreeGroups").valueAsNumber,
      free_max_bubbles: $("cfgFreeBubbles").valueAsNumber,
      plus_max_bubbles: $("cfgPlusBubbles").valueAsNumber,
      circle_max_members: $("cfgCircleMembers").valueAsNumber,
      audit_log_retention_days: $("cfgAuditRetention").valueAsNumber
    });
    state.settingsDirty = state.retentionDirty = false;
    showToast("Server configuration saved & applied");
    await refreshAll();
  } catch (err) {
    showToast(err.message, true);
  } finally {
    $("saveServerConfigBtn").disabled = false;
  }
});

// Auto-refresh toggle (30s)
$("autoRefreshBtn").addEventListener("change", () => {
  clearInterval(state.autoRefreshTimer);
  if ($("autoRefreshBtn").checked) {
    state.autoRefreshTimer = setInterval(() => {
      if (state.accessToken && !document.hidden && !$("refreshBtn").disabled && !document.querySelector("dialog[open]")) refreshAll();
    }, 30000);
  }
});

// Self-hosted first-run Admin Bootstrap -> redirects directly to /admin
$("bootstrapForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("bootstrapBtn").disabled = true;
  $("bootstrapError").classList.add("hidden");
  try {
    const res = await fetch("/api/v1/auth/bootstrap-admin", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        username: $("bootUsername").value.trim(),
        display_name: $("bootDisplayName").value.trim(),
        password: $("bootPassword").value,
        device_id: "sanka-admin-web"
      })
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || "Could not create admin account");
    saveSession(data);
    window.location.replace("/admin");
  } catch (err) {
    $("bootstrapError").textContent = err.message;
    $("bootstrapError").classList.remove("hidden");
  } finally {
    $("bootstrapBtn").disabled = false;
  }
});

if (state.accessToken && state.me?.role === "admin") {
  showApp();
  refreshAll();
} else {
  showLogin();
}
