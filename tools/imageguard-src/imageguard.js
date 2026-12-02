// DABUL's Custos — hides pornographic images/videos on mixed sites (Reddit, X, Tumblr, Imgur, Bluesky, self-labelled adult pages).
// Runs a small on-device image model (NSFWJS, MobileNetV2). Nothing leaves the computer.
import * as tf from "@tensorflow/tfjs";
import { NSFWJS } from "nsfwjs/core";

(() => {
  if (window.__custosImageGuard) return;
  window.__custosImageGuard = true;
  const C = window.__custos;
  const api = globalThis.browser ?? chrome;
  const PORN = 0.70;          // Porn + Hentai probability needed to hide
  const MIN = 90;             // ignore icons/avatars
  const strict = !!window.__custosStrictPage; // self-labelled adult page: blur everything until checked

  const style = document.createElement("style");
  style.textContent = `
    [data-custos-img="hide"]{visibility:hidden !important}
    [data-custos-img="wait"]{filter:blur(28px) !important}
    custos-hidden-label{position:absolute;z-index:5;display:flex;align-items:center;justify-content:center;pointer-events:none;
      font:600 12px ui-monospace,Consolas,"Roboto Mono",monospace;letter-spacing:.08em;color:#E3B65B;background:repeating-linear-gradient(45deg,#2B363B,#2B363B 10px,#313E44 10px,#313E44 20px);border:1px solid #4B5F68}`;
  (document.head || document.documentElement).appendChild(style);

  let modelP = null;
  const model = () => (modelP ??= (async () => {
    try { await tf.setBackend("webgl"); } catch { await tf.setBackend("cpu"); }
    await tf.ready();
    const m = new NSFWJS(api.runtime.getURL("model/"), { type: "graph", size: 224 });
    await m.load();
    return m;
  })());

  const verdicts = new Map(); // url -> Promise<boolean>
  const fetchBitmap = async (url) => {
    const r = await C.send({ type: "fetchImage", url });
    if (!r?.b64) return null;
    const bin = Uint8Array.from(atob(r.b64), (c) => c.charCodeAt(0));
    return createImageBitmap(new Blob([bin], { type: r.mime || "image/jpeg" }));
  };
  const isPorn = (url) => {
    if (!verdicts.has(url)) verdicts.set(url, (async () => {
      try {
        const [m, bmp] = await Promise.all([model(), fetchBitmap(url)]);
        if (!bmp) return { bad: false, score: -1 };
        const t = tf.browser.fromPixels(bmp);
        const preds = await m.classify(t, 5); t.dispose(); bmp.close?.();
        const p = Object.fromEntries(preds.map((x) => [x.className, x.probability]));
        const score = (p.Porn || 0) + (p.Hentai || 0);
        return { bad: score >= PORN, score };
      } catch (e) { return { bad: false, score: -2 }; }
    })());
    return verdicts.get(url);
  };

  const label = (el) => {
    const box = el.getBoundingClientRect(); if (box.width < 60) return;
    const parent = el.parentElement; if (!parent || parent.querySelector(":scope > custos-hidden-label")) return;
    if (getComputedStyle(parent).position === "static") parent.style.position = "relative";
    const l = document.createElement("custos-hidden-label");
    l.textContent = "■ EXPLICIT — REDACTED";
    Object.assign(l.style, { left: el.offsetLeft + "px", top: el.offsetTop + "px", width: el.offsetWidth + "px", height: el.offsetHeight + "px" });
    parent.appendChild(l);
  };

  // pre-blur only where porn is likely: posts the site itself flags, or self-labelled adult pages
  const flagged = (el) => strict || !!el.closest("shreddit-post[nsfw], [data-nsfw='true'], .over18, article:has([data-testid='sensitiveMediaWarning'])");

  async function check(el, url) {
    if (!url || url.startsWith("data:") || el.dataset.custosImg) return;
    el.dataset.custosImg = flagged(el) ? "wait" : "checking";
    const { bad, score } = await isPorn(url);
    el.dataset.custosScore = score.toFixed(3); // diagnostics only (-1 = couldn't fetch)
    if (bad) {
      el.dataset.custosImg = "hide";
      if (el.tagName === "VIDEO") { try { el.pause(); } catch {} }
      label(el);
      C.send({ type: "event", name: "adult_image" });
    } else el.dataset.custosImg = "ok";
  }

  const scan = () => {
    for (const img of document.querySelectorAll("img:not([data-custos-img])")) {
      if (!img.complete) { img.addEventListener("load", scan, { once: true }); continue; }
      if (img.naturalWidth < MIN || img.naturalHeight < MIN || img.width < 60) continue;
      check(img, img.currentSrc || img.src);
    }
    for (const v of document.querySelectorAll("video[poster]:not([data-custos-img])")) check(v, v.poster);
  };
  // images loaded later or swapped (srcset / lazy load)
  new MutationObserver((muts) => {
    for (const m of muts) if (m.type === "attributes" && m.target.dataset?.custosImg && m.target.dataset.custosImg !== "hide") delete m.target.dataset.custosImg;
  }).observe(document.documentElement, { attributes: true, subtree: true, attributeFilter: ["src", "poster"] });
  C.observe(scan, 500);
})();
