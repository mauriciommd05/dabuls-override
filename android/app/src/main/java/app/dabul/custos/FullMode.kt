package app.dabul.custos

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.provider.Settings
import android.util.Base64
import org.json.JSONObject
import rikka.shizuku.Shizuku

/**
 * Full mode for Chrome: starts ChromeInjector through Shizuku and hands it the same scripts the PC extension runs.
 * Started by the accessibility service (which Android keeps running), so it survives the app being closed.
 * After a phone restart Shizuku must be started again (Shizuku app → Start); the app reminds you.
 */
object FullMode {
    private var injector: IChromeInjector? = null
    private var appCtx: Context? = null
    @Volatile var lastStatus: JSONObject = JSONObject()

    fun shizukuInstalled(c: Context) = try { c.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true } catch (_: Exception) { false }
    fun shizukuRunning() = try { Shizuku.pingBinder() } catch (_: Exception) { false }
    fun permitted() = shizukuRunning() && try { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Exception) { false }
    fun usbDebugging(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
    /** Considered active if the injector reported attached tabs in the last 30 seconds. */
    fun active(c: Context) = System.currentTimeMillis() - Engine.getString(c, "fullSeen").toLongOrNull().let { it ?: 0L } < 30_000

    fun requestPermission() { if (shizukuRunning() && !permitted()) try { Shizuku.requestPermission(42) } catch (_: Exception) { } }

    private val callback = object : IInjectorCallback.Stub() {
        override fun onMessage(json: String): String {
            val c = appCtx ?: return "null"
            return try { Router.handle(c, JSONObject(json), null).toString() } catch (_: Exception) { "null" }
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val inj = IChromeInjector.Stub.asInterface(binder)
            injector = inj
            appCtx?.let { c -> try { inj.start(payload(c), callback) } catch (_: Exception) { } }
        }
        override fun onServiceDisconnected(name: ComponentName) { injector = null }
    }

    private fun args(c: Context) = Shizuku.UserServiceArgs(ComponentName(c.packageName, ChromeInjector::class.java.name))
        .daemon(false).processNameSuffix("injector").debuggable(false).version(3)

    /** Call often (every tick): binds when Shizuku is up and permitted, records health. */
    fun ensure(c: Context) {
        appCtx = c.applicationContext
        if (!permitted()) return
        val inj = injector
        if (inj == null) { try { Shizuku.bindUserService(args(c), conn) } catch (_: Exception) { }; return }
        try {
            val st = JSONObject(inj.status())
            lastStatus = st
            if (st.optBoolean("running") && st.optString("error").isEmpty() && st.optJSONArray("sockets")?.length() ?: 0 > 0)
                Engine.putString(c, "fullSeen", System.currentTimeMillis().toString())
        } catch (_: Exception) { injector = null }
    }

    /** Settings changed (e.g. a pause): restart injection so new pages get the new state immediately. */
    fun reload(c: Context) { try { injector?.start(payload(c), callback) } catch (_: Exception) { } }

    /** One script for every page: picks the site, then runs the extension's shared code + that site's rules. */
    fun payload(c: Context): String {
        fun a(p: String) = c.assets.open("web/$p").bufferedReader().use { it.readText() }
        fun css(p: String) = "(function add(){var d=document.documentElement;if(!d){return setTimeout(add,0);}var s=document.createElement('style');s.textContent=" +
            JSONObject.quote(a(p)) + ";d.appendChild(s);})();"
        val icon = "data:image/png;base64," + Base64.encodeToString(c.assets.open("web/icons/128.png").readBytes(), Base64.NO_WRAP)
        val shim = """
            if (window.__overrideCDP) return; window.__overrideCDP = true;
            var pending = {}, n = 0;
            window.__overrideReply = function(id, r){ var p = pending[id]; if (p) { delete pending[id]; p(r); } };
            var send = function(msg){ return new Promise(function(res){ var id = ++n; pending[id] = res;
              try { ${ChromeInjector.BINDING}(JSON.stringify({id: id, msg: msg})); } catch (e) { delete pending[id]; res(null); }
              setTimeout(function(){ if (pending[id]) { delete pending[id]; res(null); } }, 6000); }); };
            window.chrome = { runtime: {
              sendMessage: function(m, cb){ var p = send(m); if (typeof cb === 'function') p.then(cb); return p; },
              getURL: function(p){ return p.indexOf('icons/') === 0 ? ${JSONObject.quote(icon)} : 'about:blank'; }
            } };
        """.trimIndent()
        return """
            (function(){
              var h = location.hostname, site =
                h === 'music.youtube.com' || h === 'open.spotify.com' ? 'music' :
                /(^|\.)youtube\.com$/.test(h) ? 'youtube' :
                /(^|\.)instagram\.com$/.test(h) ? 'instagram' :
                /(^|\.)facebook\.com$/.test(h) ? 'facebook' :
                /(^|\.)(x|twitter)\.com$/.test(h) ? 'x' : null;
              if (!site) return;
              $shim
              ${a("common.js")}
              if (site === 'youtube') { ${css("sites/youtube.css")} ${a("sites/youtube.js")} }
              if (site === 'instagram') { ${css("sites/instagram.css")} ${a("sites/instagram.js")} }
              if (site === 'facebook') { ${css("sites/facebook.css")} ${a("sites/facebook.js")} }
              if (site === 'x') { ${css("sites/x.css")} ${a("sites/x.js")} }
              if (site === 'music') { ${a("sites/music.js")} }
            })();
        """.trimIndent()
    }
}
