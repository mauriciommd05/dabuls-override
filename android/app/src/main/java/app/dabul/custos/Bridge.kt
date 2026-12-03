package app.dabul.custos

import android.app.Activity
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Runs the extension's own dashboard page inside the app:
 * chrome.runtime.sendMessage(...) -> CustosBridge.send(json) -> the same answers bg.js gives on the PC.
 */
class Bridge(private val act: Activity) {

    @JavascriptInterface
    fun send(raw: String): String = try { handle(JSONObject(raw)).toString() } catch (e: Exception) { JSONObject().put("error", e.toString()).toString() }

    private fun handle(m: JSONObject): Any = Router.handle(act.applicationContext, m, act)

    companion object {
        /** Injected before the dashboard's scripts: makes chrome.runtime work inside the app. */
        const val SHIM = """
        (function(){
          if (window.__custosShim) return; window.__custosShim = true;
          var call = function(msg){ try { return JSON.parse(CustosBridge.send(JSON.stringify(msg))); } catch(e) { return null; } };
          window.chrome = window.chrome || {};
          window.chrome.runtime = {
            sendMessage: function(msg, cb){ var r = call(msg); if (typeof cb === 'function') { setTimeout(function(){ cb(r); }, 0); } return Promise.resolve(r); },
            getURL: function(p){ return 'https://custos.local/' + p; },
            getManifest: function(){ return { version: 'android', content_scripts: [{ matches: ['*://m.youtube.com/*', '*://www.youtube.com/*'] }] }; },
            openOptionsPage: function(){ location.href = 'https://custos.local/options.html'; }
          };
          window.__custosAndroid = true;
        })();
        """
    }
}
