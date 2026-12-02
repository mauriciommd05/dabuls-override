package app.dabul.custos

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Same rules as the browser extension's bg.js, so phone and PC behave identically. */
object Engine {
    private const val P = "custos"

    // Phone defaults are a little stricter than PC: the phone is where the doomscrolling happens.
    val DEFAULTS = """
    {
      "youtube": {"blankHome": true, "hideRecs": true, "hideShorts": true, "blankFeeds": true, "noAutoplay": true},
      "instagram": {"blankExplore": true, "blockReelsTab": true, "singleReel": true, "hideSuggested": true},
      "facebook": {"blockReelsTab": true, "blockWatch": true, "singleReel": true, "hideReelShelves": true},
      "x": {"singleVideo": true, "forceFollowing": true, "blankExplore": true, "hideTrends": true, "hideSensitive": true},
      "music": {"enabled": true, "minutes": 15, "windowHours": 5, "startHour": 7, "endHour": 22},
      "daily": {"x": 30, "instagram": 20, "facebook": 10, "youtube": 0},
      "quiet": {"enabled": true, "start": "23:30", "end": "07:00"},
      "intention": {"enabled": true, "seconds": 8, "everyMinutes": 30},
      "allowlist": [],
      "phone": {"blockedApps": ["com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.kwai.video", "com.facebook.katana", "com.google.android.youtube"],
                "guardSettings": true}
    }""".trimIndent()

    private fun prefs(c: Context) = c.getSharedPreferences(P, Context.MODE_PRIVATE)

    // ---------------- settings ----------------
    fun settings(c: Context): JSONObject {
        val out = JSONObject(DEFAULTS)
        val saved = prefs(c).getString("settings", null)?.let { JSONObject(it) } ?: return out
        for (k in saved.keys()) {
            val v = saved.get(k)
            if (v is JSONObject && out.optJSONObject(k) != null) {
                val dst = out.getJSONObject(k)
                for (kk in v.keys()) dst.put(kk, v.get(kk))
            } else out.put(k, v)
        }
        return out
    }

    /** Settings plus the current pause state (what the web pages and site rules read). */
    fun settingsWithPause(c: Context): JSONObject = settings(c).put("paused", JSONObject()
        .put("social", isPaused(c, "social")).put("youtube", isPaused(c, "youtube")).put("music", isPaused(c, "music"))
        .put("socialUntil", pausedUntil(c, "social")).put("youtubeUntil", pausedUntil(c, "youtube")).put("musicUntil", pausedUntil(c, "music")))

    fun saveSettings(c: Context, s: JSONObject) { s.remove("paused"); prefs(c).edit().putString("settings", s.toString()).apply() }

    /** Which password protects a setting. */
    fun groupOf(path: String): String = when {
        Regex("^music\\b").containsMatchIn(path) -> "music"
        Regex("^youtube\\b|^daily\\.youtube").containsMatchIn(path) -> "youtube"
        Regex("^(instagram|facebook|x|quiet|intention)\\b|^daily\\.|^phone\\.blockedApps").containsMatchIn(path) -> "social"
        else -> "adult"
    }

    /** Which changes loosen protection (need the guardian password). Mirrors bg.js isLooser. */
    fun looser(a: Any?, b: Any?, path: String = ""): List<String> {
        val out = mutableListOf<String>()
        if (a !is JSONObject) return out
        val bb = b as? JSONObject ?: JSONObject()
        val keys = (a.keys().asSequence() + bb.keys().asSequence()).toSet()
        for (k in keys) {
            if (k == "paused") continue
            val p = if (path.isEmpty()) k else "$path.$k"
            val x = a.opt(k); val y = bb.opt(k)
            when {
                x is JSONArray || y is JSONArray -> {
                    val xs = (x as? JSONArray)?.let { arr -> (0 until arr.length()).map { arr.get(it).toString() } } ?: emptyList()
                    val ys = (y as? JSONArray)?.let { arr -> (0 until arr.length()).map { arr.get(it).toString() } } ?: emptyList()
                    // for blockedApps, removing an app loosens; for allowlist, adding a site loosens
                    if (k == "blockedApps") { if (xs.any { it !in ys }) out.add(p) }
                    else if (ys.any { it !in xs }) out.add(p)
                }
                x is JSONObject -> out.addAll(looser(x, y, p))
                x is Boolean -> if (x && y != true) out.add(p)
                x is Number -> {
                    val xv = x.toDouble(); val yv = (y as? Number)?.toDouble() ?: 0.0
                    if (p.startsWith("daily.")) { if (xv > 0 && (yv == 0.0 || yv > xv)) out.add(p) }
                    else if (Regex("minutes|Minutes|endHour").containsMatchIn(p) && yv > xv) out.add(p)
                    else if (Regex("windowHours|seconds|startHour").containsMatchIn(p) && yv < xv) out.add(p)
                }
                x is String -> if (x != y) out.add(p)
            }
        }
        return out
    }

