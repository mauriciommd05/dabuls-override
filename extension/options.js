const api = globalThis.browser ?? chrome;
const send = (m) => api.runtime.sendMessage(m);
const $ = (id) => document.getElementById(id);
const el = (tag, attrs = {}, ...kids) => { const e = document.createElement(tag); Object.assign(e, attrs); kids.forEach((k) => e.append(k)); return e; };
const NAMES = { adult: "Adult filter", social: "Reels & social", youtube: "Videos", music: "Music" };

let S = null, saved = null, D = null;

const PROT = [
  ["YouTube", "youtube", "youtube", [["blankHome", "Blank home page", "Only a search box where the feed was"], ["hideRecs", "No recommendations", "Nothing beside or under the video, no end-screen grid"],
    ["hideShorts", "No Shorts", "Shorts open in the normal player; shelves removed"], ["blankFeeds", "Blank trending / subscriptions / live", "Search, channels, history and playlists still work"],
    ["noAutoplay", "Autoplay off", "The next video never starts by itself"]]],
  ["Instagram", "instagram", "social", [["blankExplore", "Blank Explore", "Search still works; the grid is gone"], ["blockReelsTab", "Reels feed off", "The Reels tab is hidden and blocked"],
    ["singleReel", "One reel at a time", "A reel a friend sends plays; swiping to the next is stopped"], ["hideSuggested", "Hide suggested posts", "Only people you follow; nothing after “caught up”"]]],
  ["Facebook", "facebook", "social", [["blockReelsTab", "Reels feed off", ""], ["blockWatch", "Video feed off", "Shared videos still open"], ["singleReel", "One reel at a time", ""], ["hideReelShelves", "Hide reel shelves in the feed", ""]]],
  ["X", "x", "social", [["singleVideo", "One video at a time", "Swiping to the next video is stopped"], ["forceFollowing", "Following, not For you", "The algorithmic tab is hidden"],
    ["blankExplore", "Blank Explore", "Search box only"], ["hideTrends", "Hide trends and who-to-follow", ""], ["hideSensitive", "Hide posts with sensitive-media warnings", ""]]]
];

const sw = (obj, key) => { const lab = el("label", { className: "sw" }); const i = el("input", { type: "checkbox", checked: obj[key] !== false }); i.onchange = () => { obj[key] = i.checked; dirty(); }; lab.append(i, el("span")); return lab; };
const rowOf = (t, sm, c) => { const r = el("div", { className: "row" }); const l = el("div", { className: "l" }, el("b", { textContent: t })); if (sm) l.append(el("small", { textContent: sm })); r.append(l, c); return r; };
const num = (o, k, min, max, step = 1, suf = "") => { const w = el("div", { style: "display:flex;align-items:center;gap:8px" }); const i = el("input", { type: "number", min, max, step, value: o[k], style: "width:84px" }); i.oninput = () => { o[k] = Number(i.value); dirty(); }; w.append(i, el("span", { className: "muted", textContent: suf })); return w; };
const time = (o, k) => { const i = el("input", { type: "time", value: o[k] }); i.oninput = () => { o[k] = i.value; dirty(); }; return i; };
const lockTag = (g) => el("span", { className: "lock", textContent: ` · ${NAMES[g].toLowerCase()} password` });

