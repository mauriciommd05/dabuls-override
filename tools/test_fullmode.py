# Rehearses Android Full mode on desktop Chrome: same CDP calls as ChromeInjector.kt, same payload as FullMode.kt.
import asyncio, json, re, base64, subprocess, threading, http.server, socketserver, time, urllib.request, os
import websockets
E="/home/claude/repo/extension"
kt=open("/home/claude/repo/android/app/src/main/java/app/dabul/custos/FullMode.kt").read()
def a(p): return open(f"{E}/{p}").read()
def css(p): return "(function add(){var d=document.documentElement;if(!d){return setTimeout(add,0);}var s=document.createElement('style');s.textContent="+json.dumps(a(p))+";d.appendChild(s);})();"
icon="data:image/png;base64,"+base64.b64encode(open(f"{E}/icons/128.png","rb").read()).decode()
shim=re.search(r'val shim = """(.*?)""".trimIndent', kt, re.S).group(1)
shim=shim.replace("${ChromeInjector.BINDING}","__overrideSend").replace("${JSONObject.quote(icon)}",json.dumps(icon))
tpl=re.search(r'return """(\s*\(function\(\)\{.*?)""".trimIndent', kt, re.S).group(1)
payload=tpl.replace("$shim",shim).replace('${a("common.js")}',a("common.js"))
for s_ in ["youtube","instagram","facebook","x"]:
    payload=payload.replace('${css("sites/%s.css")}'%s_,css(f"sites/{s_}.css")).replace('${a("sites/%s.js")}'%s_,a(f"sites/{s_}.js"))
payload=payload.replace('${a("sites/music.js")}',a("sites/music.js"))
assert "$shim" not in payload and "${a(" not in payload and "${css(" not in payload

PAGES={"https://www.youtube.com/":"""<html><body><ytd-app><ytd-browse page-subtype="home"><div id="primary"><ytd-rich-grid-renderer>FEED</ytd-rich-grid-renderer></div></ytd-browse></ytd-app></body></html>""",
 "https://www.instagram.com/reels/AAA11111/":"<html><body><main>REEL A</main></body></html>",
 "https://www.instagram.com/":"<html><body><main><article id='a1'><span>friend</span></article><article id='a2'><span>Suggested for you</span></article></main></body></html>"}
from playwright.async_api import async_playwright
log=[]
def engine(msg):
    log.append(msg["type"]); t=msg["type"]
    if t=="settings": return {"youtube":{},"instagram":{},"facebook":{},"x":{},"paused":{"social":False,"youtube":False,"music":False},"allowlist":[]}
    if t in("status","beat","musicInfo"): return {"ok":True}
    if t=="intentionNeeded": return {"need":False}
    return {}
async def main():
    async with async_playwright() as p:
        b=await p.chromium.launch(executable_path="/usr/bin/google-chrome",args=["--headless=new","--no-sandbox"])
        ctx=await b.new_context(viewport={"width":412,"height":900})
        await ctx.route("**/*", lambda r: r.fulfill(status=200,content_type="text/html",body=PAGES.get(r.request.url,"<html><body>x</body></html>")))
        page=await ctx.new_page()
        cdp=await ctx.new_cdp_session(page)
        async def on_binding(ev):
            if ev["name"]!="__overrideSend": return
            req=json.loads(ev["payload"]); resp=engine(req["msg"])
            await cdp.send("Runtime.evaluate",{"contextId":ev["executionContextId"],"expression":f"window.__overrideReply && window.__overrideReply({req['id']}, {json.dumps(resp)})"})
        cdp.on("Runtime.bindingCalled", lambda ev: asyncio.ensure_future(on_binding(ev)))
        await cdp.send("Runtime.enable"); await cdp.send("Page.enable")
        await cdp.send("Runtime.addBinding",{"name":"__overrideSend","executionContextName":"DABULOverride"})
        await cdp.send("Page.addScriptToEvaluateOnNewDocument",{"source":payload,"worldName":"DABULOverride"})
        ev=page.evaluate
        await page.goto("https://www.youtube.com/"); await asyncio.sleep(2)
        print("YouTube feed display:", await ev("getComputedStyle(document.querySelector('ytd-rich-grid-renderer')).display"),
              "| search panel:", await ev("!!document.querySelector('custos-yt-home')"),
              "| website can see our code?", await ev("typeof window.__custos"))
        await page.goto("https://www.instagram.com/"); await asyncio.sleep(2)
        print("IG friend/suggested:", await ev("[a1,a2].map(e=>getComputedStyle(e).display).join('/')"))
        await page.goto("https://www.instagram.com/reels/AAA11111/"); await asyncio.sleep(1.5)
        await ev("history.pushState({},'','/reels/BBB22222/')"); await asyncio.sleep(1.2)
        print("IG swipe overlay shown:", await ev("!!document.querySelector('custos-overlay')"))
        # already-open page path: createIsolatedWorld + evaluate (as ChromeInjector does for tabs open before start)
        page2=await ctx.new_page(); await page2.goto("https://www.youtube.com/"); cdp2=await ctx.new_cdp_session(page2)
        cdp2.on("Runtime.bindingCalled", lambda e: asyncio.ensure_future(on2(e)))
        async def on2(e):
            req=json.loads(e["payload"]); await cdp2.send("Runtime.evaluate",{"contextId":e["executionContextId"],"expression":f"window.__overrideReply({req['id']}, {json.dumps(engine(req['msg']))})"})
        await cdp2.send("Runtime.enable"); await cdp2.send("Page.enable")
        await cdp2.send("Runtime.addBinding",{"name":"__overrideSend","executionContextName":"DABULOverride"})
        ft=await cdp2.send("Page.getFrameTree"); w=await cdp2.send("Page.createIsolatedWorld",{"frameId":ft["frameTree"]["frame"]["id"],"worldName":"DABULOverride"})
        await cdp2.send("Runtime.evaluate",{"expression":payload,"contextId":w["executionContextId"]}); await asyncio.sleep(2)
        print("Already-open tab cleaned:", await page2.evaluate("getComputedStyle(document.querySelector('ytd-rich-grid-renderer')).display"))
        print("engine messages received:", sorted(set(log)))
        await b.close()
asyncio.run(main())
