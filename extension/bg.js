// DABUL's — background worker (Chrome service worker / Firefox event page)
const api = globalThis.browser ?? chrome;

const DEFAULTS = {
  youtube: { blankHome: true, hideRecs: true, hideShorts: true, blankFeeds: true, noAutoplay: true },
  instagram: { blankExplore: true, blockReelsTab: true, singleReel: true, hideSuggested: false },
  facebook: { blockReelsTab: true, blockWatch: true, singleReel: true, hideReelShelves: true },
  x: { singleVideo: true, forceFollowing: false, blankExplore: false, hideTrends: false, hideSensitive: true },
  music: { enabled: false, minutes: 15, windowHours: 5, startHour: 7, endHour: 22 },
  daily: { x: 0, instagram: 0, facebook: 0, youtube: 0 }, // minutes per day; 0 = no limit
  quiet: { enabled: false, start: "23:30", end: "07:00" },
  intention: { enabled: false, seconds: 8, everyMinutes: 30 },
  allowlist: []
};
const SITES = ["x", "instagram", "facebook", "youtube", "music"];

// Four independent passwords. adult = set by the guardian, never shared. social / youtube / music = pausable.
const GROUPS = ["adult", "social", "youtube", "music"];
const PAUSABLE = ["social", "youtube", "music"];
function groupOf(path) {
  if (/^music\b/.test(path)) return "music";
  if (/^youtube\b|^daily\.youtube/.test(path)) return "youtube";
  if (/^(instagram|facebook|x|quiet|intention)\b|^daily\.|^phone\.blockedApps/.test(path)) return "social";
  return "adult";
}

const get = async (k) => (await api.storage.local.get(k))[k];
const set = (o) => api.storage.local.set(o);

async function rawSettings() {
  const s = (await get("settings")) || {};
  const out = structuredClone(DEFAULTS);
  for (const k of Object.keys(s)) {
    if (out[k] && typeof out[k] === "object" && !Array.isArray(out[k])) Object.assign(out[k], s[k]);
    else out[k] = s[k];
  }
  return out;
}
async function pausedState() {
  const p = (await get("paused")) || {};
  const now = Date.now();
  const out = {};
  for (const g of PAUSABLE) { out[g] = (p[g] || 0) > now; out[g + "Until"] = p[g] || 0; }
  return out;
}
async function settings() { return { ...(await rawSettings()), paused: await pausedState() }; }

const pad = (n) => String(n).padStart(2, "0");
const dayKey = (d = new Date()) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const minutesOfDay = (hhmm) => { const [h, m] = hhmm.split(":").map(Number); return h * 60 + m; };

function inQuiet(q, now = new Date()) {
  if (!q.enabled) return false;
  const t = now.getHours() * 60 + now.getMinutes(), a = minutesOfDay(q.start), b = minutesOfDay(q.end);
  return a <= b ? t >= a && t < b : t >= a || t < b;
}

// Music: equal windows of `windowHours` from startHour until endHour, each with the same allowance.
function musicWindow(m, now = new Date()) {
  const h = now.getHours() + now.getMinutes() / 60;
  if (h < m.startHour || h >= m.endHour) {
    const next = new Date(now);
    if (h >= m.endHour) next.setDate(next.getDate() + 1);
    next.setHours(m.startHour, 0, 0, 0);
    return { open: false, nextAt: next.getTime() };
  }
  const idx = Math.floor((h - m.startHour) / m.windowHours);
  const endH = Math.min(m.startHour + (idx + 1) * m.windowHours, m.endHour);
  const end = new Date(now); end.setHours(Math.floor(endH), Math.round((endH % 1) * 60), 0, 0);
  return { open: true, key: `${dayKey(now)}#${idx}`, endsAt: end.getTime() };
}

async function usage() { return (await get("usage")) || {}; }
async function bump(path, amount = 1) {
  const u = await usage(), d = dayKey();
  u[d] ??= { secs: {}, events: {} };
  const [group, name] = path.split(".");
  u[d][group][name] = (u[d][group][name] || 0) + amount;
  const keys = Object.keys(u).sort();
  while (keys.length > 120) delete u[keys.shift()];
  await set({ usage: u });
}

async function status(site) {
  const s = await rawSettings(), p = await pausedState(), now = new Date();
  if (p[site === "music" ? "music" : site === "youtube" ? "youtube" : "social"]) return { ok: true, paused: true };
  const today = (await usage())[dayKey()] || { secs: {}, events: {} };

  if (site !== "music" && inQuiet(s.quiet, now)) {
    const [h, m] = s.quiet.end.split(":").map(Number);
    const until = new Date(now);
    if (now.getHours() * 60 + now.getMinutes() >= minutesOfDay(s.quiet.start)) until.setDate(until.getDate() + 1);
    until.setHours(h, m, 0, 0);
    return { ok: false, reason: "quiet", until: until.getTime() };
  }
  if (site === "music") {
    if (!s.music.enabled) return { ok: true };
    const w = musicWindow(s.music, now);
    if (!w.open) return { ok: false, reason: "music-closed", until: w.nextAt };
    const used = ((await get("musicWin")) || {})[w.key] || 0;
    const left = s.music.minutes * 60 - used;
    return left <= 0 ? { ok: false, reason: "music-budget", until: w.endsAt } : { ok: true, left, endsAt: w.endsAt };
  }
  const cap = s.daily[site] || 0;
  if (cap > 0) {
    const used = today.secs[site] || 0;
    if (used >= cap * 60) { const mid = new Date(now); mid.setHours(24, 0, 0, 0); return { ok: false, reason: "daily", until: mid.getTime(), cap }; }
    return { ok: true, left: cap * 60 - used };
  }
  return { ok: true };
}

