import asyncio, re, json
from playwright.async_api import async_playwright
E="/home/claude/repo/extension"
kt=open("/home/claude/repo/android/app/src/main/java/app/dabul/custos/Bridge.kt").read()
SHIM=re.search(r'const val SHIM = """(.*?)"""', kt, re.S).group(1)
FAKE="""window.CustosBridge={send:function(s){var m=JSON.parse(s);var S={youtube:{},instagram:{},facebook:{},x:{},music:{enabled:true,minutes:15,windowHours:5,startHour:7,endHour:22},
daily:{x:30,instagram:20,facebook:10,youtube:0},quiet:{enabled:true,start:'23:30',end:'07:00'},intention:{enabled:true,seconds:8,everyMinutes:30},allowlist:[],paused:{social:false,youtube:false,music:false}};
if(m.type==='dashboard')return JSON.stringify({usage:{},settings:S,music:{ok:true,left:900},pw:{adult:true,social:false,youtube:true,music:false},installedAt:Date.now(),
 phone:{accessibility:true,admin:true,dns:true,dnsAuto:false,music:true,guardian:true,detective:false,usbDebugging:true,shizukuInstalled:true,shizukuRunning:false,shizukuPermitted:false,fullActive:false,fullStatus:{}}});return '{}';}};"""
async def main():
    async with async_playwright() as p:
        b=await p.chromium.launch(executable_path="/usr/bin/google-chrome",args=["--headless=new","--no-sandbox"])
        ctx=await b.new_context(viewport={"width":412,"height":900})
        await ctx.add_init_script(FAKE+SHIM)
        async def route(r):
            path=r.request.url.split("custos.local/")[1].split("?")[0].split("#")[0]
            ct="text/css" if path.endswith(".css") else "image/png" if path.endswith(".png") else "application/javascript" if path.endswith(".js") else "text/html"
            await r.fulfill(status=200,content_type=ct,body=open(f"{E}/{path}","rb").read())
        await ctx.route("https://custos.local/**",route)
        pg=await ctx.new_page(); errs=[]; pg.on("pageerror",lambda e:errs.append(str(e)))
        await pg.goto("https://custos.local/options.html"); await asyncio.sleep(1); await pg.click('[data-tab=phone]'); await asyncio.sleep(0.3)
        vis=await pg.evaluate("!document.getElementById('phoneTab').hidden")
        on=await pg.evaluate("document.querySelector('nav button.on').dataset.tab")
        print("errors:",errs,"| phone tab visible:",vis,"| opened tab:",on)
        await pg.screenshot(path="/home/claude/shots/phone.png",full_page=True)
        await b.close()
asyncio.run(main())
