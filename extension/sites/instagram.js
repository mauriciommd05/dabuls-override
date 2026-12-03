// DABUL's Override — Instagram web (desktop + mobile)
(async () => {
  const C = window.__custos;
  await C.ready();
  const all = (await C.settings()) || {};
  if (all.paused?.social) return; // paused with the social password
  const s = all.instagram || {};
  const root = document.documentElement;
  if (s.blockReelsTab !== false) root.setAttribute("data-custos-ig-reels", "off");

  const SUGGESTED = ["Suggested for you", "Suggested posts", "Suggested reels", "Sugestões para você", "Publicações sugeridas", "Reels sugeridos",
    "Sugerencias para ti", "Publicaciones sugeridas", "Reels sugeridos", "Suggestions pour vous", "Publications suggérées", "Reels suggérés",
    "Vorschläge für dich", "Vorgeschlagene Beiträge", "Suggeriti per te", "Post suggeriti"];
  const CAUGHT_UP = ["You've completely caught up", "You're all caught up", "Você está em dia", "Você viu todas", "Ya estás al día", "Vous êtes à jour", "Du bist auf dem neuesten Stand", "Sei in pari"];

  const reelId = (u) => (u.pathname.match(/(?:^|\/)reels?\/([A-Za-z0-9_-]{5,})/) || [])[1] || null;

  C.onUrl((href) => {
    const u = new URL(href), p = u.pathname;
    let t = "other";
    if (p === "/") t = "home";
    else if (p.startsWith("/explore")) t = s.blankExplore !== false ? "explore" : "other";
    else if (/^\/reels\/?$/.test(p)) t = s.blockReelsTab !== false ? "reelsfeed" : "other";
    else if (reelId(u)) t = "reel";
    else if (p.startsWith("/direct")) t = "dm";
    root.setAttribute("data-custos-ig", t);

    if (t === "reelsfeed") {
      C.send({ type: "event", name: "reels_tab_instagram" });
      C.overlay({ id: "reels", title: "Reels feed is off", text: "Reels your friends send you still open. The endless feed doesn't.",
        buttons: [{ label: "Go to my feed", onClick: () => { C.closeOverlay(); location.href = "/"; } },
                  { label: "Open messages", ghost: true, onClick: () => { C.closeOverlay(); location.href = "/direct/inbox/"; } }] });
    }
  });

  if (s.singleReel !== false) C.singleItemGuard({ site: "instagram", label: "reel", backTo: "/direct/inbox/", match: reelId });

  // Home feed: hide suggested posts, and everything after "you're all caught up"
  if (s.hideSuggested !== false) {
    C.observe(() => {
      if (root.getAttribute("data-custos-ig") !== "home") return;
      let caught = false;
      // walk feed nodes in page order: a "caught up" marker means everything after it is suggested
      for (const n of document.querySelectorAll("main article, main h3, main span")) {
        if (n.tagName !== "ARTICLE") {
          if (!caught && n.childElementCount === 0 && CAUGHT_UP.some((c) => (n.textContent || "").includes(c))) caught = true;
          continue;
        }
        const head = (n.innerText || n.textContent || "").slice(0, 300);
        if (caught || SUGGESTED.some((w) => head.includes(w))) C.hide(n);
      }
    }, 700);
  }

  C.intention("instagram", "Instagram");
  C.track("instagram");
})();
