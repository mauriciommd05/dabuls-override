const api = globalThis.browser ?? chrome;
const q = new URLSearchParams(location.search);
const r = q.get("r") || "adult";
const ALTS = ["Stand up and drink a glass of water", "Walk around the block for 5 minutes", "Do 15 push-ups or squats", "One German lesson",
  "10 CFA practice questions", "Send one outreach email", "Text or call a friend or family member", "Read 5 pages of a book",
  "Write tonight's 3 things in your diary", "Tidy your desk for 3 minutes"];
const pick = (n) => ALTS.sort(() => Math.random() - 0.5).slice(0, n);
const COPY = {
  adult: ["BLOCKED", "This one stays closed.", "Close the tab and get your body moving for two minutes. The urge peaks and fades faster than it feels right now.", true],
  bored: ["HABIT CAUGHT", "Good call.", "You caught the habit before it caught you. Pick one of these instead:", true],
  quiet: ["QUIET HOURS", "Social sites rest at night.", "Sleep is the best productivity tool you have."],
  daily: ["LIMIT REACHED", "That's today's allowance.", "It resets at midnight. Back to what matters today."],
  "music-budget": ["MUSIC BREAK", "This window's music is used up.", "A new window opens later today."],
  "music-closed": ["MUSIC OFF", "Music is off right now.", "It opens again in the morning window."]
};
const [stamp, t, x, alts] = COPY[r] || COPY.adult;
document.getElementById("stamp").textContent = stamp;
document.getElementById("t").textContent = t;
document.getElementById("x").textContent = x;
document.getElementById("ts").textContent = new Date().toLocaleString();
if (alts) { const ul = document.getElementById("alts"); ul.hidden = false; for (const a of pick(3)) ul.append(Object.assign(document.createElement("li"), { textContent: a })); }
if (r === "adult") api.runtime.sendMessage({ type: "event", name: "adult_block" });
document.getElementById("close").onclick = () => api.runtime.sendMessage({ type: "closeTab" });
