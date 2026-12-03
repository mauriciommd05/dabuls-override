const api = globalThis.browser ?? chrome;
const pad = (n) => String(n).padStart(2, "0"); const d = new Date();
const key = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
api.runtime.sendMessage({ type: "dashboard" }).then((r) => {
  const t = r.usage[key]?.secs || {}; const L = document.getElementById("list");
  const add = (a, b) => { const x = document.createElement("div"); x.className = "r"; x.innerHTML = `<span></span><b></b>`; x.children[0].textContent = a; x.children[1].textContent = b; L.append(x); };
  for (const [k, n] of [["x", "X"], ["instagram", "Instagram"]]) add(n, `${Math.round((t[k] || 0) / 60)} min today`);
  add("Porn filter", "on");
  if (r.settings.paused.social) add("Instagram & X", "paused");
});
document.getElementById("open").onclick = () => api.runtime.openOptionsPage();
