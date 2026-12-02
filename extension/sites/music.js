// DABUL's Override — YouTube Music & Spotify time windows
(async () => {
  const C = window.__custos;
  await C.ready();
  if ((await C.settings())?.paused?.music) return;
  // YouTube Music and Spotify: a media element playing, or the player's button showing "Pause"
  const playing = () => [...document.querySelectorAll("video,audio")].some((m) => !m.paused && !m.ended && m.currentTime > 0) ||
    !!document.querySelector('[data-testid="control-button-playpause"][aria-label="Pause"], #play-pause-button[aria-label="Pause"], tp-yt-paper-icon-button#play-pause-button[title="Pause"]');
  // counts only while music is actually playing (even in a background tab)
  C.track("music", playing);

  // small live counter in the corner
  let badge;
  const tick = async () => {
    const st = await C.send({ type: "musicInfo" });
    if (!st) return;
    if (!badge) {
      badge = document.createElement("custos-badge");
      const r = badge.attachShadow({ mode: "closed" });
      r.innerHTML = `<style>div{position:fixed;right:16px;bottom:96px;z-index:2147483646;background:#2E3B43;color:#E3B65B;border:1px solid #E3B65B;border-radius:4px;
        padding:6px 10px;font:700 12px ui-monospace,Consolas,"Roboto Mono",monospace;letter-spacing:.08em}</style><div></div>`;
      badge._t = r.querySelector("div");
      document.documentElement.appendChild(badge);
    }
    badge._t.textContent = st.ok ? (st.left != null ? `Music left: ${C.fmtMin(st.left)}` : "Music") : `Music back at ${C.fmtClock(st.until)}`;
  };
  setInterval(tick, 20000); setTimeout(tick, 1500);
})();