function renderForms() {
  const pf = $("protForm"); pf.innerHTML = "";
  pf.append(el("div", { className: "card" }, el("h3", { textContent: "Porn" }),
    el("p", { className: "muted", textContent: "Always on, no switch. Blocks ~47,500 porn sites (tubes, cams, creator platforms, AI porn generators). On Reddit, X, Tumblr, Imgur and Bluesky, and on any page that labels itself adult, an on-device image model hides pornographic pictures and videos one by one; the rest of the page stays open. Medical, art and text content is not touched. SafeSearch stays on in Google, Bing and DuckDuckGo." })));
  for (const [name, key, grp, items] of PROT) {
    const c = el("div", { className: "card" }, el("h3", {}, name, lockTag(grp)));
    for (const [k, t, sm] of items) c.append(rowOf(t, sm, sw(S[key], k)));
    pf.append(c);
  }
  const lf = $("limForm"); lf.innerHTML = "";
  const m = el("div", { className: "card" }, el("h3", {}, "Music windows (YouTube Music & Spotify)", lockTag("music")),
    el("p", { className: "muted", textContent: "The same allowance in every window, every day. Unused minutes don't carry over. Time counts only while music is playing." }));
  m.append(rowOf("Windows on", "", sw(S.music, "enabled")), rowOf("Minutes per window", "", num(S.music, "minutes", 0, 120, 1, "min")),
    rowOf("New window every", "", num(S.music, "windowHours", 1, 12, 0.5, "hours")), rowOf("First window opens", "", num(S.music, "startHour", 0, 23, 1, ":00")),
    rowOf("Music off after", "", num(S.music, "endHour", 1, 24, 1, ":00")));
  const d = el("div", { className: "card" }, el("h3", { textContent: "Daily allowance" }), el("p", { className: "muted", textContent: "Minutes per day, counted only while the site is in front of you. 0 = no limit." }));
  d.append(rowOf("X", "reels & social password", num(S.daily, "x", 0, 600, 5, "min/day")), rowOf("Instagram", "reels & social password", num(S.daily, "instagram", 0, 600, 5, "min/day")),
    rowOf("Facebook", "reels & social password", num(S.daily, "facebook", 0, 600, 5, "min/day")), rowOf("YouTube", "videos password", num(S.daily, "youtube", 0, 600, 5, "min/day")));
  const q = el("div", { className: "card" }, el("h3", {}, "Quiet hours", lockTag("social")), el("p", { className: "muted", textContent: "X, Instagram, Facebook and YouTube close overnight." }));
  q.append(rowOf("Quiet hours on", "", sw(S.quiet, "enabled")), rowOf("From", "", time(S.quiet, "start")), rowOf("Until", "", time(S.quiet, "end")));
  const it = el("div", { className: "card" }, el("h3", {}, "Pause before opening", lockTag("social")), el("p", { className: "muted", textContent: "Before X, Instagram or Facebook opens, you pick why you're there and wait a few seconds." }));
  it.append(rowOf("Ask why", "", sw(S.intention, "enabled")), rowOf("Wait", "", num(S.intention, "seconds", 0, 60, 1, "sec")), rowOf("Ask again after", "", num(S.intention, "everyMinutes", 5, 240, 5, "min")));
  lf.append(m, d, q, it);

  const ch = $("allowChips"); ch.innerHTML = "";
  if (!S.allowlist.length) ch.append(el("span", { className: "muted", textContent: "None" }));
  S.allowlist.forEach((dmn, i) => { const c = el("span", { className: "chip", textContent: dmn + " " }); const x = el("a", { href: "#", textContent: "✕" }); x.onclick = (e) => { e.preventDefault(); S.allowlist.splice(i, 1); dirty(); renderForms(); }; c.append(x); ch.append(c); });
}

function renderPause() {
  for (const [g, box, what] of [["social", "pauseSocial", "Instagram, Facebook and X rules and limits"], ["youtube", "pauseYoutube", "YouTube rules and daily limit"], ["music", "pauseMusic", "YouTube Music and Spotify windows"]]) {
    const b = $(box); b.innerHTML = "";
    const p = D.settings.paused, on = p[g], until = p[g + "Until"];
    b.append(el("h3", { textContent: `${NAMES[g]}` }), el("p", { className: "muted", textContent: what + "." }));
    if (!D.pw[g]) b.append(el("p", { className: "warn", textContent: "No password set yet: anyone can pause or loosen this area. Set one below." }));
    if (on) {
      b.append(el("p", { className: "ok", textContent: `PAUSED until ${new Date(until).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}` }));
      const r = el("button", { className: "btn solid small", textContent: "Re-lock now" }); r.onclick = async () => { await send({ type: "relock", group: g }); refresh(); }; b.append(r);
    } else {
      const pw = el("input", { type: "password", placeholder: `${NAMES[g]} password`, style: "width:100%" });
      const box2 = el("div", { className: "pausebox" });
      const msg = el("small", { className: "warn" });
      for (const [lab, val] of [["15 min", 15], ["30 min", 30], ["1 hour", 60], ["2 hours", 120], ["Rest of today", "midnight"]]) {
        const bt = el("button", { className: "btn small", textContent: lab });
        bt.onclick = async () => { const r = await send({ type: "pause", group: g, minutes: val, pw: pw.value }); if (r.ok) refresh(); else msg.textContent = "Wrong password."; };
        box2.append(bt);
      }
      b.append(pw, box2, msg);
    }
  }
}