    // ---------------- time ----------------
    fun dayKey(cal: Calendar = Calendar.getInstance()) =
        "%04d-%02d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))

    private fun mins(hhmm: String): Int { val (h, m) = hhmm.split(":").map { it.toInt() }; return h * 60 + m }

    fun inQuiet(q: JSONObject, now: Calendar = Calendar.getInstance()): Boolean {
        if (!q.optBoolean("enabled")) return false
        val t = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val a = mins(q.getString("start")); val b = mins(q.getString("end"))
        return if (a <= b) t in a until b else t >= a || t < b
    }

    data class MusicWin(val open: Boolean, val key: String = "", val endsAt: Long = 0, val nextAt: Long = 0)

    fun musicWindow(m: JSONObject, now: Calendar = Calendar.getInstance()): MusicWin {
        val start = m.getDouble("startHour"); val end = m.getDouble("endHour"); val len = m.getDouble("windowHours")
        val h = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0
        if (h < start || h >= end) {
            val next = now.clone() as Calendar
            if (h >= end) next.add(Calendar.DAY_OF_MONTH, 1)
            next.set(Calendar.HOUR_OF_DAY, start.toInt()); next.set(Calendar.MINUTE, 0); next.set(Calendar.SECOND, 0)
            return MusicWin(false, nextAt = next.timeInMillis)
        }
        val idx = ((h - start) / len).toInt()
        val endH = minOf(start + (idx + 1) * len, end)
        val e = now.clone() as Calendar
        e.set(Calendar.HOUR_OF_DAY, endH.toInt()); e.set(Calendar.MINUTE, ((endH % 1) * 60).toInt()); e.set(Calendar.SECOND, 0)
        return MusicWin(true, key = "${dayKey(now)}#$idx", endsAt = e.timeInMillis)
    }

    // ---------------- usage ----------------
    @Synchronized fun usage(c: Context): JSONObject = JSONObject(prefs(c).getString("usage", "{}")!!)

    @Synchronized fun bump(c: Context, group: String, name: String, amount: Int = 1) {
        val u = usage(c); val d = dayKey()
        val day = u.optJSONObject(d) ?: JSONObject().put("secs", JSONObject()).put("events", JSONObject())
        val g = day.getJSONObject(group); g.put(name, g.optInt(name) + amount)
        u.put(d, day)
        val keys = u.keys().asSequence().sorted().toList()
        if (keys.size > 120) keys.take(keys.size - 120).forEach { u.remove(it) }
        prefs(c).edit().putString("usage", u.toString()).apply()
    }

