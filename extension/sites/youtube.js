// DABUL's Override — YouTube (desktop www + mobile m.)
(async () => {
  const C = window.__custos;
  await C.ready();
  const all = (await C.settings()) || {};
  if (all.paused?.youtube) return; // paused with the youtube password
  const s = all.youtube || {};
  const root = document.documentElement;
  if (s.hideRecs !== false) root.setAttribute("data-custos-recs", "off");
  if (s.hideShorts !== false) root.setAttribute("data-custos-shorts", "off");
  if (s.blankFeeds !== false) root.setAttribute("data-custos-feeds", "off");

  const ALLOWED_FEEDS = ["/feed/history", "/feed/library", "/feed/you", "/feed/playlists", "/feed/downloads", "/feed/channels"];

  function pageType(u) {
    const p = u.pathname;
    if (p === "/" || p === "") return s.blankHome !== false ? "blank" : "home";
    if (p.startsWith("/watch") || p.startsWith("/live/")) return "watch";
    if (p.startsWith("/results")) return "results";
    if (s.blankFeeds !== false) {
      if (p.startsWith("/feed/") && !ALLOWED_FEEDS.some((a) => p.startsWith(a))) return "blank";
      if (p.startsWith("/gaming") || p.startsWith("/channel/UC4R8DWoMoI7CAwX8_LjQHig") || p.startsWith("/podcasts")) return "blank";
    }
    if (p.startsWith("/shorts") && s.hideShorts !== false) return "blank"; // background rule normally redirects these first
    return "other";
  }

  // The "search only" panel shown where the feed used to be
  let panel = null;
  function showPanel(on) {
    if (!on) { panel?.remove(); panel = null; return; }
    if (panel && document.contains(panel)) return;
    panel = document.createElement("custos-yt-home");
    const r = panel.attachShadow({ mode: "closed" });
    r.innerHTML = `<style>
      .w{position:fixed;inset:0;top:56px;display:flex;align-items:flex-start;justify-content:center;padding-top:12vh;z-index:5;pointer-events:none}
      .c{pointer-events:auto;width:min(580px,92vw);font:14px/1.6 ui-monospace,"Cascadia Mono",Consolas,"Roboto Mono",monospace;color:#BFE6C6;
        background:#2E3B43;border:1px solid #4A5D67;border-radius:6px;padding:22px 22px 24px}
      .eb{font-weight:700;font-size:11px;letter-spacing:.22em;color:#E3B65B}
      h2{font:700 17px inherit;letter-spacing:.08em;margin:6px 0 4px;color:#DCEFD9;text-transform:uppercase} p{margin:0 0 16px;color:#8BA49C}
      form{display:flex;gap:8px} input{flex:1;padding:12px 14px;border-radius:4px;border:1px solid #5E7480;background:#24303A;font:15px inherit;color:#DCEFD9;outline:none}
      input:focus{border-color:#E3B65B} button{padding:0 16px;border-radius:4px;border:1px solid #E3B65B;background:#E3B65B;color:#26302F;font:700 12px inherit;letter-spacing:.12em}
    </style><div class="w"><div class="c"><div class="eb">DABUL's Override // YouTube</div><h2>Search for what you came for</h2><p>No feed here. Type it, watch it, move on.</p>
      <form><input placeholder="> what do you want to learn or hear?" autocomplete="off"><button>SEARCH</button></form></div></div>`;
    r.querySelector("form").addEventListener("submit", (e) => {
      e.preventDefault();
      const q = r.querySelector("input").value.trim();
      if (q) location.href = `/results?search_query=${encodeURIComponent(q)}`;
    });
    document.documentElement.appendChild(panel);
  }

  C.onUrl((href) => {
    const t = pageType(new URL(href));
    root.setAttribute("data-custos-yt", t);
    showPanel(t === "blank");
  });

  // Turn autoplay off & remove stray shorts links
  C.observe(() => {
    if (s.noAutoplay !== false) {
      const t = document.querySelector('.ytp-autonav-toggle-button[aria-checked="true"], button.ytm-autonav-toggle-button-container[aria-pressed="true"]');
      if (t && !t.dataset.custosClicked) { t.dataset.custosClicked = "1"; t.click(); }
    }
    if (s.hideShorts !== false) {
      document.querySelectorAll('a[href^="/shorts/"]').forEach((a) => {
        const item = a.closest("ytd-video-renderer, ytd-rich-item-renderer, ytd-grid-video-renderer, ytm-video-with-context-renderer, ytm-rich-item-renderer, yt-lockup-view-model, ytd-compact-video-renderer");
        if (item && root.getAttribute("data-custos-yt") !== "results") C.hide(item);
      });
    }
  }, 600);

  C.track("youtube");
})();
