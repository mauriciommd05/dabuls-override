package app.dabul.custos

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * Watches only the apps it guards; nothing leaves the phone.
 *  - Chrome (and other browsers): porn sites closed; on YouTube / Instagram / Facebook / X it covers feeds and
 *    recommendations and stops reel/video swiping, using the page address and what's on screen.
 *  - Instagram and X apps: reels feed off, one reel/video at a time, Explore covered.
 *  - Protects its own settings with the adult-filter password.
 * Websites and apps change their layout; "Detective mode" records what the app sees so the rules can be re-tuned.
 */
class CustosService : AccessibilityService() {

    companion object {
        const val IG = "com.instagram.android"
        const val X = "com.twitter.android"
        const val LABEL = "DABUL's Override"
        val APP_SITE = mapOf(IG to "instagram", X to "x", "com.facebook.katana" to "facebook", "com.google.android.youtube" to "youtube")
        val URL_BARS = mapOf(
            "com.android.chrome" to "com.android.chrome:id/url_bar",
            "org.mozilla.firefox" to "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
            "com.microsoft.emmx" to "com.microsoft.emmx:id/url_bar",
            "com.brave.browser" to "com.brave.browser:id/url_bar",
            "com.vivaldi.browser" to "com.vivaldi.browser:id/url_bar",
            "com.sec.android.app.sbrowser" to "com.sec.android.app.sbrowser:id/location_bar_edit_text",
            "com.opera.browser" to "com.opera.browser:id/url_field",
            "com.duckduckgo.mobile.android" to "com.duckduckgo.mobile.android:id/omnibarTextInput")
        val TOOLBARS = listOf("com.android.chrome:id/toolbar", "com.android.chrome:id/control_container")
        val GUARDED = setOf("com.android.settings", "com.google.android.packageinstaller", "com.android.packageinstaller", "com.google.android.permissioncontroller")
        val KW_HOST = listOf("porn", "xxx", "hentai", "xvideo", "xnxx", "xhamster", "redtube", "youporn", "onlyfan", "chaturbate", "camgirl",
            "camsex", "livesex", "sexcam", "sexvid", "sextape", "freesex", "stripchat", "bongacam", "fansly", "rule34", "milf")
        val GUARD_WORDS = listOf("force stop", "uninstall", "deactivate", "allow restricted settings", "forçar parada", "forçar interrupção", "desinstalar",
            "desativar", "forzar detención", "desactivar", "forcer l'arrêt", "désinstaller", "désactiver", "beenden erzwingen", "deinstallieren", "deaktivieren")
        val DNS_WORDS = listOf("private dns provider hostname", "nome do host do provedor de dns", "nombre de host del proveedor de dns", "nom d'hôte du fournisseur dns", "hostname des anbieters")
        val COMMENTS = listOf("Comments", "Comentários", "Comentarios", "Commentaires", "Kommentare", "Commenti")
        val FOLLOWING = listOf("Following", "Seguindo", "Siguiendo", "Abonnements", "Folge ich", "Seguiti")
    }

    private val h = Handler(Looper.getMainLooper())
    private val adult: HashSet<String> by lazy {
        try { assets.open("web/rules/domains.txt").bufferedReader().useLines { seq -> seq.map { it.trim() }.filter { it.isNotEmpty() }.toHashSet() } }
        catch (_: Exception) { hashSetOf() }
    }
    private var fgPkg = ""
    private var webSite: String? = null      // site open in a browser right now
    private var lastAction = 0L
    private var reelStart = 0L
    private var xViewerSince = 0L
    private var lastItem: String? = null      // reel/video id open in a browser
    private var lastWebCheck = 0L
    private var clickedFollowing = ""
    private var cover: FrameLayout? = null
    private var lastDetective = 0L

    override fun onServiceConnected() {
        Engine.installedAt(this)
        FullMode.autoWireless(this)   // right after a restart: Wireless debugging back on (when on Wi-Fi)
        FullMode.ensure(this)
        h.postDelayed(tick, 15_000)
        Thread { adult.size }.start()
    }

