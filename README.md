# DABUL's Override — setup guide

| Part | Where | What it does |
|---|---|---|
| **Browser extension** | Chrome / Edge / Firefox on your HP laptop | Porn sites and pornographic images blocked; YouTube, Instagram, Facebook and X feeds removed; time limits |
| **Windows porn filter** | Your HP laptop (guardian runs it once) | Porn blocked in every browser and app, incognito included; puts itself back if changed |
| **Phone app** | Pixel 8 Pro | The same rules in Chrome, the Instagram and X apps, and YouTube Music |

## The four passwords

| Password | Who knows it | What it unlocks |
|---|---|---|
| **Adult filter** | Your brother only, never shared | Allowing a site blocked by mistake; removing the Windows filter; on the phone, switching the app off or uninstalling it. Porn blocking itself has no off switch. |
| **Reels & social** | You or a family member | Pausing or loosening the Instagram, Facebook and X rules, their daily limits, quiet hours and the "why now?" pause |
| **YouTube** | You or a family member | Pausing or loosening the YouTube rules and YouTube's daily limit |
| **Music** | You or a family member | Pausing or loosening the YouTube Music and Spotify windows |

A **pause** lasts 15 min, 30 min, 1 h, 2 h or the rest of the day, then everything re-locks by itself. **Re-lock now** ends it early. Tightening anything never needs a password.

---

## 1. PC: install the extension (5 minutes)

1. Download **DABULs-Override-extension.zip** → right-click → **Extract All** → Extract. Keep the folder somewhere permanent, e.g. `Documents\DABULs-Override`.
2. In Chrome, go to `chrome://extensions`.
3. Turn on **Developer mode** (top-right).
4. Click **Load unpacked** → choose the extracted folder (the one with `manifest.json` inside).
5. The setup page opens. **Your brother** types the adult-filter password (twice). You can type the social, YouTube and music passwords now or later. Click **Arm the system**.
6. To keep the feed filters in incognito windows too: on `chrome://extensions`, click **Details** on DABUL's Override → turn on **Allow in Incognito**. (Porn stays blocked in incognito either way, thanks to step 2.)
7. Puzzle icon → pin DABUL's Override.

## 2. PC: the Windows porn filter (your brother, 3 minutes)

You stay the administrator of your laptop.

1. Extract **DABULs-Override-Windows-lock.zip**.
2. Right-click **Override-Lock.bat** → **Run as administrator** → type `L` → Enter.
3. Your brother types the adult-filter password (twice). Done.

What it does: every network adapter uses a filtered DNS (porn blocked in every browser and app, normal and incognito); Chrome, Edge and Firefox use the same filter; a self-repair task puts it all back every 10 minutes and at start-up. Incognito, guest windows and profiles all still work.

To remove it: run the same file as administrator, type `U`, and your brother types the password.

## 3. Phone app

Coming once the app is built on GitHub. Setup: install → passwords → accessibility → uninstall protection → filtered DNS → music windows → **Chrome Full mode**.

**Chrome Full mode** runs the laptop extension's exact filters inside Chrome on your phone. One-time setup (about 5 minutes, no computer): Developer options → USB debugging + Wireless debugging on → install Shizuku (free) → Start → allow Override. After each phone restart: open Shizuku → Start (10 seconds; the app reminds you).

---

## What changes on each site

**Porn** — ~47,500 porn sites blocked (tubes, cams, creator platforms, AI porn generators). On Reddit, X, Tumblr, Imgur and Bluesky, and on any page that labels itself adult, an image model running on your own computer hides pornographic pictures and videos one by one. The rest of the page stays open. Medical, art, text and adult-topic pages are not blocked. SafeSearch stays on in Google, Bing and DuckDuckGo.

**YouTube** — the home page is a search box; no recommendations beside or under videos; no end-screen grid; Shorts open as normal videos; autoplay off; trending/subscriptions/live feeds blank. Search, channels, comments, history and playlists work.

**Instagram** — only people you follow; suggested posts and everything after "You're all caught up" hidden; Explore blank (search works); Reels tab hidden; a reel a friend sends plays, swiping to the next one is stopped.

**Facebook** — Reels and video feeds blocked, reel shelves hidden; shared reels and videos open, one at a time.

**X** — Following instead of For you; trends and who-to-follow hidden; Explore is search-only; posts behind sensitive-media warnings hidden; one video at a time.

**YouTube Music & Spotify** — the same 15 minutes in every window: 07:00, 12:00 and 17:00, nothing after 22:00.

**Limits** — X 30 min/day, Instagram 20, Facebook 10; quiet hours 23:30–07:00; an 8-second "why are you opening this?" pause before X, Instagram or Facebook (at most every 30 minutes).

## Honest limits

- As the administrator of your laptop, you *could* remove the Windows filter by hand (deleting the task, then the DNS). It's a strong speed bump, not a vault. If you ever catch yourself doing that, the next step is letting your brother hold the admin account.
- The image model is about 90–95% accurate. A rare medical or art image may be hidden, and a rare porn image may slip through.
- Websites change their pages often. If something stops being hidden, tell Claude; on the phone, use **Detective mode** and paste the report.