    fun status(c: Context, site: String): JSONObject {
        if (isPaused(c, when (site) { "music" -> "music"; "youtube" -> "youtube"; else -> "social" })) return JSONObject().put("ok", true).put("paused", true)
        val s = settings(c); val now = Calendar.getInstance()
        val today = usage(c).optJSONObject(dayKey()) ?: JSONObject().put("secs", JSONObject())
        if (site != "music" && inQuiet(s.getJSONObject("quiet"), now)) {
            val q = s.getJSONObject("quiet"); val (h, m) = q.getString("end").split(":").map { it.toInt() }
            val until = now.clone() as Calendar
            if (now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE) >= mins(q.getString("start"))) until.add(Calendar.DAY_OF_MONTH, 1)
            until.set(Calendar.HOUR_OF_DAY, h); until.set(Calendar.MINUTE, m); until.set(Calendar.SECOND, 0)
            return JSONObject().put("ok", false).put("reason", "quiet").put("until", until.timeInMillis)
        }
        if (site == "music") {
            val m = s.getJSONObject("music")
            if (!m.optBoolean("enabled")) return JSONObject().put("ok", true)
            val w = musicWindow(m, now)
            if (!w.open) return JSONObject().put("ok", false).put("reason", "music-closed").put("until", w.nextAt)
            val used = JSONObject(prefs(c).getString("musicWin", "{}")!!).optInt(w.key)
            val left = m.getInt("minutes") * 60 - used
            return if (left <= 0) JSONObject().put("ok", false).put("reason", "music-budget").put("until", w.endsAt)
            else JSONObject().put("ok", true).put("left", left).put("endsAt", w.endsAt)
        }
        val cap = s.getJSONObject("daily").optInt(site)
        if (cap > 0) {
            val used = today.getJSONObject("secs").optInt(site)
            if (used >= cap * 60) {
                val mid = now.clone() as Calendar
                mid.add(Calendar.DAY_OF_MONTH, 1); mid.set(Calendar.HOUR_OF_DAY, 0); mid.set(Calendar.MINUTE, 0); mid.set(Calendar.SECOND, 0)
                return JSONObject().put("ok", false).put("reason", "daily").put("until", mid.timeInMillis).put("cap", cap)
            }
            return JSONObject().put("ok", true).put("left", cap * 60 - used)
        }
        return JSONObject().put("ok", true)
    }

    @Synchronized fun beat(c: Context, site: String, secsIn: Int): JSONObject {
        val secs = secsIn.coerceIn(0, 30)
        bump(c, "secs", site, secs)
        if (site == "music") {
            val w = musicWindow(settings(c).getJSONObject("music"))
            if (w.open) {
                val mw = JSONObject(prefs(c).getString("musicWin", "{}")!!)
                mw.put(w.key, mw.optInt(w.key) + secs)
                for (k in mw.keys().asSequence().toList()) if (!k.startsWith(dayKey())) mw.remove(k)
                prefs(c).edit().putString("musicWin", mw.toString()).apply()
            }
        }
        return status(c, site)
    }

    // ---------------- intention prompt ----------------
    fun intentionNeeded(c: Context, site: String): JSONObject {
        val i = settings(c).getJSONObject("intention")
        if (isPaused(c, "social") || !i.optBoolean("enabled") || site !in listOf("x", "instagram", "facebook")) return JSONObject().put("need", false)
        val last = prefs(c).getLong("intent_$site", 0)
        val fresh = System.currentTimeMillis() - last < i.getInt("everyMinutes") * 60_000L
        return JSONObject().put("need", !fresh).put("seconds", i.getInt("seconds"))
    }

    fun intentionDone(c: Context, site: String, reason: String) {
        prefs(c).edit().putLong("intent_$site", System.currentTimeMillis()).apply()
        bump(c, "events", "intent_$reason")
    }

    // ---------------- three passwords: adult (guardian), social, youtube ----------------
    private fun hash(pw: String, salt: ByteArray, iter: Int): String {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bits = f.generateSecret(PBEKeySpec(pw.toCharArray(), salt, iter, 256)).encoded
        return Base64.encodeToString(bits, Base64.NO_WRAP)
    }
    val GROUPS = listOf("adult", "social", "youtube", "music")
    val PAUSABLE = listOf("social", "youtube", "music")

    fun hasPw(c: Context, g: String) = prefs(c).contains("pw_${g}_hash")

    fun setPw(c: Context, g: String, pw: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs(c).edit().putString("pw_${g}_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("pw_${g}_hash", hash(pw, salt, 120_000)).apply()
    }

    /** True if correct, or if that area has no password yet. */
    fun checkPw(c: Context, g: String, pw: String?): Boolean {
        val p = prefs(c)
        val salt = Base64.decode(p.getString("pw_${g}_salt", null) ?: return true, Base64.NO_WRAP)
        val ok = hash(pw ?: "", salt, 120_000) == p.getString("pw_${g}_hash", "")
        if (!ok) { Thread.sleep(1500); bump(c, "events", "pw_fail_$g") }
        return ok
    }

    fun pausedUntil(c: Context, g: String) = prefs(c).getLong("paused_$g", 0)
    fun isPaused(c: Context, g: String) = System.currentTimeMillis() < pausedUntil(c, g)
    fun pause(c: Context, g: String, until: Long) { prefs(c).edit().putLong("paused_$g", until).apply(); bump(c, "events", "pause_$g") }
    fun relock(c: Context, g: String) = prefs(c).edit().remove("paused_$g").apply()

    /** After the adult-filter password is typed on a protected settings screen, it stays open briefly. */
    fun unlockFor(c: Context, minutes: Int) = prefs(c).edit().putLong("unlockedUntil", System.currentTimeMillis() + minutes * 60_000L).apply()
    fun isUnlocked(c: Context) = System.currentTimeMillis() < prefs(c).getLong("unlockedUntil", 0)

    fun installedAt(c: Context): Long {
        val p = prefs(c)
        if (!p.contains("installedAt")) p.edit().putLong("installedAt", System.currentTimeMillis()).apply()
        return p.getLong("installedAt", System.currentTimeMillis())
    }

    fun flag(c: Context, k: String) = prefs(c).getBoolean(k, false)
    fun setFlag(c: Context, k: String, v: Boolean) = prefs(c).edit().putBoolean(k, v).apply()
    fun putString(c: Context, k: String, v: String) = prefs(c).edit().putString(k, v).apply()
    fun getString(c: Context, k: String) = prefs(c).getString(k, "") ?: ""
}
