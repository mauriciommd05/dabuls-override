package app.dabul.custos

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Screen-recognition rules for the Instagram and X apps, refreshed automatically twice a day from the project's
 * GitHub repo. When Instagram or X change their app, the rules file can be fixed once and every installed copy
 * picks it up by itself — no new app version, nothing to reinstall.
 */
object RemoteRules {
    const val URL_RULES = "https://raw.githubusercontent.com/mauriciommd05/dabuls-override/main/rules/android.json"

    private val DEFAULTS = JSONObject("""
    {
      "ig": {
        "viewerIds": ["clips_viewer_view_pager","clips_viewer_container","clips_viewer_fragment_container","clips_swipe_refresh_container","clips_media_component"],
        "reelsTabIds": ["clips_tab"],
        "searchTabIds": ["search_tab"],
        "searchEditIds": ["action_bar_search_edit_text","search_edit_text"],
        "actionBarIds": ["action_bar_container","action_bar"],
        "tabBarIds": ["tab_bar"],
        "viewerClassRegex": "Clips|Reel(s)?Viewer"
      },
      "x": {
        "viewerIds": ["immersive_video_player","immersive_media_container","video_player_view_pager","immersive_pager"],
        "viewerClassRegex": "Immersive|VideoPlayer|MediaViewer|Gallery|FullscreenVideo"
      }
    }""")
    @Volatile private var rules: JSONObject = DEFAULTS

    fun get(c: Context): JSONObject {
        val cached = Engine.getString(c, "remoteRules")
        if (rules === DEFAULTS && cached.isNotEmpty()) try { rules = merge(JSONObject(cached)) } catch (_: Exception) { }
        val last = Engine.getString(c, "remoteRulesAt").toLongOrNull() ?: 0L
        if (System.currentTimeMillis() - last > 12 * 3600_000L) refresh(c)
        return rules
    }

    fun list(c: Context, app: String, key: String): List<String> =
        get(c).optJSONObject(app)?.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

    fun regex(c: Context, app: String, key: String): Regex =
        Regex(get(c).optJSONObject(app)?.optString(key).orEmpty().ifEmpty { "^$" }, RegexOption.IGNORE_CASE)

    /** Remote lists are added to the built-in ones, never replace them. */
    private fun merge(remote: JSONObject): JSONObject {
        val out = JSONObject(DEFAULTS.toString())
        for (app in remote.keys()) {
            val r = remote.optJSONObject(app) ?: continue
            val o = out.optJSONObject(app) ?: JSONObject().also { out.put(app, it) }
            for (k in r.keys()) {
                val v = r.get(k)
                if (v is org.json.JSONArray && o.optJSONArray(k) != null) { val have = o.getJSONArray(k); for (i in 0 until v.length()) have.put(v.get(i)) }
                else o.put(k, v)
            }
        }
        return out
    }

    private fun refresh(c: Context) {
        Engine.putString(c, "remoteRulesAt", System.currentTimeMillis().toString())
        thread(isDaemon = true) {
            try {
                val con = URL(URL_RULES).openConnection() as HttpURLConnection
                con.connectTimeout = 8000; con.readTimeout = 8000
                if (con.responseCode == 200) {
                    val txt = con.inputStream.bufferedReader().use { it.readText() }
                    rules = merge(JSONObject(txt))
                    Engine.putString(c, "remoteRules", txt)
                }
            } catch (_: Exception) { }
        }
    }
}