async function beat(site, secs) {
  if (!SITES.includes(site)) return { ok: true };
  secs = Math.min(Math.max(secs, 0), 30);
  await bump(`secs.${site}`, secs);
  if (site === "music") {
    const w = musicWindow((await rawSettings()).music);
    if (w.open) {
      const mw = (await get("musicWin")) || {};
      mw[w.key] = (mw[w.key] || 0) + secs;
      for (const k of Object.keys(mw)) if (!k.startsWith(dayKey())) delete mw[k];
      await set({ musicWin: mw });
    }
  }
  return status(site);
}

async function intentionNeeded(site) {
  const s = await rawSettings(), p = await pausedState();
  if (p.social || !s.intention.enabled || !["x", "instagram", "facebook"].includes(site)) return { need: false };
  const last = (await get("intentionAt")) || {};
  return { need: !(last[site] && Date.now() - last[site] < s.intention.everyMinutes * 60000), seconds: s.intention.seconds };
}
async function intentionDone(site, reason) {
  const last = (await get("intentionAt")) || {};
  last[site] = Date.now(); await set({ intentionAt: last });
  await bump(`events.intent_${reason}`);
}

// ---------- passwords (PBKDF2-SHA256) ----------
async function hashPw(pw, saltB64, iterations = 210000) {
  const salt = saltB64 ? Uint8Array.from(atob(saltB64), (c) => c.charCodeAt(0)) : crypto.getRandomValues(new Uint8Array(16));
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(pw), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits({ name: "PBKDF2", salt, iterations, hash: "SHA-256" }, key, 256);
  const b64 = (a) => btoa(String.fromCharCode(...new Uint8Array(a)));
  return { salt: b64(salt), hash: b64(bits), iterations };
}
async function passwords() { return (await get("passwords")) || {}; }
async function checkPw(group, pw) {
  const g = (await passwords())[group];
  if (!g) return true; // no password set for this group
  const h = await hashPw(pw || "", g.salt, g.iterations);
  if (h.hash !== g.hash) { await new Promise((r) => setTimeout(r, 1500)); await bump(`events.pw_fail_${group}`); return false; }
  return true;
}

// ---------- rules ----------
async function syncAllowlist() {
  const s = await rawSettings();
  const add = s.allowlist.length
    ? [{ id: 9001, priority: 10, action: { type: "allow" }, condition: { requestDomains: s.allowlist, resourceTypes: ["main_frame", "sub_frame", "image", "media", "script", "xmlhttprequest", "object", "other"] } }]
    : [];
  await api.declarativeNetRequest.updateDynamicRules({ removeRuleIds: [9001], addRules: add });
}
async function syncExtraRules() {
  // YouTube Shorts open in the normal player (one video, no swiping). 8001 was an old rule, removed.
  // Chrome/Edge build: no YouTube rules (another extension does it). Firefox build (phone): Shorts open in the normal player.
  const hasYT = (api.runtime.getManifest().content_scripts || []).some((c) => c.matches.some((m) => m.includes("youtube.com")));
  const rules = [{ id: 8002, priority: 2, action: { type: "redirect", redirect: { regexSubstitution: "https://\\1youtube.com/watch?v=\\2" } },
    condition: { regexFilter: "^https?://(www\\.|m\\.)?youtube\\.com/shorts/([A-Za-z0-9_-]{6,})", resourceTypes: ["main_frame"] } }];
  const paused = (await pausedState()).youtube;
  await api.declarativeNetRequest.updateDynamicRules({ removeRuleIds: [8001, 8002], addRules: hasYT && !paused ? rules : [] });
}

function isLooser(a, b, path = "") {
  const out = [];
  for (const k of new Set([...Object.keys(a || {}), ...Object.keys(b || {})])) {
    if (k === "paused") continue;
    const p = path ? `${path}.${k}` : k, x = a?.[k], y = b?.[k];
    if (Array.isArray(x) || Array.isArray(y)) { if ((y || []).some((v) => !(x || []).includes(v))) out.push(p); }
    else if (x && typeof x === "object") out.push(...isLooser(x, y, p));
    else if (typeof x === "boolean") { if (x && !y) out.push(p); }
    else if (typeof x === "number") {
      if (p.startsWith("daily.")) { if (x > 0 && (y === 0 || y > x)) out.push(p); }
      else if (/(minutes|Minutes|endHour)/.test(p) && y > x) out.push(p);
      else if (/(windowHours|seconds|startHour)/.test(p) && y < x) out.push(p);
    } else if (typeof x === "string" && x !== y) out.push(p);
  }
  return out;
}

