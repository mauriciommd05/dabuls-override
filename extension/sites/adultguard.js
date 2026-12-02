// DABUL's — self-labelled adult pages (RTA label) that aren't on the porn list:
// the page stays open, but every image on it is checked and pornographic ones are hidden.
(async () => {
  if (window.top !== window) return;
  const C = window.__custos;
  await C.ready();
  const host = location.hostname.replace(/^www\./, "");
  const allow = (await C.settings())?.allowlist || [];
  if (allow.some((d) => host === d || host.endsWith("." + d))) return;
  let done = false;
  const scan = () => {
    if (done) return;
    const metas = [...document.querySelectorAll('meta[name="rating" i], meta[http-equiv="pics-label" i]')];
    if (metas.some((m) => /RTA-5042-1996-1400-1577-RTA/i.test(m.content || ""))) { done = true; C.send({ type: "strictPage" }); }
  };
  addEventListener("DOMContentLoaded", scan, { once: true });
  setTimeout(scan, 2500);
})();
