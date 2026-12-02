import asyncio, json, sys
from playwright.async_api import async_playwright

EXT = "/home/claude/repo/extension"
results = []
def ok(name, cond, extra=""):
    results.append((name, bool(cond), extra)); print(("PASS " if cond else "FAIL ") + name, extra)

MOCKS = {
 "https://www.youtube.com/": """<html><body><ytd-app><ytd-browse page-subtype="home"><div id="primary"><ytd-rich-grid-renderer>FEED VIDEOS</ytd-rich-grid-renderer></div></ytd-browse></ytd-app></body></html>""",
 "https://www.youtube.com/watch?v=abc": """<html><body><ytd-watch-flexy><div id="primary"><div id="player">PLAYER</div><ytd-comments id="comments">COMMENTS</ytd-comments></div>
   <div id="secondary"><div id="related"><yt-lockup-view-model>REC</yt-lockup-view-model></div></div></ytd-watch-flexy>
   <button class="ytp-autonav-toggle-button" aria-checked="true" onclick="this.setAttribute('aria-checked','false')"></button></body></html>""",
 "https://www.youtube.com/results?search_query=x": """<html><body><ytd-video-renderer id="v1">RESULT</ytd-video-renderer><ytd-shelf-renderer id="sh">PEOPLE ALSO WATCHED</ytd-shelf-renderer><ytd-reel-shelf-renderer id="rs">SHORTS</ytd-reel-shelf-renderer></body></html>""",
 "https://www.instagram.com/": """<html><body><main><article id="a1"><span>friend1</span> photo</article><article id="a2"><span>Suggested for you</span> stranger</article>
   <div><span>You've completely caught up</span></div><article id="a3">more stuff</article></main><nav><a id="reelsnav" href="/reels/">Reels</a></nav></body></html>""",
 "https://www.instagram.com/reels/ABC12345/": """<html><body><main><video></video>REEL A</main></body></html>""",
 "https://x.com/home": """<html><body><div role="tablist"><div role="presentation"><a role="tab" aria-selected="true">For you</a></div><div role="presentation"><a role="tab" aria-selected="false" id="fo" onclick="this.setAttribute('aria-selected','true')">Following</a></div></div>
   <div data-testid="cellInnerDiv" id="c1"><article data-testid="tweet">normal tweet from a friend about markets today</article></div>
   <div data-testid="cellInnerDiv" id="c2"><article data-testid="tweet">Content warning: Nudity. The post author flagged this</article></div></body></html>""",
 "https://www.facebook.com/watch/": "<html><body><div role='main'>VIDEO FEED</div></body></html>",
 "https://some-unknown-site.com/": """<html><head><meta name="rating" content="RTA-5042-1996-1400-1577-RTA"></head><body>adult page <img src="https://i.redd.it/test.png" width="300" height="300"></body></html>""",
 "https://music.youtube.com/": "<html><body><video id='v'></video>music</body></html>",
 "https://www.reddit.com/r/AskDocs/comments/abc/": """<html><body><shreddit-post nsfw><h1>Medical question</h1><img src="https://i.redd.it/test.png" width="300" height="300"></shreddit-post></body></html>""",
}

