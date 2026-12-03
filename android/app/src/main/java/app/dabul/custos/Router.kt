package app.dabul.custos

import android.app.Activity
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** One message handler for the dashboard (Bridge) and for Chrome pages in Full mode: same answers as the PC's bg.js. */
object Router {
    private fun pwMap(c: Context) = JSONObject().apply { Engine.GROUPS.forEach { put(it, Engine.hasPw(c, it)) } }

    fun handle(c: Context, m: JSONObject, act: Activity?): Any {
        return when (m.optString("type")) {
            "settings" -> Engine.settingsWithPause(c).also { s -> s.optJSONObject("youtube")?.put("hideShorts", false) }   // Shorts are left to his other app
            "status" -> Engine.status(c, m.getString("site"))
            "musicInfo" -> Engine.status(c, "music")
            "beat" -> Engine.beat(c, m.getString("site"), m.optInt("secs"))
            "event" -> { Engine.bump(c, "events", m.getString("name")); JSONObject() }
            "pwState" -> pwMap(c)
            "pwSet" -> {
                val g = m.getString("group")
                if (g !in Engine.GROUPS) JSONObject().put("ok", false)
                else if (Engine.hasPw(c, g) && !Engine.checkPw(c, g, m.optString("old"))) JSONObject().put("ok", false).put("reason", "wrong")
                else { Engine.setPw(c, g, m.getString("pw")); JSONObject().put("ok", true) }
            }
            "pause" -> {
                val g = m.getString("group")
                if (g !in Engine.PAUSABLE || !Engine.checkPw(c, g, m.optString("pw"))) JSONObject().put("ok", false)
                else {
                    val until = if (m.optString("minutes") == "midnight") Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59) }.timeInMillis
                    else System.currentTimeMillis() + minOf(m.optInt("minutes", 15), 240) * 60_000L
                    Engine.pause(c, g, until); FullMode.reload(c); JSONObject().put("ok", true).put("until", until)
                }
            }
            "relock" -> { Engine.relock(c, m.getString("group")); FullMode.reload(c); JSONObject().put("ok", true) }
            "saveSettings" -> {
                val next = m.getJSONObject("settings")
                val loose = Engine.looser(Engine.settings(c), next)
                val need = loose.map { Engine.groupOf(it) }.distinct()
                val pws = m.optJSONObject("pws") ?: JSONObject()
                val failed = need.filter { !Engine.checkPw(c, it, pws.optString(it, "")) }
                if (failed.isNotEmpty()) JSONObject().put("ok", false).put("looser", JSONArray(loose)).put("need", JSONArray(failed))
                else { Engine.saveSettings(c, next); FullMode.reload(c); JSONObject().put("ok", true).put("looser", JSONArray(loose)) }
            }
            "dashboard" -> JSONObject().put("usage", Engine.usage(c)).put("settings", Engine.settingsWithPause(c))
                .put("music", Engine.status(c, "music")).put("pw", pwMap(c)).put("installedAt", Engine.installedAt(c))
                .put("phone", Setup.state(c))
            "phoneFix" -> { act?.runOnUiThread { Setup.fix(act, m.getString("what")) }; JSONObject() }
            "detectiveReport" -> JSONObject().put("text", report(c))
            "fullBeat" -> { FullMode.beat(m.optString("site")); JSONObject() }
            "detective" -> { Engine.setFlag(c, "detective", m.getBoolean("on")); JSONObject() }
            else -> JSONObject()
        }
    }

    /** Detective report: screen IDs + addresses already recorded, plus Full mode diagnostics. */
    fun report(c: Context): String {
        val st = FullMode.lastStatus
        val ver = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName } catch (_: Exception) { "?" }
        return ("DABUL's Override report · v$ver · ${java.util.Date()}\n" +
            "Full mode: paired=${FullMode.paired(c)} connected=${FullMode.connected(c)} active=${FullMode.active(c)}\n" +
            "Scripts running in Chrome: ${FullMode.beatsInfo()}\n" +
            "Chrome check: ${st}\n" +
            "Accessibility: ${Setup.accessibilityOn(c)}\n" +
            "Last error: ${Crash.last(c).ifEmpty { "none" }}\n---\n" + Engine.getString(c, "detective")).take(60_000)
    }
}
