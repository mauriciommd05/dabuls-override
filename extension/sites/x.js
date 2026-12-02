// DABUL's Override — X / Twitter web
(async () => {
  const C = window.__custos;
  await C.ready();
  const all = (await C.settings()) || {};
  if (all.paused?.social) return; // paused with the social password
  const s = all.x || {};
  const root = document.documentElement;
  if (s.hideTrends !== false) root.setAttribute("data-custos-x-trends", "off");
  if (s.forceFollowing !== false) root.setAttribute("data-custos-x-fy", "off");

  const FOR_YOU = ["For you", "Para você", "Para ti", "Pour vous", "Für dich", "Per te"];
  const FOLLOWING = ["Following", "Seguindo", "Siguiendo", "Abonnements", "Folge ich", "Seguiti"];
  const SENSITIVE = ["Content warning", "sensitive content", "Aviso de conteúdo", "conteúdo sensível", "Advertencia de contenido", "contenido delicado",
    "Avertissement de contenu", "contenu sensible", "Inhaltswarnung", "sensible Inhalte", "Nudity", "Nudez", "Desnudos", "Nudité"];

  // a status' media viewer: /user/status/123/video/1 or /photo/1 ; also immersive /i/... views
  const mediaId = (u) => {
    const m = u.pathname.match(/\/status\/(\d+)\/(video|photo)\//) || u.pathname.match(/^\/i\/(?:immersive|videos?)\/.*?(\d{6,})/);
    return m ? m[1] : null;
  };

  C.onUrl((href) => {
    const u = new URL(href), p = u.pathname;
    let t = "other";
    if (p === "/home") t = "home";
    else if (p.startsWith("/explore") && s.blankExplore !== false) t = "explore";
    else if (mediaId(u)) t = "media";
    root.setAttribute("data-custos-x", t);
  });

  if (s.singleVideo !== false) C.singleItemGuard({ site: "x", label: "video", backTo: "/home", match: mediaId });

  C.observe(() => {
    // Following instead of For you
    if (s.forceFollowing !== false && root.getAttribute("data-custos-x") === "home") {
      const tabs = [...document.querySelectorAll('[role="tab"]')];
      const fy = tabs.find((t) => FOR_YOU.includes((t.textContent || "").trim()));
      const fo = tabs.find((t) => FOLLOWING.includes((t.textContent || "").trim()));
      if (fy) { (fy.closest('[role="presentation"]') || fy).setAttribute("data-custos-foryou", "1"); }
      if (fo && fo.getAttribute("aria-selected") !== "true" && !fo.dataset.custosClicked) { fo.dataset.custosClicked = "1"; fo.click(); }
    }
    // Hide posts behind a sensitive-media warning
    if (s.hideSensitive !== false) {
      document.querySelectorAll('article[data-testid="tweet"]').forEach((a) => {
        if (a.dataset.custosChecked) return;
        const txt = a.innerText || "";
        if (SENSITIVE.some((w) => txt.includes(w))) C.hide(a.closest('[data-testid="cellInnerDiv"]') || a);
        else if (txt.length > 20) a.dataset.custosChecked = "1";
      });
    }
  }, 600);

  C.intention("x", "X");
  C.track("x");
})();