async def main():
    async with async_playwright() as p:
        ctx = await p.chromium.launch_persistent_context("/tmp/custos-prof", executable_path="/usr/bin/google-chrome", headless=False,
            args=["--headless=new", f"--disable-extensions-except={EXT}", f"--load-extension={EXT}", "--no-sandbox"])
        sw = ctx.service_workers[0] if ctx.service_workers else await ctx.wait_for_event("serviceworker", timeout=15000)
        ext_id = sw.url.split("/")[2]
        print("extension id", ext_id)
        await sw.evaluate("chrome.storage.local.set({settings:{quiet:{enabled:false,start:'23:30',end:'07:00'}}})")
        await asyncio.sleep(1.5)

        ICON = open(EXT + "/icons/512.png", "rb").read()
        async def route(r):
            url = r.request.url
            if url.endswith(".png") and "i.redd.it" in url:
                return await r.fulfill(status=200, content_type="image/png", body=ICON)
            body = MOCKS.get(url) or MOCKS.get(url.split("#")[0])
            if body is None and url.startswith("https://www.instagram.com/reels/"): body = "<html><body><main>REEL</main></body></html>"
            if body is None: body = "<html><body>generic</body></html>"
            await r.fulfill(status=200, content_type="text/html", body=body)
        await ctx.route("http*://**/*", route)

        page = ctx.pages[0] if ctx.pages else await ctx.new_page()

        # 0. options page opened at install -> setup view
        await asyncio.sleep(1)
        opts = [pg for pg in ctx.pages if "options.html" in pg.url]
        ok("setup page opens on install", opts, str([pg.url for pg in ctx.pages]))

        # 1. Adult domain redirect
        for u in ["http://pornhub.com/", "https://www.xvideos.com/video123", "https://onlyfans.com/someone", "https://fr.chaturbate.com/", "https://randomhotpornsite.net/"]:
            try: await page.goto(u, wait_until="commit", timeout=8000)
            except Exception as e: pass
            await asyncio.sleep(0.4)
            ok(f"adult blocked: {u}", "blocked.html" in page.url, page.url[:90])
        # explicit search
        try: await page.goto("https://www.google.com/search?q=free+porn", wait_until="commit", timeout=8000)
        except Exception: pass
        await asyncio.sleep(0.4)
        ok("explicit search no longer blocked (SafeSearch only)", "blocked.html" not in page.url and "safe=active" in page.url, page.url[:90])
        # safe search param added
        try: await page.goto("https://www.google.com/search?q=cats", wait_until="commit", timeout=8000)
        except Exception: pass
        await asyncio.sleep(0.4)
        ok("SafeSearch forced", "safe=active" in page.url, page.url[:100])
        # non-adult false-positive checks
        for u in ["https://www.essex.ac.uk/", "https://en.wikipedia.org/wiki/Sex_education", "https://www.bbc.com/news"]:
            try: await page.goto(u, wait_until="commit", timeout=8000)
            except Exception: pass
            await asyncio.sleep(0.3)
            ok(f"not blocked: {u}", "blocked.html" not in page.url, page.url[:80])
        # RTA label detection
        await page.goto("https://some-unknown-site.com/"); await asyncio.sleep(4)
        ok("RTA-labelled page stays open", "blocked.html" not in page.url, page.url[:80])
        ok("RTA page gets image checking", await page.evaluate("document.querySelector('img')?.dataset.custosImg || 'none'") in ("wait","checking","ok","hide"))
        await page.goto("https://www.reddit.com/r/AskDocs/comments/abc/"); await asyncio.sleep(2.5)
        ok("Reddit NSFW-tagged page stays open", "blocked.html" not in page.url, page.url)
        st = await page.evaluate("[getComputedStyle(document.querySelector('shreddit-post')).display, document.querySelector('img').dataset.custosImg]")
        ok("Reddit post visible, its image checked by the model", st[0] != "none" and st[1] in ("ok","checking","wait"), str(st))
        await asyncio.sleep(8)
        v = await page.evaluate("[document.querySelector('img').dataset.custosImg, document.querySelector('img').dataset.custosScore]")
        ok("Model ran and cleared a harmless image", v[0] == "ok" and v[1] is not None and float(v[1]) >= 0, str(v))
        # shorts redirect
        try: await page.goto("https://www.youtube.com/shorts/abcDEF12345", wait_until="commit", timeout=8000)
        except Exception: pass
        await asyncio.sleep(0.5)
        ok("Shorts -> normal player", "/watch?v=abcDEF12345" in page.url, page.url)

        # 2. YouTube home blank
        await page.goto("https://www.youtube.com/"); await asyncio.sleep(1.2)
        disp = await page.evaluate("getComputedStyle(document.querySelector('ytd-rich-grid-renderer')).display")
        panel = await page.evaluate("!!document.querySelector('custos-yt-home')")
        ok("YouTube home feed hidden", disp == "none", disp); ok("YouTube search panel shown", panel)
        await page.goto("https://www.youtube.com/watch?v=abc"); await asyncio.sleep(1.5)
        rel = await page.evaluate("getComputedStyle(document.querySelector('#related')).display")
        com = await page.evaluate("getComputedStyle(document.querySelector('#comments')).display")
        auto = await page.evaluate("document.querySelector('.ytp-autonav-toggle-button').getAttribute('aria-checked')")
        ok("YouTube recs hidden", rel == "none"); ok("YouTube comments kept", com != "none"); ok("Autoplay switched off", auto == "false", auto)
        await page.goto("https://www.youtube.com/results?search_query=x"); await asyncio.sleep(1)
        v = await page.evaluate("[getComputedStyle(v1).display, getComputedStyle(sh).display, getComputedStyle(rs).display]")
        ok("Search results kept, shelves hidden", v[0] != "none" and v[1] == "none" and v[2] == "none", str(v))

        # 3. Instagram
        await page.goto("https://www.instagram.com/"); await asyncio.sleep(1.5)
        intent = await page.evaluate("document.querySelector('custos-overlay')?.dataset.id")
        ok("Instagram intention prompt", intent == "intent", str(intent))
        await sw.evaluate("chrome.storage.local.set({intentionAt:{instagram:Date.now(),x:Date.now(),facebook:Date.now()}})")
        await page.reload(); await asyncio.sleep(1.8)
        hid = await page.evaluate("[a1,a2,a3].map(e=>getComputedStyle(e).display)")
        ok("IG friend post kept, suggested + after-caught-up hidden", hid == ["block", "none", "none"], str(hid))
        nav = await page.evaluate("getComputedStyle(reelsnav).display")
        ok("IG Reels tab hidden", nav == "none")
        await page.goto("https://www.instagram.com/reels/ABC12345/"); await asyncio.sleep(1)
        await page.evaluate("history.pushState({},'', '/reels/ZZZ99999/')"); await asyncio.sleep(1)
        sw_ov = await page.evaluate("document.querySelector('custos-overlay')?.dataset.id")
        ok("IG swipe to next reel stopped", sw_ov == "swipe", str(sw_ov))
        await page.goto("https://www.instagram.com/reels/"); await asyncio.sleep(1)
        ok("IG Reels feed blocked", await page.evaluate("document.querySelector('custos-overlay')?.dataset.id") == "reels")

        # 4. X
        await page.goto("https://x.com/home"); await asyncio.sleep(1.8)
        r = await page.evaluate("[fo.getAttribute('aria-selected'), getComputedStyle(document.querySelector('[data-custos-foryou]')||document.body).display, getComputedStyle(c1).display, getComputedStyle(c2).display]")
        ok("X switched to Following", r[0] == "true", str(r)); ok("X For-you tab hidden", r[1] == "none"); ok("X normal post kept / sensitive hidden", r[2] != "none" and r[3] == "none")
        await page.goto("https://x.com/a/status/111111111/video/1"); await asyncio.sleep(1)
        await page.evaluate("history.replaceState({},'', '/b/status/222222222/video/1')"); await asyncio.sleep(1)
        ok("X swipe to next video stopped", await page.evaluate("document.querySelector('custos-overlay')?.dataset.id") == "swipe")

        # 5. Facebook watch feed
        await page.goto("https://www.facebook.com/watch/"); await asyncio.sleep(1.2)
        ok("FB video feed blocked", await page.evaluate("document.querySelector('custos-overlay')?.dataset.id") == "reels")

        # 6. Limits logic via service worker
        st = await sw.evaluate("""(async()=>{ await chrome.storage.local.set({settings:{daily:{x:1},quiet:{enabled:false,start:'23:30',end:'07:00'}}});
            for (let i=0;i<5;i++) await new Promise(r=>chrome.runtime.onMessage.hasListeners() && r()); return true })()""")
        # use page to message bg (sw can't sendMessage to itself)
        await page.goto(f"chrome-extension://{ext_id}/popup.html"); await asyncio.sleep(0.5)
        res = await page.evaluate("""(async()=>{ const s=(m)=>chrome.runtime.sendMessage(m);
            const a=await s({type:'beat',site:'x',secs:30}); const b=await s({type:'beat',site:'x',secs:30}); const c=await s({type:'status',site:'x'});
            return [a,b,c] })()""")
        ok("X daily limit trips after 1 min", res[2]["ok"] is False and res[2]["reason"] in ("daily", "quiet"), json.dumps(res[2]))
        mus = await page.evaluate("chrome.runtime.sendMessage({type:'status',site:'music'})")
        ok("Music status computed", "ok" in mus, json.dumps(mus))

        # 7. Guardian & loosening
        r1 = await page.evaluate("chrome.runtime.sendMessage({type:'pwSet',group:'adult',pw:'brother-secret-123'})")
        await page.evaluate("chrome.runtime.sendMessage({type:'pwSet',group:'social',pw:'social-pass'})")
        await page.evaluate("chrome.runtime.sendMessage({type:'pwSet',group:'youtube',pw:'yt-pass'})")
        cur = await page.evaluate("chrome.runtime.sendMessage({type:'settings'})")
        tighter = json.loads(json.dumps(cur)); tighter["daily"]["instagram"] = 10
        r2 = await page.evaluate("(s)=>chrome.runtime.sendMessage({type:'saveSettings',settings:s})", tighter)
        ok("Tightening saves without password", r2["ok"], json.dumps(r2))
        looser = json.loads(json.dumps(tighter)); looser["daily"]["instagram"] = 90; looser["youtube"]["hideRecs"] = False
        r3 = await page.evaluate("(s)=>chrome.runtime.sendMessage({type:'saveSettings',settings:s,pws:{social:'social-pass'}})", looser)
        ok("Loosening YouTube+Instagram asks for the YouTube password too", (not r3["ok"]) and r3["need"] == ["youtube"], json.dumps(r3))
        r4 = await page.evaluate("(s)=>chrome.runtime.sendMessage({type:'saveSettings',settings:s,pws:{social:'social-pass',youtube:'yt-pass'}})", looser)
        ok("Accepted with both area passwords", r4["ok"])
        r5 = await page.evaluate("chrome.runtime.sendMessage({type:'pause',group:'social',minutes:15,pw:'nope'})")
        ok("Pause refused with wrong password", not r5["ok"])
        r6 = await page.evaluate("chrome.runtime.sendMessage({type:'pause',group:'social',minutes:15,pw:'social-pass'})")
        ok("Social pause accepted", r6["ok"])
        stp = await page.evaluate("chrome.runtime.sendMessage({type:'status',site:'x'})")
        ok("Paused X has no limit", stp.get("paused") is True, json.dumps(stp))
        await page.goto("https://www.instagram.com/reels/"); await asyncio.sleep(1.2)
        ok("Paused Instagram reels feed opens", await page.evaluate("document.querySelector('custos-overlay')") is None)
        await page.goto(f"chrome-extension://{ext_id}/popup.html"); await asyncio.sleep(0.3)
        await page.evaluate("chrome.runtime.sendMessage({type:'relock',group:'social'})")
        await page.goto("https://www.instagram.com/reels/"); await asyncio.sleep(1.2)
        ok("Re-locked Instagram reels feed blocked again", await page.evaluate("document.querySelector('custos-overlay')?.dataset.id") == "reels")
        await page.goto(f"chrome-extension://{ext_id}/popup.html"); await asyncio.sleep(0.3)

        # 8. Screenshots of UI
        await page.set_viewport_size({"width": 1200, "height": 900})
        errs = []
        page.on("pageerror", lambda e: errs.append(str(e)))
        await page.goto(f"chrome-extension://{ext_id}/options.html"); await asyncio.sleep(1)
        for t in ["prot", "lim", "pass", "dash"]:
            await page.click(f"nav button[data-tab={t}]"); await asyncio.sleep(0.2)
        ok("options page: no script errors", not errs, str(errs))
        ok("options: phone tab hidden on PC", await page.evaluate("document.getElementById('phoneTab').hidden"))
        ok("options: save bar hidden when unchanged", await page.evaluate("getComputedStyle(document.getElementById('savebar')).display") == "none")
        await page.screenshot(path="/home/claude/shots/options.png")
        await page.goto(f"chrome-extension://{ext_id}/blocked.html?r=adult"); await asyncio.sleep(0.5)
        await page.screenshot(path="/home/claude/shots/blocked.png")
        await page.set_viewport_size({"width": 412, "height": 860})
        await page.goto("https://www.instagram.com/reels/ABC12345/"); await asyncio.sleep(1)
        await page.evaluate("history.pushState({},'', '/reels/QQQ77777/')"); await asyncio.sleep(1)
        await page.screenshot(path="/home/claude/shots/swipe.png")
        await ctx.close()
    print(f"\n{sum(r[1] for r in results)}/{len(results)} passed")

asyncio.run(main())