async function b64Image(url) {
  const r = await fetch(url, { credentials: "omit" });
  if (!r.ok) return null;
  const buf = new Uint8Array(await r.arrayBuffer());
  if (buf.length > 6e6) return null;
  let s = ""; for (let i = 0; i < buf.length; i += 0x8000) s += String.fromCharCode(...buf.subarray(i, i + 0x8000));
  return { b64: btoa(s), mime: r.headers.get("content-type") || "image/jpeg" };
}

// ---------- messages ----------
api.runtime.onMessage.addListener((msg, sender, reply) => {
  (async () => {
    switch (msg.type) {
      case "settings": return settings();
      case "status": return status(msg.site);
      case "beat": return beat(msg.site, msg.secs);
      case "event": return bump(`events.${msg.name}`);
      case "intentionNeeded": return intentionNeeded(msg.site);
      case "intentionDone": return intentionDone(msg.site, msg.reason);
      case "musicInfo": return status("music");
      case "fetchImage": try { return await b64Image(msg.url); } catch { return null; }
      case "strictPage": // self-labelled adult page: check every image on it
        if (sender.tab?.id == null) return null;
        await api.scripting.executeScript({ target: { tabId: sender.tab.id }, func: () => { window.__custosStrictPage = true; } });
        await api.scripting.executeScript({ target: { tabId: sender.tab.id }, files: ["sites/imageguard.js"] });
        return { ok: true };
      case "closeTab": return sender.tab?.id != null ? api.tabs.remove(sender.tab.id) : null;
      case "pwState": { const p = await passwords(); return Object.fromEntries(GROUPS.map((g) => [g, !!p[g]])); }
      case "pwSet": {
        const p = await passwords();
        if (!GROUPS.includes(msg.group)) return { ok: false };
        if (p[msg.group] && !(await checkPw(msg.group, msg.old))) return { ok: false, reason: "wrong" };
        p[msg.group] = await hashPw(msg.pw); await set({ passwords: p });
        return { ok: true };
      }
      case "pause": { // group: social | youtube ; minutes or "midnight"
        if (!PAUSABLE.includes(msg.group)) return { ok: false };
        if (!(await checkPw(msg.group, msg.pw))) return { ok: false, reason: "wrong" };
        const until = msg.minutes === "midnight" ? new Date().setHours(23, 59, 59, 0) : Date.now() + Math.min(msg.minutes, 240) * 60000;
        const p = (await get("paused")) || {}; p[msg.group] = until; await set({ paused: p });
        await bump(`events.pause_${msg.group}`); await syncExtraRules();
        api.alarms.create(`relock_${msg.group}`, { when: until + 1000 });
        return { ok: true, until };
      }
      case "relock": { const p = (await get("paused")) || {}; delete p[msg.group]; await set({ paused: p }); await syncExtraRules(); return { ok: true }; }
      case "saveSettings": {
        const cur = await rawSettings();
        const next = { ...msg.settings }; delete next.paused;
        const looser = isLooser(cur, next);
        const need = [...new Set(looser.map(groupOf))];
        const failed = [];
        for (const g of need) if (!(await checkPw(g, msg.pws?.[g]))) failed.push(g);
        if (failed.length) return { ok: false, looser, need: failed };
        await set({ settings: next }); await syncAllowlist();
        return { ok: true, looser };
      }
      case "dashboard": { const p = await passwords(); return { usage: await usage(), settings: await settings(), music: await status("music"), pw: Object.fromEntries(GROUPS.map((g) => [g, !!p[g]])), installedAt: await get("installedAt") }; }
    }
  })().then(reply, (e) => reply({ error: String(e) }));
  return true;
});

api.alarms.onAlarm.addListener((a) => { if (a.name.startsWith("relock_")) syncExtraRules(); });

api.runtime.onInstalled.addListener(async ({ reason }) => {
  if (!(await get("installedAt"))) await set({ installedAt: Date.now() });
  // migrate v1 single guardian password -> adult password
  const old = await get("guardian");
  if (old && !(await passwords()).adult) { await set({ passwords: { adult: old } }); await api.storage.local.remove("guardian"); }
  // v1.2: no limits, no quiet hours, no "why now?" pause, no music windows (only porn + Instagram/X rules)
  if (!(await get("v12b"))) {
    const cur = (await get("settings")) || {};
    cur.daily = { x: 0, instagram: 0, facebook: 0, youtube: 0 };
    cur.quiet = { ...(cur.quiet || {}), enabled: false };
    cur.intention = { ...(cur.intention || {}), enabled: false };
    cur.music = { ...(cur.music || {}), enabled: false };
    // only what was asked for: Instagram Explore/Reels/one-reel and X one-video (+ porn-related hiding)
    cur.instagram = { ...(cur.instagram || {}), hideSuggested: false };
    cur.x = { ...(cur.x || {}), forceFollowing: false, blankExplore: false, hideTrends: false };
    await set({ settings: cur, v12b: true });
  }
  await syncAllowlist(); await syncExtraRules();
  if (reason === "install") api.tabs.create({ url: api.runtime.getURL("options.html#setup") });
});