function dirty() { $("savebar").hidden = JSON.stringify(S) === JSON.stringify(saved); }

async function save(pws) {
  const r = await send({ type: "saveSettings", settings: S, pws });
  if (r.ok) { saved = structuredClone(S); dirty(); $("pwModal").classList.remove("on"); return; }
  $("pwList").innerHTML = ""; r.looser.forEach((p) => $("pwList").append(el("span", { className: "chip", textContent: p })));
  const box = $("pwInputs"); box.innerHTML = "";
  for (const g of r.need) box.append(el("input", { type: "password", placeholder: `${NAMES[g]} password`, name: g }));
  $("pwMsg").textContent = pws ? "A password was wrong." : "";
  $("pwModal").classList.add("on"); box.querySelector("input")?.focus();
}

const pad = (n) => String(n).padStart(2, "0");
const key = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const mins = (s) => Math.round((s || 0) / 60);
const sumEv = (day, prefix) => Object.entries(day?.events || {}).filter(([k]) => k.startsWith(prefix)).reduce((a, [, v]) => a + v, 0);

function renderDash(d) {
  const u = d.usage, s = d.settings, today = u[key(new Date())] || { secs: {}, events: {} };
  const p = s.paused;
  $("hdr").innerHTML = "";
  $("hdr").append(el("div", { className: "cursor", textContent: `SYSTEM ARMED · ${new Date().toLocaleDateString()}` }),
    el("div", { textContent: `SOCIAL ${p.social ? "PAUSED" : "LOCKED"} · VIDEOS ${p.youtube ? "PAUSED" : "LOCKED"} · MUSIC ${p.music ? "PAUSED" : "LOCKED"}`, className: p.social || p.youtube || p.music ? "warn" : "ok" }));
  const st = $("stats"); st.innerHTML = "";
  const card = (eb, big, sub, frac) => { const c = el("div", { className: "card stat" }, el("div", { className: "eyebrow", textContent: eb }), el("div", { className: "big", textContent: big }), el("div", { className: "muted", textContent: sub })); if (frac != null) { const b = el("div", { className: "bar" + (frac >= 1 ? " over" : "") }); b.append(el("i", { style: `width:${Math.min(100, frac * 100)}%` })); c.append(b); } return c; };
  for (const [k, n] of [["x", "X"], ["instagram", "Instagram"], ["facebook", "Facebook"], ["youtube", "YouTube"]]) {
    const used = mins(today.secs[k]), cap = s.daily[k];
    st.append(card(n, `${used} min`, cap ? `of ${cap} min today` : "no daily limit", cap ? used / cap : null));
  }
  const mu = d.music;
  st.append(card("Music", mu.ok ? (mu.left != null ? `${Math.ceil(mu.left / 60)} min` : "Open") : "Closed", mu.ok ? (mu.paused ? "paused" : "left in this window") : `back at ${new Date(mu.until).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}`));
  const w = $("week"); w.innerHTML = "";
  const days = [...Array(7)].map((_, i) => { const dt = new Date(); dt.setDate(dt.getDate() - (6 - i)); return dt; });
  const vals = days.map((dt) => { const x = u[key(dt)]?.secs || {}; return mins((x.x || 0) + (x.instagram || 0) + (x.facebook || 0) + (x.youtube || 0)); });
  const max = Math.max(30, ...vals);
  days.forEach((dt, i) => w.append(el("div", {}, el("span", { textContent: vals[i] }), el("b", { style: `height:${(vals[i] / max) * 110}px` }), el("span", { textContent: dt.toLocaleDateString([], { weekday: "short" }).toUpperCase() }))));
  const week = days.map((dt) => u[key(dt)]);
  const tot = (pre) => week.reduce((a, dd) => a + sumEv(dd, pre), 0);
  const adultDays = Object.keys(u).filter((k) => sumEv(u[k], "adult_")).sort();
  const lastAdult = adultDays.length ? new Date(adultDays.at(-1) + "T00:00") : new Date(d.installedAt || Date.now());
  const clean = Math.max(0, Math.floor((new Date(key(new Date()) + "T00:00") - lastAdult) / 86400000));
  const wn = $("wins"); wn.innerHTML = "";
  wn.append(card("Clean streak", `${clean} day${clean === 1 ? "" : "s"}`, "since the last blocked porn site or image"), card("Swipes stopped", String(tot("swipe_")), "this week"),
    card("Feeds refused", String(tot("reels_tab_") + tot("limit_")), "reels tabs and limits, this week"), card("Habits caught", String(tot("intent_bored")), "times you chose “just bored” and left"));
}

