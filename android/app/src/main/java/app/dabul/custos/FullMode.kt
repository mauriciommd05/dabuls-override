package app.dabul.custos

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Full mode for Chrome: Override's own Wireless-debugging link (Adb.kt) + ChromeLink, which runs the same scripts
 * the PC extension uses inside YouTube / Instagram / Facebook / X tabs.
 * Pair once. After a phone restart, just switch Wireless debugging back on: the app reconnects by itself.
 */
object FullMode {
    @Volatile private var link: ChromeLink? = null
    @Volatile private var connecting = false
    @Volatile private var lastTry = 0L
    @Volatile var lastStatus: JSONObject = JSONObject()

    fun paired(c: Context) = Engine.flag(c, "adbPaired")
    @Volatile private var connCache = false
    /** Cached; refreshed in the background so no screen ever waits on the connection. */
    fun connected(c: Context) = connCache
    private fun checkConnected(c: Context): Boolean { connCache = try { Adb.get(c).isConnected } catch (_: Throwable) { false }; return connCache }
    /**
     * Full mode counts as active only while it is really protecting a social tab in Chrome.
     * Otherwise the basic protection (covers + stopping swipes) stays on, so there is never a gap.
     */
    private val beats = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Called by the scripts running inside a Chrome tab, every few seconds, while that tab is on screen. */
    fun beat(site: String) { if (site.isNotEmpty()) beats[site] = System.currentTimeMillis() }
    /** True only while Override's scripts are confirmed running in a visible tab of that site. */
    fun activeFor(site: String) = System.currentTimeMillis() - (beats[site] ?: 0L) < 6_000
    fun active(c: Context) = beats.values.any { System.currentTimeMillis() - it < 8_000 }
    fun beatsInfo(): String = beats.entries.joinToString(", ") { "${it.key} ${(System.currentTimeMillis() - it.value) / 1000}s ago" }.ifEmpty { "none yet" }
    @Volatile private var ensuring = false

    fun connectSoon(c: Context) { Engine.setFlag(c, "fullEnabled", true); lastTry = 0; ensure(c) }

    /** Full mode is optional and OFF unless you switch it on (it needs Wireless debugging, which Android announces with a notification). */
    fun enabled(c: Context) = Engine.flag(c, "fullEnabled")

    /** One-time on update to 1.8: Full mode off, Wireless debugging off (removes Android's notification). */
    fun migrateOff(c: Context) {
        if (Engine.flag(c, "v18")) return
        Engine.setFlag(c, "v18", true)
        Engine.setFlag(c, "fullEnabled", false); Engine.setFlag(c, "fullWanted", false)
        try { link?.stop() } catch (_: Throwable) { }
        link = null
        try { android.provider.Settings.Global.putInt(c.contentResolver, "adb_wifi_enabled", 0) } catch (_: Throwable) { }
    }

    /**
     * After a restart Android switches Wireless debugging off. Once Override has granted itself
     * WRITE_SECURE_SETTINGS (done automatically, once, over its own debugging link), it switches
     * Wireless debugging back on by itself whenever the phone is on Wi-Fi.
     */
    fun autoWireless(c: Context) {
        if (!enabled(c) || !Setup.canEnforceDns(c)) return
        try {
            val cm = c.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) != true) return
            val cr = c.contentResolver
            if (android.provider.Settings.Global.getInt(cr, "adb_enabled", 0) != 1) android.provider.Settings.Global.putInt(cr, "adb_enabled", 1)
            if (android.provider.Settings.Global.getInt(cr, "adb_wifi_enabled", 0) != 1) android.provider.Settings.Global.putInt(cr, "adb_wifi_enabled", 1)
        } catch (_: Throwable) { }
    }

    /** One-time: ask the debugging service to give Override the permission used for auto Wireless debugging and DNS self-repair. */
    private fun grantSelf(c: Context) {
        if (Setup.canEnforceDns(c)) return
        try {
            val st = Adb.get(c).openStream("shell:pm grant ${c.packageName} android.permission.WRITE_SECURE_SETTINGS")
            st.openInputStream().readBytes(); st.close()
        } catch (_: Throwable) { }
    }

    /** Call often (every tick): connects when paired, starts the Chrome link, records health. */
    fun ensure(c: Context) {
        val ctx = c.applicationContext
        if (!paired(ctx) || !enabled(ctx) || ensuring) return
        ensuring = true
        thread(isDaemon = true) { try { ensureNow(ctx) } catch (_: Throwable) { } finally { ensuring = false } }
    }

    private fun ensureNow(ctx: Context) {
        android.util.Log.i("DABUL", "fullmode ensure: paired=${paired(ctx)} enabled=${enabled(ctx)} connected=${connCache}")
        if (!checkConnected(ctx)) autoWireless(ctx)
        if (!checkConnected(ctx)) {
            if (connecting || System.currentTimeMillis() - lastTry < 20_000) return
            connecting = true; lastTry = System.currentTimeMillis()
            thread(isDaemon = true) {
                try { Adb.get(ctx).connectTls(ctx, 8_000) } catch (_: Throwable) { }
                connecting = false
                if (checkConnected(ctx)) { grantSelf(ctx); startLink(ctx) }
            }
            return
        }
        if (link == null) { thread(isDaemon = true) { grantSelf(ctx) }; startLink(ctx) }
        try {
            val st = JSONObject(link?.status() ?: "{}")
            lastStatus = st
        } catch (_: Exception) { }
    }

    private fun startLink(c: Context) {
        val l = link ?: ChromeLink(c).also { link = it }
        try { l.start(payload(c)) } catch (_: Exception) { }
    }

    /** Settings changed (e.g. a pause): restart injection so pages get the new state. */
    fun reload(c: Context) { try { link?.start(payload(c)) } catch (_: Exception) { } }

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
              try { ${ChromeLink.BINDING}(JSON.stringify({id: id, msg: msg})); } catch (e) { delete pending[id]; res(null); }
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
              var beat = function(){ if (document.visibilityState === 'visible') chrome.runtime.sendMessage({type: 'fullBeat', site: site}); };
              beat(); setInterval(beat, 2500); document.addEventListener('visibilitychange', beat);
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
