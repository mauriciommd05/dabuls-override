// DABUL's Override — Facebook web (desktop + m.)
(async () => {
  const C = window.__custos;
  await C.ready();
  const all = (await C.settings()) || {};
  if (all.paused?.social) return; // paused with the social password
  const s = all.facebook || {};
  const root = document.documentElement;
  if (s.blockReelsTab !== false || s.blockWatch !== false) root.setAttribute("data-custos-fb-nav", "off");

  const reelId = (u) => (u.pathname.match(/^\/reels?\/(\d{5,})/) || [])[1] || null;
  const SHELF = ["Reels", "Reels and short videos", "Reels e vídeos curtos", "Reels y videos cortos", "Reels et vidéos courtes", "Reels und Kurzvideos"];

  C.onUrl((href) => {
    const u = new URL(href), p = u.pathname;
    const reelsFeed = /^\/reels?\/?$/.test(p) || (p.startsWith("/reel") && !reelId(u));
    const watchFeed = /^\/watch\/?(live|explore|saved|shows|latest)?\/?$/.test(p) && !u.searchParams.get("v");
    const blocked = (s.blockReelsTab !== false && reelsFeed) || (s.blockWatch !== false && watchFeed);
    root.setAttribute("data-custos-fb", blocked ? "feedblock" : reelId(u) ? "reel" : "other");
    if (blocked) {
      C.send({ type: "event", name: "reels_tab_facebook" });
      C.overlay({ id: "reels", title: reelsFeed ? "Reels feed is off" : "Video feed is off",
        text: "Videos friends share with you still open. The endless feed doesn't.",
        buttons: [{ label: "Go to Facebook home", onClick: () => { C.closeOverlay(); location.href = "/"; } }] });
    }
  });

  if (s.singleReel !== false) C.singleItemGuard({ site: "facebook", label: "reel", backTo: "/", match: reelId });

  // Hide "Reels and short videos" shelves inside the news feed
  if (s.hideReelShelves !== false) {
    C.observe(() => {
      document.querySelectorAll('[role="main"] span, [role="main"] h2, [role="main"] h3').forEach((n) => {
        if (n.childElementCount || !SHELF.includes((n.textContent || "").trim())) return;
        const unit = n.closest('[data-pagelet^="FeedUnit"], [role="article"], [data-virtualized]');
        if (unit) C.hide(unit);
      });
    }, 800);
  }

  C.intention("facebook", "Facebook");
  C.track("facebook");
})();