// ---------- phone (Android app only) ----------
const STEPS = [
  ["accessibility", "Accessibility service on", "Settings → Accessibility → DABUL's Override → on. Greyed out? Tap “Allow restricted” first (App info → ⋮ menu → Allow restricted settings).", "accessibility", "restricted"],
  ["admin", "Uninstall protection on", "Stops the app being uninstalled without the adult-filter password.", "admin"],
  ["dns", "Filtered DNS on", "Blocks porn sites in every app. Tap Fix (the address is copied): Private DNS → Private DNS provider hostname → paste → Save.", "dns"],
  ["music", "Music windows on", "Lets the app pause YouTube Music and Spotify when a window is used up: Notification access → DABUL's Override → on.", "music"],
  ["battery", "Battery: unrestricted", "Keeps Override running in every battery mode. Tap Fix → Allow. For Extreme Battery Saver: Settings → Battery → Battery Saver → Extreme Battery Saver → Essential apps → add DABUL's Override (and Shizuku).", "battery"]
];
function renderPhone(st) {
  if (!window.__custosAndroid || !st) return;
  $("phoneTab").hidden = false;
  const L = $("phoneList"); L.innerHTML = "";
  for (const [k, title, help, fix, fix2] of STEPS) {
    const r = el("div", { className: "row" });
    const l = el("div", { className: "l" }, el("b", { textContent: (st[k] ? "[✓] " : "[ ] ") + title, className: st[k] ? "ok" : "" }), el("small", { textContent: help }));
    const btns = el("div", { style: "display:flex;gap:6px;flex-wrap:wrap;justify-content:flex-end" });
    if (!st[k] && fix) { const b = el("button", { className: "btn small", textContent: "Fix" }); b.onclick = () => send({ type: "phoneFix", what: fix }); btns.append(b); }
    if (!st[k] && fix2) { const b = el("button", { className: "btn small ghost", textContent: "Allow restricted" }); b.onclick = () => send({ type: "phoneFix", what: fix2 }); btns.append(b); }
    r.append(l, btns); L.append(r);
  }
  if (st.dns) L.append(el("p", { className: "muted", textContent: st.dnsAuto ? "DNS self-repair is on: if it's ever changed, the app puts it back." : "Tip: DNS self-repair can be switched on once over USB (see the setup guide)." }));
  $("detOn").checked = !!st.detective;
  send({ type: "detectiveReport" }).then((r) => { if (r && $("detText")) $("detText").value = r.text || ""; });
  renderFull(st);
}
const FULL = [
  ["fullPaired", "Pair with Wireless debugging (one time)", "On Wi-Fi: Developer options → turn on USB debugging and Wireless debugging. Tap Pair → in Settings tap the words “Wireless debugging” → “Pair device with pairing code” → pull down the notification from Override → Enter code → type the 6 digits.", "fullPair", "Pair"],
  ["fullConnected", "Connected", "Happens by itself while Wireless debugging is on.", "fullConnect", "Connect now"],
  ["fullAuto", "Automatic after restarts", "Switches on by itself after the first connection: from then on, Override turns Wireless debugging back on whenever you're on Wi-Fi.", null, ""]
];
function renderFull(st) {
  const B = $("fullBox"); B.innerHTML = "";
  B.append(el("h3", { textContent: "Chrome Full mode (recommended)" }),
    el("p", { className: "muted", textContent: "Runs the exact same filters as your laptop inside Chrome on the phone: blank YouTube home, no recommendations, no suggested posts, no reels feed, one reel at a time. Shizuku is no longer needed. Without Full mode, the app covers parts of the screen and stops swipes." }));
  for (const [k, title, help, fix, label] of FULL) {
    const r = el("div", { className: "row" });
    r.append(el("div", { className: "l" }, el("b", { textContent: (st[k] ? "[✓] " : "[ ] ") + title, className: st[k] ? "ok" : "" }), el("small", { textContent: help })));
    if (!st[k] && fix) { const b = el("button", { className: "btn small", textContent: label }); b.onclick = () => send({ type: "phoneFix", what: fix }); r.append(b); }
    B.append(r);
  }
  const fs = st.fullStatus || {};
  B.append(el("p", { className: st.fullActive ? "ok" : "warn",
    textContent: st.fullActive ? `FULL MODE ACTIVE · ${fs.tabs || 0} social tab(s) protected` : st.fullConnected ? `Connected · open YouTube or Instagram in Chrome to start. Basic protection is on meanwhile.${fs.error ? " (" + fs.error + ")" : ""}` : "FULL MODE OFF · basic protection only" }));
  if (st.fullConnected) B.append(el("small", { className: "muted", textContent: `Chrome check: ${(fs.sockets || []).join(",") || "—"} · pages ${fs.pages ?? "?"} · social ${fs.social ?? "?"} · attached ${fs.attached ?? 0}${fs.tabError ? " · tab error: " + fs.tabError : ""}` }));
}
document.addEventListener("click", (e) => { const f = e.target.closest?.("[data-fix]"); if (f) send({ type: "phoneFix", what: f.dataset.fix }); });
$("detOn").onchange = (e) => send({ type: "detective", on: e.target.checked });

