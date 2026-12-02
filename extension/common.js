// DABUL's Override — shared helpers for content scripts
(() => {
  if (window.__custos) return;
  const api = globalThis.browser ?? chrome;
  const send = (msg) => new Promise((res) => {
    try { const p = api.runtime.sendMessage(msg, (r) => res(r)); if (p?.then) p.then(res, () => res(null)); }
    catch { res(null); }
  });

  let settingsP = null;
  const settings = () => (settingsP ??= send({ type: "settings" }));

  const fmtClock = (ts) => new Date(ts).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  const fmtMin = (secs) => `${Math.max(0, Math.ceil(secs / 60))} min`;

  // ---- URL change watcher (works for SPAs) ----
  const urlCbs = [];
  let lastUrl = location.href;
  const fire = () => { if (location.href !== lastUrl) { const prev = lastUrl; lastUrl = location.href; urlCbs.forEach((f) => f(location.href, prev)); } };
  setInterval(fire, 300);
  addEventListener("popstate", fire);
  const onUrl = (f) => { urlCbs.push(f); f(location.href, null); };

  // remember last user click on a link (to tell a deliberate tap from a swipe)
  let lastClick = { t: 0, href: "" };
  addEventListener("click", (e) => {
    const a = e.target.closest?.("a[href]");
    lastClick = { t: Date.now(), href: a ? a.getAttribute("href") : "" };
  }, true);

  const pauseMedia = () => document.querySelectorAll("video,audio").forEach((m) => { try { m.pause(); } catch {} });

  // ---- full-screen overlay (shadow DOM so sites can't restyle it) ----
  let overlayHost = null;
  function overlay({ title, text, until, buttons = [], keepPausing = true, id = "main" }) {
    closeOverlay();
    overlayHost = document.createElement("custos-overlay");
    overlayHost.dataset.id = id;
    const root = overlayHost.attachShadow({ mode: "closed" });
    root.innerHTML = `
      <style>
        :host{all:initial}
        .wrap{position:fixed;inset:0;z-index:2147483647;display:flex;align-items:center;justify-content:center;
          background:repeating-linear-gradient(180deg,rgba(0,0,0,.07) 0 1px,transparent 1px 3px),rgba(36,47,54,.97);
          font:14px/1.6 ui-monospace,"Cascadia Mono",Consolas,"Roboto Mono",monospace;color:#BFE6C6}
        .card{position:relative;max-width:440px;margin:24px;padding:26px 24px;background:linear-gradient(180deg,#2E3B43,#2A363D);border:1px solid #4A5D67;border-radius:6px;
          box-shadow:0 0 0 1px rgba(124,199,188,.08),0 20px 60px rgba(0,0,0,.35)}
        .card:before,.card:after{content:"";position:absolute;width:12px;height:12px;border:solid #7CC7BC;opacity:.75}
        .card:before{top:-1px;left:-1px;border-width:2px 0 0 2px} .card:after{bottom:-1px;right:-1px;border-width:0 2px 2px 0}
        .top{display:flex;align-items:center;gap:12px;margin-bottom:14px}
        img{width:42px;height:42px;border-radius:9px;box-shadow:0 0 0 1px #5E7480}
        .eb{font-weight:700;font-size:11px;letter-spacing:.22em;color:#E3B65B;text-transform:uppercase}
        h1{font:700 18px/1.3 inherit;letter-spacing:.06em;text-transform:uppercase;margin:0 0 8px;color:#DCEFD9}
        p{margin:0 0 6px;color:#8BA49C}
        .until{margin:12px 0 0;font-size:12px;letter-spacing:.14em;text-transform:uppercase;color:#E3B65B}
        .btns{display:flex;flex-direction:column;gap:8px;margin-top:18px}
        button{all:unset;cursor:pointer;padding:11px 14px;border-radius:4px;border:1px solid #E3B65B;background:#E3B65B;color:#26302F;
          font-weight:700;font-size:12px;letter-spacing:.12em;text-transform:uppercase;text-align:center}
        button.ghost{background:transparent;color:#7CC7BC;border-color:#5E7480}
        button:disabled{opacity:.4;cursor:default}
      </style>
      <div class="wrap"><div class="card">
        <div class="top"><img alt=""><div class="eb">DABUL's Override // intercept</div></div>
        <h1></h1><p class="text"></p>
        <div class="until"></div>
        <div class="btns"></div>
      </div></div>`;
    root.querySelector("img").src = api.runtime.getURL("icons/128.png");
    root.querySelector("h1").textContent = title;
    root.querySelector(".text").textContent = text || "";
    root.querySelector(".until").textContent = until ? `Back at ${fmtClock(until)}` : "";
    const box = root.querySelector(".btns");
    for (const b of buttons) {
      const el = document.createElement("button");
      el.textContent = b.label;
      if (b.ghost) el.className = "ghost";
      if (b.delay) {
        el.disabled = true; let n = b.delay; const base = b.label;
        el.textContent = `${base} (${n})`;
        const t = setInterval(() => { n--; if (n <= 0) { clearInterval(t); el.disabled = false; el.textContent = base; } else el.textContent = `${base} (${n})`; }, 1000);
      }
      el.addEventListener("click", () => b.onClick?.());
      box.appendChild(el);
    }
    (document.documentElement || document).appendChild(overlayHost);
    pauseMedia();
    if (keepPausing) overlayHost._t = setInterval(pauseMedia, 700);
    return overlayHost;
  }
  function closeOverlay() { if (overlayHost) { clearInterval(overlayHost._t); overlayHost.remove(); overlayHost = null; } }
  const overlayOpen = () => !!overlayHost && document.contains(overlayHost);

  function toast(text) {
    const t = document.createElement("custos-toast");
    const r = t.attachShadow({ mode: "closed" });
    r.innerHTML = `<style>div{position:fixed;left:50%;bottom:28px;transform:translateX(-50%);z-index:2147483647;background:#2E3B43;color:#E3B65B;border:1px solid #E3B65B;
      padding:9px 16px;border-radius:4px;font:700 12px ui-monospace,Consolas,"Roboto Mono",monospace;letter-spacing:.1em;text-transform:uppercase}</style><div></div>`;
    r.querySelector("div").textContent = text;
    document.documentElement.appendChild(t);
    setTimeout(() => t.remove(), 3200);
  }

  const REASON = {
    quiet: ["Quiet hours", "Social apps rest at night so you sleep and start the day on your own terms."],
    daily: ["That's today's allowance", "You set a daily limit for this site. It resets at midnight."],
    "music-budget": ["Music break", "You've used this window's music. A new window opens soon."],
    "music-closed": ["Music is off right now", "Music opens again in the morning window."]
  };

  function blockedOverlay(st, site) {
    const [title, text] = REASON[st.reason] || ["Not now", ""];
    overlay({ title, text, until: st.until, id: "limit", buttons: [
      { label: "Close this tab", onClick: () => { location.href = api.runtime.getURL(`blocked.html?r=${st.reason}&s=${site}`); } }
    ]});
    send({ type: "event", name: `limit_${site}` });
  }

  // ---- time tracker / limit enforcer ----
  function track(site, isActive = () => document.visibilityState === "visible" && document.hasFocus()) {
    const STEP = 15;
    let last = Date.now();
    const check = async () => {
      const st = await send({ type: "status", site });
      if (st && !st.ok) blockedOverlay(st, site);
      else if (overlayOpen() && overlayHost?.dataset.id === "limit") closeOverlay();
    };
    check();
    setInterval(async () => {
      const now = Date.now(); const dt = Math.round((now - last) / 1000); last = now;
      if (!isActive()) return;
      const st = await send({ type: "beat", site, secs: Math.min(dt, STEP * 2) });
      if (st && !st.ok && !(overlayOpen() && overlayHost?.dataset.id === "limit")) blockedOverlay(st, site);
    }, STEP * 1000);
    document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible") { last = Date.now(); check(); } });
  }

  // ---- "why are you opening this?" prompt ----
  async function intention(site, label) {
    const r = await send({ type: "intentionNeeded", site });
    if (!r?.need) return;
    const done = (reason) => { send({ type: "intentionDone", site, reason }); closeOverlay(); };
    const go = () => overlay({
      id: "intent", keepPausing: true,
      title: `Why ${label}, right now?`,
      text: "Pick the honest answer. One breath before you go in.",
      buttons: [
        { label: "Reply to a message", delay: r.seconds, onClick: () => done("message") },
        { label: "See what friends posted", delay: r.seconds, onClick: () => done("friends") },
        { label: "Post or look up something specific", delay: r.seconds, onClick: () => done("specific") },
        { label: "Honestly, just bored", ghost: true, onClick: () => { send({ type: "intentionDone", site, reason: "bored" }); location.href = api.runtime.getURL("blocked.html?r=bored&s=" + site); } }
      ]
    });
    if (document.documentElement) go(); else addEventListener("DOMContentLoaded", go, { once: true });
  }

  // ---- utilities ----
  const css = (text) => { const s = document.createElement("style"); s.textContent = text; (document.head || document.documentElement).appendChild(s); return s; };
  const observe = (fn, ms = 400) => {
    let pending = false;
    const run = () => { pending = false; try { fn(); } catch (e) {} };
    const mo = new MutationObserver(() => { if (!pending) { pending = true; setTimeout(run, ms); } });
    const start = () => { mo.observe(document.documentElement, { childList: true, subtree: true }); run(); };
    if (document.documentElement) start(); else addEventListener("DOMContentLoaded", start, { once: true });
  };
  const hide = (el) => { if (el && !el.dataset.custosHidden) { el.dataset.custosHidden = "1"; el.style.setProperty("display", "none", "important"); } };
  const setPage = (attr, val) => { document.documentElement.setAttribute(attr, val); };

  // "one item only" guard: a viewer whose URL changes to a different item without a tap = a swipe
  function singleItemGuard({ site, match, label, backTo }) {
    let first = null, firstUrl = null;
    onUrl((href, prev) => {
      const id = match(new URL(href));
      if (!id) { first = null; return; }
      const tapped = Date.now() - lastClick.t < 1500 && lastClick.href && lastClick.href.includes(id);
      if (!first || tapped) { first = id; firstUrl = href; return; }
      if (id !== first) {
        send({ type: "event", name: `swipe_${site}` });
        overlay({ id: "swipe", title: "One at a time", text: `You watched the ${label} you opened. Swiping to the next one is switched off.`,
          buttons: [
            { label: "Go back", onClick: () => { closeOverlay(); location.href = backTo; } },
            { label: `Watch that ${label} again`, ghost: true, onClick: () => { closeOverlay(); location.href = firstUrl; } }
          ] });
      }
    });
  }

  // in WebViews, document-start scripts can run before <html> exists
  const ready = () => new Promise((r) => { const t = () => (document.documentElement ? r() : setTimeout(t, 5)); t(); });

  window.__custos = { api, send, ready, settings, onUrl, overlay, closeOverlay, overlayOpen, toast, track, intention, css, observe, hide, setPage,
    singleItemGuard, pauseMedia, fmtClock, fmtMin, get lastClick() { return lastClick; } };
})();