    private val tick = object : Runnable {
        override fun run() {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                FullMode.ensure(this@CustosService)
                if (FullMode.active(this@CustosService)) Engine.setFlag(this@CustosService, "fullWanted", true)
                else if (Engine.flag(this@CustosService, "fullWanted") && !FullMode.connected(this@CustosService)) remindShizuku()
                // in Full mode the scripts inside Chrome count website time themselves
                val webCounted = URL_BARS.containsKey(fgPkg) && !FullMode.active(this@CustosService)
                val site = APP_SITE[fgPkg] ?: if (webCounted) webSite else null
                if (site != null && pm.isInteractive) {
                    val st = Engine.beat(this@CustosService, site, 15)
                    if (!st.optBoolean("ok", true)) leave(st.optString("reason"), site, st.optLong("until"))
                }
                Setup.enforceDns(this@CustosService)
            } catch (_: Exception) { }
            h.postDelayed(this, 15_000)
        }
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return
        try {
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) onForeground(pkg, e.className?.toString() ?: "")
            val s = Engine.settings(this)
            val phone = s.getJSONObject("phone")
            val blocked = phone.getJSONArray("blockedApps").let { a -> (0 until a.length()).map { a.getString(it) } }
            var covering = false
            when {
                pkg in blocked && !Engine.isPaused(this, "social") -> { home(); show("app", pkg) }
                URL_BARS.containsKey(pkg) -> covering = browser(pkg, e, s)
                pkg == IG && !Engine.isPaused(this, "social") -> covering = instagram(e, s.getJSONObject("instagram"))
                pkg == X && !Engine.isPaused(this, "social") -> xApp(e, s.getJSONObject("x"))
                pkg in GUARDED && phone.optBoolean("guardSettings", true) -> guard(pkg)
            }
            if (!covering && !pkg.contains("inputmethod") && pkg != "com.android.systemui") hideCover()
            if (Engine.flag(this, "detective") && (pkg == IG || pkg == X || URL_BARS.containsKey(pkg))) detective(pkg, e)
        } catch (_: Exception) { }
    }

    // ---------- foreground / limits / intention ----------
    private fun onForeground(pkg: String, cls: String) {
        if (pkg == X) xViewerSince = if (Regex("Immersive|VideoPlayer|MediaViewer|Gallery", RegexOption.IGNORE_CASE).containsMatchIn(cls)) System.currentTimeMillis() else 0L
        if (pkg == fgPkg || pkg.contains("inputmethod") || pkg == "com.android.systemui") return
        val prev = fgPkg
        fgPkg = pkg
        if (!URL_BARS.containsKey(pkg)) webSite = null
        val site = APP_SITE[pkg] ?: return
        enterSite(site, prev != pkg)
    }

    /** Opening X / Instagram / Facebook / YouTube (app or website): limits, then the "why now?" pause. */
    private fun enterSite(site: String, fresh: Boolean) {
        val st = Engine.status(this, site)
        if (!st.optBoolean("ok", true)) { leave(st.optString("reason"), site, st.optLong("until")); return }
        if (fresh && Engine.intentionNeeded(this, site).optBoolean("need"))
            startActivity(Intent(this, BlockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("mode", "intention").putExtra("site", site))
    }

    private fun leave(reason: String, site: String, until: Long) {
        if (!debounce()) return
        home()
        Engine.bump(this, "events", "limit_$site")
        startActivity(Intent(this, BlockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("mode", reason).putExtra("site", site).putExtra("until", until))
    }

    // ---------- browsers ----------
    /** Returns true while a cover is being shown. */
    private fun browser(pkg: String, e: AccessibilityEvent, s: JSONObject): Boolean {
        val now = System.currentTimeMillis()
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastWebCheck < 250) return cover != null
        lastWebCheck = now
        val root = rootInActiveWindow ?: return cover != null
        val bar = root.findAccessibilityNodeInfosByViewId(URL_BARS[pkg]!!).firstOrNull() ?: return cover != null
        if (bar.isFocused) return false // typing an address
        val raw = bar.text?.toString()?.trim()?.lowercase() ?: return false
        if (raw.isEmpty()) return false
        val noScheme = raw.substringAfter("://")
        val host = noScheme.substringBefore("/").substringBefore("?").removePrefix("www.").removePrefix("m.").removePrefix("mobile.")
        val path = if (noScheme.contains("/")) "/" + noScheme.substringAfter("/") else ""   // empty if the browser shows only the domain
        val allow = s.getJSONArray("allowlist").let { a -> (0 until a.length()).map { a.getString(it) } }
        if (allow.any { host == it || host.endsWith(".$it") }) return false

        // porn sites: always
        if (!host.contains(" ") && (hostInList(host) || KW_HOST.any { host.contains(it) })) {
            if (debounce()) { performGlobalAction(GLOBAL_ACTION_BACK); Engine.bump(this, "events", "adult_block"); show("adult", pkg) }
            return false
        }

        val site = when {
            host == "music.youtube.com" -> "music"
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" -> "youtube"
            host == "instagram.com" || host.endsWith(".instagram.com") -> "instagram"
            host == "facebook.com" || host.endsWith(".facebook.com") -> "facebook"
            host == "x.com" || host == "twitter.com" -> "x"
            else -> null
        }
        val prevSite = webSite
        webSite = site
        if (site == null) { lastItem = null; return false }
        // Full mode: the extension's own scripts are running inside this page, so nothing to cover here
        if (FullMode.active(this)) return false
        if (site != prevSite) { lastItem = null; enterSite(site, true) }
        if (site == "music") return false
        if (Engine.isPaused(this, if (site == "youtube") "youtube" else "social")) return false
        val rules = s.getJSONObject(site)
        val webTop = Rect().also { r -> TOOLBARS.asSequence().mapNotNull { root.findAccessibilityNodeInfosByViewId(it).firstOrNull() }.firstOrNull()?.getBoundsInScreen(r) }.bottom
        val screenH = resources.displayMetrics.heightPixels

        when (site) {
            "youtube" -> {
                if (path.startsWith("/shorts/") && rules.optBoolean("hideShorts", true)) {
                    val id = path.removePrefix("/shorts/").substringBefore("?").substringBefore("/")
                    if (debounce()) { if (!setUrl(bar, "https://m.youtube.com/watch?v=$id")) { performGlobalAction(GLOBAL_ACTION_BACK); toast("Shorts are off") } }
                    return false
                }
                val feed = path == "/" || path.startsWith("/?") ||
                    (rules.optBoolean("blankFeeds", true) && Regex("^/(feed/(trending|explore|subscriptions)|gaming|podcasts)").containsMatchIn(path))
                if (feed && rules.optBoolean("blankHome", true)) {
                    showCover(webTop + dp(52), screenH, "Search for what you came for.\nTap the search icon above.")
                    return true
                }
                if (path.startsWith("/watch") && rules.optBoolean("hideRecs", true)) {
                    val panelOpen = root.findAccessibilityNodeInfosByText("Add a comment").isNotEmpty() || root.findAccessibilityNodeInfosByText("Adicione um comentário").isNotEmpty()
                    if (panelOpen) return false
                    val c = COMMENTS.asSequence().flatMap { root.findAccessibilityNodeInfosByText(it).asSequence() }
                        .firstOrNull { n -> val t = (n.text ?: n.contentDescription ?: "").toString(); COMMENTS.any { t.startsWith(it) } }
                    val top = Rect().also { r -> c?.getBoundsInScreen(r) }.bottom
                    if (c != null && top in (webTop + dp(80))..(screenH - dp(40))) {
                        showCover(top + dp(10), screenH, "No recommendations.\nComments are just above.")
                        return true
                    }
                }
            }
            "instagram" -> {
                if (Regex("^/reels/?$").containsMatchIn(path) && rules.optBoolean("blockReelsTab", true)) { stop("The Reels feed is off", "reels_tab_instagram"); return false }
                val id = Regex("^/reels?/([A-Za-z0-9_-]{5,})").find(path)?.groupValues?.get(1)
                if (swipe(id, rules.optBoolean("singleReel", true), "One reel at a time", "swipe_instagram")) return false
                if (Regex("^/explore/?$").containsMatchIn(path) && rules.optBoolean("blankExplore", true)) {
                    val edit = findEdit(root)
                    if (edit?.isFocused == true) return false
                    val top = Rect().also { r -> edit?.getBoundsInScreen(r) }.bottom.takeIf { it > 0 } ?: (webTop + dp(60))
                    showCover(top + dp(6), screenH - dp(56), "Explore is blank.\nUse the search bar.")
                    return true
                }
            }
            "facebook" -> {
                if ((Regex("^/(reels?/?$|reel/\\?|watch/?$|watch/\\?(?!v=))").containsMatchIn(path)) && rules.optBoolean("blockReelsTab", true)) { stop("The video feed is off", "reels_tab_facebook"); return false }
                val id = Regex("^/reels?/(\\d{5,})").find(path)?.groupValues?.get(1)
                if (swipe(id, rules.optBoolean("singleReel", true), "One reel at a time", "swipe_facebook")) return false
            }
            "x" -> {
                val id = Regex("/status/(\\d+)/(video|photo)/").find(path)?.groupValues?.get(1)
                if (swipe(id, rules.optBoolean("singleVideo", true), "One video at a time", "swipe_x")) return false
                if (path.startsWith("/home") && rules.optBoolean("forceFollowing", true) && clickedFollowing != raw) {
                    FOLLOWING.asSequence().flatMap { root.findAccessibilityNodeInfosByText(it).asSequence() }
                        .firstOrNull { it.text?.toString() in FOLLOWING && !it.isSelected }?.let { n -> clickedFollowing = raw; clickable(n)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                }
                if (Regex("^/explore(/tabs/[a-z_]+)?/?$").containsMatchIn(path) && rules.optBoolean("blankExplore", true)) {
                    val edit = findEdit(root)
                    if (edit?.isFocused == true) return false
                    val top = Rect().also { r -> edit?.getBoundsInScreen(r) }.bottom.takeIf { it > 0 } ?: (webTop + dp(60))
                    showCover(top + dp(6), screenH - dp(56), "Explore is blank.\nUse the search box.")
                    return true
                }
            }
        }
        return false
    }

    /** A different reel/video id appearing in the address bar = a swipe. The first one opened is allowed. */
    private fun swipe(id: String?, enabled: Boolean, msg: String, event: String): Boolean {
        if (id == null) { lastItem = null; return false }
        val prev = lastItem
        lastItem = id
        if (enabled && prev != null && prev != id && debounce()) {
            flash(); performGlobalAction(GLOBAL_ACTION_BACK); toast(msg); Engine.bump(this, "events", event)
            lastItem = prev
            return true
        }
        return false
    }

    private fun stop(msg: String, event: String) {
        if (!debounce()) return
        flash(); performGlobalAction(GLOBAL_ACTION_BACK); toast(msg); Engine.bump(this, "events", event)
    }

    /** Opens a different address in the same tab (Android 11+). */
    private fun setUrl(bar: AccessibilityNodeInfo, url: String): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        bar.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        h.postDelayed({
            val b = rootInActiveWindow?.findAccessibilityNodeInfosByViewId(bar.viewIdResourceName ?: "")?.firstOrNull() ?: return@postDelayed
            b.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, url) })
            h.postDelayed({ b.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) }, 120)
        }, 250)
        return true
    }

    private fun findEdit(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        walk(root, 0) { n -> if (found == null && n.isEditable && (n.className?.toString() ?: "").contains("EditText") && n.viewIdResourceName?.contains("url_bar") != true) found = n }
        return found
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n; var i = 0
        while (c != null && !c.isClickable && i < 4) { c = c.parent; i++ }
        return c
    }

    private fun hostInList(host: String): Boolean {
        var hst = host
        while (hst.contains(".")) { if (adult.contains(hst)) return true; hst = hst.substringAfter(".") }
        return false
    }

    // ---------- Instagram app ----------
    private fun id(n: AccessibilityNodeInfo, pkg: String, ids: List<String>) = ids.asSequence().mapNotNull { n.findAccessibilityNodeInfosByViewId("$pkg:id/$it").firstOrNull() }.firstOrNull()

    private fun instagram(e: AccessibilityEvent, s: JSONObject): Boolean {
        val rr = { k: String -> RemoteRules.list(this, "ig", k) }
        // tapping the Search tab: cover first, look second, so no reel thumbnail is ever drawn on screen
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && s.optBoolean("blankExplore", true)) {
            val vid = e.source?.viewIdResourceName?.substringAfter(":id/") ?: ""
            if (vid in rr("searchTabIds")) { val h = resources.displayMetrics.heightPixels; showCover((h * 0.14).toInt(), (h * 0.9).toInt(), "Explore is blank.\nUse the search bar."); return true }
        }
        val root = rootInActiveWindow ?: return cover != null
        val viewer = id(root, IG, rr("viewerIds")) ?: if (RemoteRules.regex(this, "ig", "viewerClassRegex").containsMatchIn(e.className ?: "") ) root else null
        val reelsTab = id(root, IG, rr("reelsTabIds"))
        val now = System.currentTimeMillis()
        if (viewer != null) {
            if (reelsTab?.isSelected == true && s.optBoolean("blockReelsTab", true)) { block("The Reels feed is off", "reels_tab_instagram"); return false }
            if (reelStart == 0L) reelStart = now
            if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && s.optBoolean("singleReel", true) && now - reelStart > 900) {
                block("One reel at a time", "swipe_instagram"); reelStart = 0L
            }
        } else reelStart = 0L

        val searchTab = id(root, IG, rr("searchTabIds"))
        val edit = id(root, IG, rr("searchEditIds"))
        val typing = edit != null && (edit.isFocused || !edit.text.isNullOrEmpty())
        if (s.optBoolean("blankExplore", true) && searchTab?.isSelected == true && viewer == null && !typing) {
            val top = Rect().also { r -> (edit ?: id(root, IG, rr("actionBarIds")))?.getBoundsInScreen(r) }.bottom.takeIf { it > 0 }
                ?: (resources.displayMetrics.heightPixels * 0.14).toInt()
            val bottom = Rect().also { r -> id(root, IG, rr("tabBarIds"))?.getBoundsInScreen(r) }.top.takeIf { it > 0 }
                ?: (resources.displayMetrics.heightPixels * 0.9).toInt()
            showCover(top, bottom, "Explore is blank.\nUse the search bar.")
            return true
        }
        return false
    }

    // ---------- X app ----------
    /**
     * Detects the full-screen video viewer three independent ways, so an X update rarely breaks it:
     * its screen name, known IDs, or simply "a video surface filling most of the screen".
     * Any vertical move inside it (your swipe OR X's own auto-advance) is answered within one frame:
     * an opaque cover goes up immediately, then Back. The next video is never visible.
     */
    private fun xApp(e: AccessibilityEvent, s: JSONObject) {
        if (!s.optBoolean("singleVideo", true)) return
        val now = System.currentTimeMillis()
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && RemoteRules.regex(this, "x", "viewerClassRegex").containsMatchIn(e.className ?: ""))
            xViewerSince = now
        val root = rootInActiveWindow ?: return
        val immersive = xViewerSince > 0 || id(root, X, RemoteRules.list(this, "x", "viewerIds")) != null || bigVideo(root)
        if (!immersive) { xViewerSince = 0L; return }
        if (xViewerSince == 0L) xViewerSince = now
        val moved = e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED &&
            (e.scrollDeltaY != 0 || e.toIndex != e.fromIndex || (e.className?.toString() ?: "").let { it.contains("ViewPager") || it.contains("RecyclerView") })
        if (moved && now - xViewerSince > 900) { block("One video at a time", "swipe_x"); xViewerSince = 0L }
    }

    /** A video surface (or player) covering ≥70% of the screen. */
    private fun bigVideo(root: AccessibilityNodeInfo): Boolean {
        val screen = resources.displayMetrics.widthPixels.toLong() * resources.displayMetrics.heightPixels
        var found = false
        walk(root, 0) { n ->
            if (found) return@walk
            val cls = n.className?.toString() ?: ""
            val desc = (n.contentDescription ?: "").toString().lowercase()
            if (cls.contains("SurfaceView") || cls.contains("TextureView") || cls.contains("PlayerView") || desc.contains("video player")) {
                val r = Rect(); n.getBoundsInScreen(r)
                if (r.width().toLong() * r.height() >= screen * 0.7) found = true
            }
        }
        return found
    }

    /** Cover the whole screen instantly, go back, then remove the cover. */
    private fun block(msg: String, event: String) {
        if (!debounce()) return
        flash()
        performGlobalAction(GLOBAL_ACTION_BACK)
        toast(msg); Engine.bump(this, "events", event)
    }

    private fun flash() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val v = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#27323A")) }
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.OPAQUE)
        try { wm.addView(v, lp); h.postDelayed({ try { wm.removeView(v) } catch (_: Exception) { } }, 700) } catch (_: Exception) { }
    }

    // ---------- protect the protections (adult-filter password) ----------
    private fun guard(pkg: String) {
        if (!Engine.hasPw(this, "adult") || Engine.isUnlocked(this)) return
        val root = rootInActiveWindow ?: return
        val texts = ArrayList<String>(); var hasSwitch = false
        walk(root, 0) { n ->
            n.text?.let { texts.add(it.toString().lowercase()) }
            n.contentDescription?.let { texts.add(it.toString().lowercase()) }
            val c = n.className?.toString() ?: ""
            if (c.contains("Switch") || c.contains("CheckBox")) hasSwitch = true
        }
        val all = texts.joinToString("\n")
        val mentionsUs = all.contains(LABEL.lowercase())
        val danger = when {
            pkg.contains("packageinstaller") -> mentionsUs
            DNS_WORDS.any { all.contains(it) } -> true
            mentionsUs && (hasSwitch || GUARD_WORDS.any { all.contains(it) }) -> true
            else -> false
        }
        if (danger && debounce()) { performGlobalAction(GLOBAL_ACTION_BACK); show("guard", pkg) }
    }

    private fun walk(n: AccessibilityNodeInfo?, depth: Int, f: (AccessibilityNodeInfo) -> Unit) {
        if (n == null || depth > 30) return
        f(n)
        for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1, f)
    }

    // ---------- detective mode: screen IDs and the address bar only ----------
    private fun detective(pkg: String, e: AccessibilityEvent) {
        val now = System.currentTimeMillis()
        if (now - lastDetective < 2000) return
        lastDetective = now
        val root = rootInActiveWindow ?: return
        val ids = sortedSetOf<String>()
        walk(root, 0) { n -> n.viewIdResourceName?.let { ids.add(it.substringAfter(":id/") + if (n.isSelected) "*" else "") } }
        val url = URL_BARS[pkg]?.let { root.findAccessibilityNodeInfosByViewId(it).firstOrNull()?.text?.toString() } ?: ""
        val line = "${java.text.SimpleDateFormat("HH:mm:ss").format(now)} $pkg ev=${e.eventType} cls=${e.className} url=$url ids=${ids.take(80).joinToString(",")}"
        val prev = Engine.getString(this, "detective").lines().takeLast(40)
        Engine.putString(this, "detective", (prev + line).joinToString("\n"))
    }

    // ---------- helpers ----------
    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun debounce(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastAction < 1500) return false
        lastAction = now; return true
    }

    private fun home() = performGlobalAction(GLOBAL_ACTION_HOME)

    private var reminded = false
    private fun remindShizuku() {
        if (reminded) return
        reminded = true
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel("full", "Full mode", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = android.app.PendingIntent.getActivity(this, 1, open, android.app.PendingIntent.FLAG_IMMUTABLE)
        val n = android.app.Notification.Builder(this, "full").setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Override: Chrome Full mode is off")
            .setContentText("Connect to Wi-Fi: Override turns Wireless debugging back on and reconnects by itself. If not, tap here.")
            .setContentIntent(pi).setAutoCancel(true).build()
        nm.notify(21, n)
    }

    private fun show(mode: String, pkg: String) =
        startActivity(Intent(this, BlockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("mode", mode).putExtra("pkg", pkg))

    private fun toast(t: String) = h.post { Toast.makeText(this, t, Toast.LENGTH_SHORT).show() }

    private var coverText: TextView? = null
    private fun showCover(top: Int, bottom: Int, text: String) {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, (bottom - top).coerceAtLeast(dp(120)),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP; y = top }
        cover?.let { existing -> coverText?.text = text; try { wm.updateViewLayout(existing, lp) } catch (_: Exception) { }; return }
        val tv = TextView(this).apply {
            this.text = text; setTextColor(Color.parseColor("#BFE6C6")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; letterSpacing = 0.05f
        }
        val v = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#27323A")); isClickable = true
            addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply { topMargin = dp(48) })
        }
        try { wm.addView(v, lp); cover = v; coverText = tv } catch (_: Exception) { }
    }

    private fun hideCover() {
        val v = cover ?: return
        try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Exception) { }
        cover = null; coverText = null
    }
}