async function refresh() { D = await send({ type: "dashboard" }); renderDash(D); renderPause(); renderPhone(D.phone); }
window.__refreshPhone = refresh;

async function boot() {
  if (window.__custosAndroid) document.documentElement.classList.add("android");
  D = await send({ type: "dashboard" });
  if (!D.pw.adult) { $("setupView").hidden = false; $("mainView").hidden = true; }
  if (window.__custosAndroid) $("phoneFirstBox").hidden = false;
  S = structuredClone(D.settings); delete S.paused; saved = structuredClone(S);
  renderForms(); renderDash(D); renderPause(); renderPhone(D.phone);
  if (window.__custosAndroid && D.pw.adult && !(D.phone || {}).accessibility) document.querySelector('[data-tab=phone]').click();
}

document.querySelectorAll("nav button").forEach((b) => b.onclick = () => {
  document.querySelectorAll("nav button").forEach((x) => x.classList.toggle("on", x === b));
  document.querySelectorAll("section").forEach((s) => s.classList.toggle("on", s.id === b.dataset.tab));
});
$("save").onclick = () => save();
$("pwOk").onclick = () => { const pws = {}; $("pwInputs").querySelectorAll("input").forEach((i) => pws[i.name] = i.value); save(pws); };
$("pwCancel").onclick = () => $("pwModal").classList.remove("on");
$("allowAdd").onclick = () => {
  const v = $("allowIn").value.trim().toLowerCase().replace(/^https?:\/\//, "").replace(/^www\./, "").split("/")[0];
  if (v && /^[a-z0-9.-]+\.[a-z]{2,}$/.test(v) && !S.allowlist.includes(v)) { S.allowlist.push(v); $("allowIn").value = ""; dirty(); renderForms(); }
};
$("setupSave").onclick = async () => {
  const pairs = [["adult", "pa"], ["social", "ps"], ["youtube", "py"], ["music", "pm"]];
  for (const [g, p] of pairs) {
    const a = $(p + "1").value, b = $(p + "2").value;
    if (g === "adult" && a.length < 8) return ($("setupMsg").textContent = "Adult-filter password: at least 8 characters.");
    if (a && a.length < 6) return ($("setupMsg").textContent = `${NAMES[g]} password: at least 6 characters.`);
    if (a !== b) return ($("setupMsg").textContent = `${NAMES[g]}: the two entries don't match.`);
  }
  for (const [g, p] of pairs) { const a = $(p + "1").value; if (a) await send({ type: "pwSet", group: g, pw: a }); }
  $("setupView").hidden = true; $("mainView").hidden = false; history.replaceState(null, "", "options.html");
  await refresh();
  if (window.__custosAndroid) document.querySelector("[data-tab=phone]").click();
};
$("phoneFirst").onclick = async () => {
  $("setupView").hidden = true; $("mainView").hidden = false;
  await refresh(); document.querySelector("[data-tab=phone]").click();
};
$("cSave").onclick = async () => {
  if ($("cNew").value.length < 6) return ($("cMsg").textContent = "Use at least 6 characters.");
  const r = await send({ type: "pwSet", group: $("cGroup").value, old: $("cOld").value, pw: $("cNew").value });
  $("cMsg").textContent = r.ok ? "Saved." : "Current password is wrong.";
  if (r.ok) { $("cOld").value = $("cNew").value = ""; refresh(); }
};
boot();
setInterval(refresh, 30000);
