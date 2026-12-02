import asyncio, re
from playwright.async_api import async_playwright
E="/home/claude/repo/extension"
kt=open("/home/claude/repo/android/app/src/main/java/app/dabul/custos/Bridge.kt").read()
SHIM=re.search(r'const val SHIM = """(.*?)"""', kt, re.S).group(1)
FAKE = """window.CustosBridge={send:function(s){var m=JSON.parse(s);
 if(m.type==='settings')return JSON.stringify({instagram:{},youtube:{},x:{},facebook:{}});
 if(m.type==='intentionNeeded')return JSON.stringify({need:false});
 if(m.type==='status'||m.type==='beat')return JSON.stringify({ok:true});
 window.__log=(window.__log||[]).concat([m.type]); return '{}';}};"""
async def main():
    async with async_playwright() as p:
        b = await p.chromium.launch(executable_path="/usr/bin/google-chrome", args=["--headless=new","--no-sandbox"])
        ctx = await b.new_context()
        await ctx.add_init_script(FAKE + SHIM + open(E+"/common.js").read() + "\n" + open(E+"/sites/instagram.js").read())
        await ctx.route("**/*", lambda r: r.fulfill(status=200, content_type="text/html", body="<html><body><main>x</main></body></html>"))
        pg = await ctx.new_page(); pg.on("pageerror", lambda e: print("ERR", e)); pg.on("console", lambda m: print("LOG", m.text))
        await pg.goto("https://www.instagram.com/reels/"); await asyncio.sleep(1.2)
        a = await pg.evaluate("document.querySelector('custos-overlay')?.dataset.id")
        await pg.goto("https://www.instagram.com/reels/AAA11111/"); await asyncio.sleep(0.8)
        await pg.evaluate("history.pushState({},'', '/reels/BBB22222/')"); await asyncio.sleep(1)
        c = await pg.evaluate("document.querySelector('custos-overlay')?.dataset.id")
        log = await pg.evaluate("window.__log")
        print("reels feed overlay:", a, "| swipe overlay:", c, "| events sent:", log)
        await b.close()
asyncio.run(main())
