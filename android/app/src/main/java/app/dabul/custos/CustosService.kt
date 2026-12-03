package app.dabul.custos

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityWindowInfo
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
        const val FB = "com.facebook.katana"
        const val HANDLED = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
            AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or AccessibilityEvent.TYPE_VIEW_CLICKED
        val DURATION = Regex("^\\d{1,2}:\\d{2}(:\\d{2})?$")
        val CLOSE_WORDS = listOf("Close", "Fechar", "Cerrar", "Fermer", "Schließen", "Chiudi")
        val SEARCH_WORDS = listOf("search", "pesquis", "buscar", "rechercher", "suchen", "cerca")
        val GENERIC_TEXT = setOf("follow", "following", "seguir", "seguindo", "siguiendo", "suivre", "abonné", "folgen", "original audio", "áudio original", "audio original", "more", "mais", "más", "plus", "mehr", "sponsored", "patrocinado")
        val IG_WEB_NAV = listOf("Home", "Página inicial", "Inicio", "Accueil", "Startseite", "Pagina iniziale")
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
    private var lastScrollLog = 0L
    private var lastProc = 0L
    private var trailing = false
    private var replaying = false

    override fun onServiceConnected() {
        Crash.install(this)
        FullMode.migrateOff(this)
        Engine.installedAt(this)
        FullMode.autoWireless(this)   // right after a restart: Wireless debugging back on (when on Wi-Fi)
        FullMode.ensure(this)
        h.postDelayed(tick, 15_000)
        h.postDelayed(watchdog, 600)
        if (!Engine.flag(this, "v19")) {   // after this update: Detective mode on for 24 h so a report has something in it
            Engine.setFlag(this, "v19", true); Engine.setFlag(this, "detective", true)
            Engine.putString(this, "detectiveUntil", (System.currentTimeMillis() + 24 * 3600_000L).toString())
        }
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
                val du = Engine.getString(this@CustosService, "detectiveUntil").toLongOrNull() ?: 0L
                if (du > 0 && System.currentTimeMillis() > du) { Engine.setFlag(this@CustosService, "detective", false); Engine.putString(this@CustosService, "detectiveUntil", "0") }
            } catch (_: Exception) { }
            h.postDelayed(this, 15_000)
        }
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return
        e0 = e
        if (e.eventType and HANDLED == 0) return
        curPkg = pkg   // Chrome needs us to listen to everything; we only act on these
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
                pkg == FB && !Engine.isPaused(this, "social") && s.getJSONObject("facebook").optBoolean("singleReel", true) ->
                    rootInActiveWindow?.let { swipeShield(pkg, it, "One reel at a time") }
                pkg in GUARDED && phone.optBoolean("guardSettings", true) -> guard(pkg)
            }
            if (!covering && System.currentTimeMillis() > holdCoverUntil && !pkg.contains("inputmethod") && pkg != "com.android.systemui") hideCover()
            if (Engine.flag(this, "detective") && (pkg == IG || pkg == X || pkg == FB || URL_BARS.containsKey(pkg))) detective(pkg, e)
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
            if (debounce() && breakerOk()) { performGlobalAction(GLOBAL_ACTION_BACK); Engine.bump(this, "events", "adult_block"); show("adult", pkg) }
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
        if (shieldPkg == pkg && site != "instagram" && site != "facebook") hideShield()
        if (site == null) { lastItem = null; return false }
        // Shorts and the subscriptions feed stay blocked in every mode
        if (site == "youtube") {
            val yr = Engine.settings(this).optJSONObject("youtube") ?: JSONObject()
            if (path.startsWith("/shorts") && yr.optBoolean("hideShorts", true)) { stop("Shorts are off", "yt_shorts"); return false }
            if (path.startsWith("/feed/subscriptions") && yr.optBoolean("blankFeeds", true)) { stop("The subscriptions feed is off", "yt_subs"); return false }
        }
        // Full mode: the extension's own scripts are running inside this page, so nothing to cover here
        if (FullMode.activeFor(site)) { hideCover(); return false }
        if (site != prevSite) { lastItem = null; enterSite(site, true) }
        if (site == "music") return false
        if (Engine.isPaused(this, if (site == "youtube") "youtube" else "social")) return false
        val rules = s.getJSONObject(site)
        val webTop = Rect().also { r -> TOOLBARS.asSequence().mapNotNull { root.findAccessibilityNodeInfosByViewId(it).firstOrNull() }.firstOrNull()?.getBoundsInScreen(r) }.bottom
        val screenH = maxOf(Rect().also { root.getBoundsInScreen(it) }.bottom, resources.displayMetrics.heightPixels)

        when (site) {
            "youtube" -> {
                if (path.startsWith("/shorts") && rules.optBoolean("hideShorts", true)) { stop("Shorts are off", "yt_shorts"); return false }
                if (path.startsWith("/feed/subscriptions") && rules.optBoolean("blankFeeds", true)) { stop("The subscriptions feed is off", "yt_subs"); return false }
                // the page's bottom edge (YouTube's own tab bar: Home, Subscriptions, You… sits just above it)
                var webBottom = screenH
                walk(root, 0) { n -> if ((n.className?.toString() ?: "").contains("WebView")) { val r = Rect(); n.getBoundsInScreen(r); if (r.height() > dp(200)) webBottom = r.bottom } }
                val tabBarTop = webBottom - dp(56)
                // has the page been scrolled down since it opened?
                val ev = e0
                if (path != ytPath) { ytPath = path; ytScrolled = false }
                if (ev != null && ev.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && ev.scrollY >= 0) ytScrolled = ev.scrollY > 30
                val ytEdit = findEdit(root)
                if (ytEdit?.isFocused == true && rules.optBoolean("hideRecs", true)) {
                    // YouTube's search box is open: everything under it is covered (suggested videos included).
                    // Type and press Enter (or the search key on the keyboard) as usual.
                    val w = resources.displayMetrics.widthPixels
                    val eb = Rect().also { ytEdit.getBoundsInScreen(it) }.bottom
                    var vt = Int.MAX_VALUE
                    walk(root, 0) { n ->
                        val t = (n.text ?: n.contentDescription)?.toString()?.trim() ?: return@walk
                        if (t.length <= 8 && DURATION.matches(t)) { val r = Rect(); n.getBoundsInScreen(r); if (r.top > eb) vt = minOf(vt, r.bottom - w * 9 / 16 - dp(12)) }
                    }
                    // your past searches / typing suggestions are a list right under the box: keep it visible
                    var listBottom = eb
                    walk(root, 0) { n ->
                        if ((n.className?.toString() ?: "").contains("ListView")) {
                            val r = Rect(); n.getBoundsInScreen(r)
                            if (r.top >= eb - dp(10) && r.top < eb + dp(80)) listBottom = maxOf(listBottom, r.bottom)
                        }
                    }
                    val top = if (vt != Int.MAX_VALUE) maxOf(vt, listBottom) else listBottom
                    showCover(top, imeTop() ?: screenH, "", true)
                    return true
                }
                val feed = path.isEmpty() || path == "/" || path.startsWith("/?") ||
                    (rules.optBoolean("blankFeeds", true) && Regex("^/(feed/(trending|explore|subscriptions)|gaming|podcasts)").containsMatchIn(path))
                if (feed && rules.optBoolean("blankHome", true)) {
                    showCover(webTop + dp(52), tabBarTop, "", true)   // YouTube's bottom tabs stay usable
                    return true
                }
                if (path.startsWith("/watch") && rules.optBoolean("hideRecs", true) &&
                    resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                    val w = resources.displayMetrics.widthPixels
                    // YouTube's top bar + the player, which stays pinned at the top of m.youtube.com
                    val playerBottom = webTop + dp(48) + w * 9 / 16
                    // the description or comments panel is open (it has a Close button): never cover it
                    val panelOpen = root.findAccessibilityNodeInfosByText("Add a comment").isNotEmpty() || root.findAccessibilityNodeInfosByText("Adicione um comentário").isNotEmpty() ||
                        CLOSE_WORDS.any { cw -> root.findAccessibilityNodeInfosByText(cw).any { n ->
                            (n.contentDescription?.toString() ?: n.text?.toString() ?: "").equals(cw, true) && Rect().also { n.getBoundsInScreen(it) }.top > playerBottom - dp(60) } }
                    if (panelOpen) return false
                    // title, channel, like/share buttons and the comments preview stay visible; recommendations start below them.
                    // Once you scroll down, everything under the player is covered so nothing slides up into view.
                    var top = if (ytScrolled) playerBottom + dp(2) else playerBottom + dp(300)
                    var exact = Int.MAX_VALUE
                    COMMENTS.asSequence().flatMap { root.findAccessibilityNodeInfosByText(it).asSequence() }
                        .firstOrNull { n -> val t = (n.text ?: n.contentDescription ?: "").toString(); COMMENTS.any { t.startsWith(it) } }
                        ?.let { c -> val r = Rect(); c.getBoundsInScreen(r); if (r.bottom > playerBottom) exact = minOf(exact, r.bottom + dp(10)) }
                    walk(root, 0) { n ->
                        val t = (n.text ?: n.contentDescription)?.toString()?.trim() ?: return@walk
                        if (t.length <= 8 && DURATION.matches(t)) {
                            val r = Rect(); n.getBoundsInScreen(r)
                            if (r.top > playerBottom + dp(60)) exact = minOf(exact, r.bottom - w * 9 / 16 - dp(12))
                        }
                    }
                    if (exact != Int.MAX_VALUE) top = maxOf(exact, playerBottom + dp(2))
                    if (top < screenH - dp(24)) { showCover(top, screenH, "", true); return true }
                }
            }
            "instagram" -> {
                if (Regex("^/reels/?$").containsMatchIn(path) && rules.optBoolean("blockReelsTab", true)) { stop("The Reels feed is off", "reels_tab_instagram"); return false }
                val id = Regex("(?:^|/)reels?/([A-Za-z0-9_-]{5,})").find(path)?.groupValues?.get(1)
                if (swipe(id, rules.optBoolean("singleReel", true), "One reel at a time", "swipe_instagram")) return false
                if (rules.optBoolean("singleReel", true)) {
                    // on a reel's page the layer goes up straight away, from the address alone
                    if (id != null) { webShield(pkg, webTop, screenH, "One reel at a time"); return false }
                }
                if (shieldPkg == pkg) hideShield()
                if (path.startsWith("/explore") && !path.startsWith("/explore/tags") && rules.optBoolean("blankExplore", true)) {
                    val edit = findEdit(root)
                    if (edit != null && typing(edit)) return false
                    val top = Rect().also { r -> edit?.getBoundsInScreen(r) }.bottom.takeIf { it > 0 } ?: (webTop + dp(60))
                    // leave Instagram's bottom bar (Home, profile…) usable
                    var navTop = screenH - dp(72)
                    IG_WEB_NAV.asSequence().flatMap { root.findAccessibilityNodeInfosByText(it).asSequence() }.forEach { n ->
                        val r = Rect(); n.getBoundsInScreen(r)
                        if (r.top > screenH - dp(140) && r.top < navTop) navTop = r.top - dp(4)
                    }
                    showCover(top + dp(6), navTop, "Explore is blank.\nUse the search bar.")
                    return true
                }
            }
            "facebook" -> {
                if ((Regex("^/(reels?/?$|reel/\\?|watch/?$|watch/\\?(?!v=))").containsMatchIn(path)) && rules.optBoolean("blockReelsTab", true)) { stop("The video feed is off", "reels_tab_facebook"); return false }
                val id = Regex("(?:^|/)reels?/(\\d{5,})").find(path)?.groupValues?.get(1)
                if (swipe(id, rules.optBoolean("singleReel", true), "One reel at a time", "swipe_facebook")) return false
                if (rules.optBoolean("singleReel", true)) {
                    if (id != null) { webShield(pkg, webTop, screenH, "One reel at a time"); return false }
                }
                if (shieldPkg == pkg) hideShield()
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
        if (!debounce() || !breakerOk()) return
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
    /** First VISIBLE node with one of these IDs (apps keep hidden copies of other tabs in memory). */
    private fun id(n: AccessibilityNodeInfo, pkg: String, ids: List<String>) = ids.asSequence().mapNotNull { i ->
        n.findAccessibilityNodeInfosByViewId("$pkg:id/$i").firstOrNull { it.isVisibleToUser && Rect().also { r -> it.getBoundsInScreen(r) }.let { r -> r.width() > 0 && r.height() > 0 && r.left < resources.displayMetrics.widthPixels && r.right > 0 } }
    }.firstOrNull()

    private var igExplore = false        // on the Search & Explore tab
    private var igReelsClick = 0L
    private var holdCoverUntil = 0L

    private fun instagram(e: AccessibilityEvent, s: JSONObject): Boolean {
        val rr = { k: String -> RemoteRules.list(this, "ig", k) }
        val sh = resources.displayMetrics.heightPixels
        val now = System.currentTimeMillis()
        // bottom tabs, recognised by ID or by their label (works across Instagram updates and languages)
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            val src = e.source
            val vid = src?.viewIdResourceName?.substringAfter(":id/") ?: ""
            val label = listOfNotNull(e.contentDescription, src?.contentDescription, e.text.joinToString(" ")).joinToString(" ").lowercase()
            val r = Rect(); src?.getBoundsInScreen(r)
            val inTabBar = r.top > sh * 0.8 || vid in rr("tabBarIds")
            val isReels = vid in rr("reelsTabIds") || (inTabBar && label.contains("reels"))
            val isSearch = vid in rr("searchTabIds") || (inTabBar && listOf("search", "explor", "pesquis", "busca", "recherch", "suche", "cerca").any { label.contains(it) })
            if (inTabBar || isReels || isSearch) igExplore = isSearch
            if (isSearch && s.optBoolean("blankExplore", true)) {
                showCover((sh * 0.13).toInt(), (sh * 0.9).toInt(), "Explore is blank.\nUse the search bar."); holdCoverUntil = now + 1200
                return true
            }
            if (isReels && s.optBoolean("blockReelsTab", true)) { igReelsClick = now; flash(1600); return false }
        }
        val root = rootInActiveWindow ?: return cover != null
        // an invisible patch over the Reels button: tapping it does nothing, so no reel ever loads
        if (s.optBoolean("blockReelsTab", true)) {
            val t = id(root, IG, rr("reelsTabIds"))
            if (t != null) { val r = Rect(); t.getBoundsInScreen(r); showTabGuard(r) } else hideTabGuard()
        } else hideTabGuard()
        // the Reels tab: a full-screen reel viewer right after tapping Reels (or with the Reels tab selected)
        if (s.optBoolean("blockReelsTab", true)) {
            val reelsTabSel = tabSelected(root, IG, rr("reelsTabIds"))
            if ((now - igReelsClick < 4000 || reelsTabSel) && findPager(root) != null) {
                igReelsClick = 0L; flash(900); block("The Reels feed is off", "reels_tab_instagram"); return false
            }
        }
        if (s.optBoolean("singleReel", true) && swipeShield(IG, root, "One reel at a time")) return false

        // Explore: blank under the search bar until you tap the search bar
        if (s.optBoolean("blankExplore", true)) {
            val edit = findEdit(root)
            val typing = edit != null && typing(edit)
            val bar = searchBar(root)
            val barBottom = bar?.let { Rect().also { r -> it.getBoundsInScreen(r) }.bottom } ?: 0
            // Explore = the search box at the top with a grid of tiles under it (works whatever Instagram names its screens)
            // which tab is really selected decides; the grid check is only a fallback if Instagram hides that
            val tabsKnown = id(root, IG, rr("tabBarIds")) != null
            val onExplore = if (tabsKnown) tabSelected(root, IG, rr("searchTabIds")) else exploreGrid(root, barBottom)
            if (!typing && bar != null && onExplore) {
                val top = barBottom + dp(6)
                val bottom = Rect().also { r -> id(root, IG, rr("tabBarIds"))?.getBoundsInScreen(r) }.top.takeIf { it > top } ?: tabBarTop(root)
                showCover(top, bottom, "Explore is blank.\nUse the search bar.")
                return true
            }
        }
        return now < holdCoverUntil
    }

    /** The search box at the top of Explore (by ID, or by its "Search" text near the top of the screen). */
    private fun searchBar(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        id(root, IG, RemoteRules.list(this, "ig", "searchEditIds"))?.let { return it }
        val sh = resources.displayMetrics.heightPixels
        var found: AccessibilityNodeInfo? = null
        walk(root, 0) { n ->
            if (found != null) return@walk
            val t = (n.text ?: n.hintText ?: n.contentDescription ?: "").toString().lowercase()
            if (t.isNotEmpty() && SEARCH_WORDS.any { t.startsWith(it) }) {
                val r = Rect(); n.getBoundsInScreen(r)
                if (r.top < sh * 0.25 && r.width() > resources.displayMetrics.widthPixels * 0.4) found = n
            }
        }
        return found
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
        val root = rootInActiveWindow ?: return
        swipeShield(X, root, "One video at a time")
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
        if (!debounce() || !breakerOk()) return
        flash()
        performGlobalAction(GLOBAL_ACTION_BACK)
        toast(msg); Engine.bump(this, "events", event)
    }

    private fun flash(ms: Long = 700) {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val v = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#27323A")) }
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.OPAQUE)
        try { wm.addView(v, lp); flashes.add(v to System.currentTimeMillis()); h.postDelayed({ try { wm.removeView(v) } catch (_: Exception) { } }, ms) } catch (_: Exception) { }
    }

    // ---------- one item at a time in full-screen viewers (Instagram reels, X videos, Facebook reels) ----------
    /*
     * No screen names needed. A "viewer" is a scrolling list that fills (almost) the whole screen and shows ONE item
     * per screen; feeds show several smaller items, and sideways lists (stories, albums) are never touched.
     * When a viewer appears, Override takes a snapshot of the item on screen — its position in the list and its
     * text (name, caption). That item, e.g. the reel a friend sent, plays normally. As soon as the item on screen
     * no longer matches the snapshot (your swipe or the app's auto-advance), the screen is covered and scrolled
     * straight back to your item. Repeated attempts close the viewer.
     */
    private class Pager(val node: AccessibilityNodeInfo, val page: AccessibilityNodeInfo, val rect: Rect)
    private var pagerSeen = false


    private fun findPager(root: AccessibilityNodeInfo): Pager? {
        val sw = resources.displayMetrics.widthPixels; val sh = resources.displayMetrics.heightPixels
        var best: Pager? = null
        walk(root, 0) { n ->
            if (best != null || !n.isScrollable || (n.className?.toString() ?: "").contains("WebView")) return@walk
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.width() < sw * 0.9 || r.height() < sh * 0.85) return@walk
            val kids = (0 until minOf(n.childCount, 8)).mapNotNull { n.getChild(it) }
            val rects = kids.map { c -> Rect().also { c.getBoundsInScreen(it) } }
            // sideways list? (stories, photo albums)
            val ci = n.collectionInfo
            if (ci != null && ci.columnCount > 1 && ci.rowCount <= 1) return@walk
            if (rects.any { a -> rects.any { b -> kotlin.math.abs(a.left - b.left) > r.width() / 4 } }) return@walk
            var page: AccessibilityNodeInfo? = null; var vis = 0
            for (i in kids.indices) {
                val cr = rects[i]
                if (cr.height() < r.height() * 0.95 || cr.width() < r.width() * 0.9) continue
                val v = maxOf(0, minOf(cr.bottom, r.bottom) - maxOf(cr.top, r.top))
                if (v > vis) { vis = v; page = kids[i] }
            }
            if (page != null && vis > r.height() * 0.5) best = Pager(n, page, r)
        }
        return best
    }

    /** The words on an item (name, caption…): numbers and stock labels left out, so likes or view counts don't matter. */
    private fun signature(page: AccessibilityNodeInfo): Set<String> {
        val out = LinkedHashSet<String>()
        walk(page, 0) { n ->
            if (out.size >= 16) return@walk
            val t = n.text?.toString()?.trim() ?: return@walk
            if (t.length < 3 || t.length > 120 || t.any { it.isDigit() }) return@walk
            if (t.lowercase() in GENERIC_TEXT) return@walk
            out.add(t.take(60))
        }
        return out
    }

    private fun sameItem(a: Set<String>, b: Set<String>): Boolean {
        if (a.size < 2 || b.size < 2) return true
        val common = a.count { it in b }
        return common * 2 >= minOf(a.size, b.size)
    }

    // ---------- the swipe shield ----------
    /*
     * While a full-screen viewer is open, an invisible layer lies over the middle of the video. Swiping up or down
     * on it does nothing, so the next video is never loaded or seen. Taps (and holds) are passed straight through
     * to the app, so you can pause, unmute or double-tap like as usual. The top (back button), the right side
     * (like, comment, share) and the bottom (caption, seek bar, reply box) stay uncovered. Watching the video you
     * opened is never interrupted. The layer disappears the moment the viewer closes, the comments are opened, the
     * keyboard is used, or the phone is locked.
     */
    private var shield: View? = null
    private var shieldLp: WindowManager.LayoutParams? = null
    private var shieldRect = Rect()
    private var shieldPkg = ""
    private var lastShieldToast = 0L

    /** Returns true while a full-screen viewer is on screen. */
    private var e0: AccessibilityEvent? = null
    private var shieldBaseY = -1
    private var shieldSince = 0L
    private fun swipeShield(pkg: String, root: AccessibilityNodeInfo, msg: String): Boolean {
        val p = findPager(root)
        pagerSeen = p != null
        if (p == null) { if (shieldPkg == pkg) hideShield(); return false }
        val edit = findEdit(root)
        if (edit?.isFocused == true || sheetOpen(root, p)) { hideShield(); return true }
        val r = p.rect
        val sh = resources.displayMetrics.heightPixels
        val area = Rect(r.left, maxOf(r.top, dp(40)), r.right, minOf(r.bottom, sh - dp(56)))
        showShield(pkg, area, msg)
        // the app moving to another video by itself (auto-advance): leave the viewer
        val ev = e0
        if (ev != null && ev.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && ev.scrollY >= 0) {
            val now = System.currentTimeMillis()
            if (shieldBaseY < 0 || now - shieldSince < 1500) shieldBaseY = ev.scrollY
            else if (kotlin.math.abs(ev.scrollY - shieldBaseY) > r.height() / 2 && debounce() && breakerOk()) {
                flash(800); performGlobalAction(GLOBAL_ACTION_BACK); toast(msg); shieldBaseY = -1
            }
        }
        return true
    }

    /** Comments (or another panel) opened over the viewer: a second large scrolling list. */
    private fun sheetOpen(root: AccessibilityNodeInfo, p: Pager): Boolean {
        val sw = resources.displayMetrics.widthPixels; val sh = resources.displayMetrics.heightPixels
        var found = false
        walk(root, 0) { n ->
            if (found || !n.isScrollable || n == p.node || inside(n, p.node)) return@walk
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.width() > sw * 0.8 && r.height() > sh * 0.3 && r.top > p.rect.top + sh * 0.1 && r.height() < p.rect.height() * 0.9) found = true
        }
        return found
    }

    private fun showShield(pkg: String, area: Rect, msg: String) {
        if (shield != null && area == shieldRect && pkg == shieldPkg) return
        hideShield()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(area.width(), area.height(), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = area.left; y = area.top }
        val v = View(this)
        var x0 = 0f; var y0 = 0f; var t0 = 0L; var moved = false
        val pts = ArrayList<Pair<Float, Float>>()
        val slop = dp(14)
        v.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = ev.rawX; y0 = ev.rawY; t0 = ev.eventTime; moved = false; pts.clear(); pts.add(ev.rawX to ev.rawY) }
                MotionEvent.ACTION_MOVE -> { pts.add(ev.rawX to ev.rawY); if (kotlin.math.abs(ev.rawX - x0) > slop || kotlin.math.abs(ev.rawY - y0) > slop) moved = true }
                MotionEvent.ACTION_UP -> {
                    pts.add(ev.rawX to ev.rawY)
                    if (!moved) passTap(ev.rawX, ev.rawY, (ev.eventTime - t0).coerceIn(40L, 1500L))
                    else if (kotlin.math.abs(ev.rawX - x0) > kotlin.math.abs(ev.rawY - y0) * 1.5f) passDrag(ArrayList(pts), (ev.eventTime - t0).coerceIn(80L, 3000L))
                    else if (kotlin.math.abs(ev.rawY - y0) > kotlin.math.abs(ev.rawX - x0)) {
                        val now = System.currentTimeMillis()
                        if (now - lastShieldToast > 4000) { lastShieldToast = now; toast(msg); Engine.bump(this, "events", "swipe_stopped") }
                    }
                }
            }
            true
        }
        try { wm.addView(v, lp); shield = v; shieldLp = lp; shieldRect = Rect(area); shieldPkg = pkg; shieldSince = System.currentTimeMillis(); shieldBaseY = -1 } catch (_: Exception) { }
    }

    /** Hands a tap (or hold) to the app underneath: the layer steps aside for a moment and the tap is replayed. */
    private fun passTap(x: Float, y: Float, ms: Long) {
        val v = shield ?: return; val lp = shieldLp ?: return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }
        val restore = Runnable {
            val sv = shield; val slp = shieldLp
            if (sv != null && slp != null) { slp.flags = slp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv(); try { wm.updateViewLayout(sv, slp) } catch (_: Exception) { } }
        }
        h.postDelayed({
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, ms)).build()
            val ok = try {
                dispatchGesture(g, object : GestureResultCallback() {
                    override fun onCompleted(d: GestureDescription?) { h.postDelayed(restore, 60) }
                    override fun onCancelled(d: GestureDescription?) { h.postDelayed(restore, 60) }
                }, null)
            } catch (_: Exception) { false }
            if (!ok) h.post(restore)
        }, 30)
        h.postDelayed(restore, ms + 1500)   // never stays see-through or stuck
    }

    /** Hands a sideways drag (seek bar, carousel) to the app underneath, replayed along the same path. */
    private fun passDrag(pts: List<Pair<Float, Float>>, ms: Long) {
        val v = shield ?: return; val lp = shieldLp ?: return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(v, lp) } catch (_: Exception) { }
        val restore = Runnable {
            val sv = shield; val slp = shieldLp
            if (sv != null && slp != null) { slp.flags = slp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv(); try { wm.updateViewLayout(sv, slp) } catch (_: Exception) { } }
        }
        val path = Path().apply { moveTo(pts[0].first, pts[0].second); for (p in pts.drop(1)) lineTo(p.first, p.second) }
        h.postDelayed({
            val ok = try {
                dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), object : GestureResultCallback() {
                    override fun onCompleted(d: GestureDescription?) { h.postDelayed(restore, 60) }
                    override fun onCancelled(d: GestureDescription?) { h.postDelayed(restore, 60) }
                }, null)
            } catch (_: Exception) { false }
            if (!ok) h.post(restore)
        }, 30)
        h.postDelayed(restore, ms + 1500)
    }

    private var tabGuard: View? = null
    private var tabGuardRect = Rect()
    private fun showTabGuard(r: Rect) {
        if (r.width() <= 0 || r.height() <= 0) { hideTabGuard(); return }
        if (tabGuard != null && r == tabGuardRect) return
        hideTabGuard()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(r.width(), r.height(), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = r.left; y = r.top }
        val v = View(this)
        v.setOnTouchListener { _, ev -> if (ev.actionMasked == MotionEvent.ACTION_UP) { toast("The Reels feed is off"); Engine.bump(this, "events", "reels_tab_instagram") }; true }
        try { wm.addView(v, lp); tabGuard = v; tabGuardRect = Rect(r) } catch (_: Exception) { }
    }
    private fun hideTabGuard() {
        val v = tabGuard ?: return
        try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Exception) { }
        tabGuard = null
    }

    private fun hideShield() {
        val v = shield ?: return
        try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Exception) { }
        shield = null; shieldLp = null; shieldPkg = ""
    }

    private fun inside(n: AccessibilityNodeInfo, ancestor: AccessibilityNodeInfo): Boolean {
        var c = n.parent; var i = 0
        while (c != null && i < 25) { if (c == ancestor) return true; c = c.parent; i++ }
        return false
    }

    /** Top edge of the keyboard, if it's open (Override's covers must never sit over the keyboard). */
    private fun imeTop(): Int? = try {
        windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let { w -> Rect().also { w.getBoundsInScreen(it) }.top }
    } catch (_: Exception) { null }

    /** Really typing: the box has text, or it's focused with the keyboard open. */
    private fun typing(edit: AccessibilityNodeInfo) = !edit.text.isNullOrEmpty() && edit.text.toString() != edit.hintText?.toString() || (edit.isFocused && imeTop() != null)

    /** Reel page in a browser: the layer over the middle of the page, from the address alone. */
    private fun webShield(pkg: String, webTop: Int, screenH: Int, msg: String) {
        val sw = resources.displayMetrics.widthPixels
        val hgt = screenH - webTop
        showShield(pkg, Rect(0, webTop + (hgt * 0.14).toInt(), (sw * 0.78).toInt(), screenH - (hgt * 0.24).toInt()), msg)
    }

    /** A tab (by ID) counts as selected when it, or its icon inside it, is selected. */
    private fun tabSelected(root: AccessibilityNodeInfo, pkg: String, ids: List<String>): Boolean {
        val t = id(root, pkg, ids) ?: return false
        if (t.isSelected) return true
        for (i in 0 until t.childCount) if (t.getChild(i)?.isSelected == true) return true
        return false
    }

    /** The selected bottom tab's label ("reels", "search and explore"…), if the app exposes it. */
    private fun selectedTab(root: AccessibilityNodeInfo): String {
        val sh = resources.displayMetrics.heightPixels
        var out = ""
        walk(root, 0) { n ->
            if (out.isNotEmpty() || !n.isSelected) return@walk
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.top > sh * 0.85) out = (n.contentDescription ?: n.text ?: "").toString().lowercase()
        }
        return out
    }

    /** Explore's grid: at least 6 tiles about a third of the screen wide under the search box. */
    private fun exploreGrid(root: AccessibilityNodeInfo, below: Int): Boolean {
        val sw = resources.displayMetrics.widthPixels
        val tiles = HashSet<String>()
        walk(root, 0) { x ->
            if (tiles.size >= 6) return@walk
            val r = Rect(); x.getBoundsInScreen(r)
            if (r.top >= below - dp(4) && r.width() in (sw * 0.27).toInt()..(sw * 0.37).toInt() && r.height() > sw * 0.25) tiles.add(r.toShortString())
        }
        return tiles.size >= 6
    }

    private fun tabBarTop(root: AccessibilityNodeInfo): Int {
        val sw = resources.displayMetrics.widthPixels; val sh = resources.displayMetrics.heightPixels
        var top = (sh * 0.9).toInt()
        walk(root, 0) { n ->
            if (!n.isClickable) return@walk
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.top > sh * 0.85 && r.width() < sw * 0.3 && r.top < top) top = r.top
        }
        return top
    }

    // ---------- safety: nothing of Override's may ever stay on screen by mistake ----------
    private val flashes = ArrayList<Pair<View, Long>>()
    private var lastShieldCheck = 0L
    private var coverPkg = ""
    private var curPkg = ""
    private val watchdog = object : Runnable {
        override fun run() {
            try {
                val km = getSystemService(KeyguardManager::class.java)
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                val now = System.currentTimeMillis()
                val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val stale = flashes.filter { it.first.isAttachedToWindow && (now - it.second > 2500 || km.isKeyguardLocked) }
                stale.forEach { try { wm.removeView(it.first) } catch (_: Exception) { } }
                flashes.removeAll { !it.first.isAttachedToWindow || it in stale }
                if (km.isKeyguardLocked || !pm.isInteractive) { hideCover(); hideShield(); hideTabGuard() }
                else {
                    val root = rootInActiveWindow
                    val top = root?.packageName?.toString() ?: ""
                    val other = top.isNotEmpty() && top != packageName && top != "com.android.systemui" && !top.contains("inputmethod")
                    if (cover != null && other && top != coverPkg && now > holdCoverUntil) hideCover()
                    if (shield != null && other && top != shieldPkg) hideShield()
                    if (tabGuard != null && other && top != IG) hideTabGuard()
                    if (shield != null && top == shieldPkg && !URL_BARS.containsKey(top) && root != null && now - lastShieldCheck > 1200) { lastShieldCheck = now; if (findPager(root) == null) hideShield() }
                }
            } catch (_: Exception) { }
            h.postDelayed(this, 600)
        }
    }

    /** Never press Back in a loop: at most 3 blocks in 10 seconds. */
    private val blockTimes = ArrayDeque<Long>()
    private fun breakerOk(): Boolean {
        val now = System.currentTimeMillis()
        while (blockTimes.isNotEmpty() && now - blockTimes.first() > 10_000) blockTimes.removeFirst()
        if (blockTimes.size >= 3) return false
        blockTimes.addLast(now); return true
    }

    /** Instagram in Chrome: the reels page scrolling by most of a screen = moving to the next reel. */
    private var webReelId = ""
    private var webReelY = -1
    private fun webReelScroll(e: AccessibilityEvent, id: String, webH: Int): Boolean {
        if (id != webReelId) { webReelId = id; webReelY = -1 }
        if (e.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED || e.scrollY < 0) return false
        if (webReelY < 0) { webReelY = e.scrollY; return false }
        val d = e.scrollY - webReelY
        if (kotlin.math.abs(d) < webH * 0.45 || !debounce()) return false
        flash(900)
        val ok = e.source?.performAction(if (d > 0) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true
        if (!ok) performGlobalAction(GLOBAL_ACTION_BACK) else webReelY = -1
        toast("One reel at a time"); Engine.bump(this, "events", "swipe_instagram")
        return true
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

    /*
     * Reading the screen costs a call into the other app for every item, so it is done ONCE per screen state
     * (reused for 150 ms by every check) and skips anything not visible: hidden pages, off-screen tabs.
     * Before this, busy screens like Instagram's Explore were read many times per second and the app fell behind.
     */
    private var snapRoot: AccessibilityNodeInfo? = null
    private var snapAt = 0L
    private var snapList: List<AccessibilityNodeInfo> = emptyList()

    private fun snapshot(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val now = android.os.SystemClock.uptimeMillis()
        if (root == snapRoot && now - snapAt < 150) return snapList
        val out = ArrayList<AccessibilityNodeInfo>(256)
        val sw = resources.displayMetrics.widthPixels; val sh = resources.displayMetrics.heightPixels
        fun collect(n: AccessibilityNodeInfo, d: Int) {
            if (d > 30 || out.size > 2500) return
            if (d > 0) {
                if (!n.isVisibleToUser) return
                val r = Rect(); n.getBoundsInScreen(r)
                if (r.right <= 0 || r.bottom <= 0 || r.left >= sw || r.top >= sh || r.width() <= 0 || r.height() <= 0) return
            }
            out.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, d + 1) }
        }
        collect(root, 0)
        snapRoot = root; snapAt = now; snapList = out
        return out
    }

    private fun walk(n: AccessibilityNodeInfo?, depth: Int, f: (AccessibilityNodeInfo) -> Unit) {
        if (n == null) return
        for (x in snapshot(n)) f(x)
    }

    // ---------- detective mode: screen IDs and the address bar only ----------
    // ---------- full screen-layout recorder (for tuning over USB): files in Android/data/app.dabul.custos/files/dumps ----------
    private var lastDump = 0L
    private fun dumpScreen(pkg: String, e: AccessibilityEvent) {
        val now = System.currentTimeMillis()
        val dir = getExternalFilesDir("dumps") ?: return
        val ts = java.text.SimpleDateFormat("HHmmss.SSS").format(now)
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED || e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED || e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val src = e.source; val r = Rect(); src?.getBoundsInScreen(r)
            java.io.File(dir, "events.txt").appendText("$ts $pkg type=${e.eventType} cls=${e.className} src=${src?.viewIdResourceName} srcCls=${src?.className} b=${r.toShortString()} from=${e.fromIndex} to=${e.toIndex} n=${e.itemCount} sx=${e.scrollX} sy=${e.scrollY} dy=${e.scrollDeltaY} desc=${e.contentDescription?.toString()?.take(40)} text=${e.text.joinToString("|").take(60)} shield=${shield != null} viewer=$pagerSeen\n")
        }
        if (now - lastDump < 3000) return
        lastDump = now
        val root = rootInActiveWindow ?: return
        val sb = StringBuilder("# $ts pkg=$pkg event=${e.eventType} cls=${e.className} screen=${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels}\n")
        try { windows.forEach { w -> val r = Rect(); w.getBoundsInScreen(r); sb.append("# window type=${w.type} layer=${w.layer} active=${w.isActive} b=${r.toShortString()} title=${w.title}\n") } } catch (_: Exception) { }
        fun node(n: AccessibilityNodeInfo, d: Int) {
            if (d > 45) return
            val r = Rect(); n.getBoundsInScreen(r)
            if (d > 0 && (!n.isVisibleToUser || r.width() <= 0 || r.height() <= 0)) return
            val f = buildString {
                if (n.isScrollable) append("S"); if (n.isClickable) append("C"); if (n.isLongClickable) append("L")
                if (n.isSelected) append("*"); if (n.isFocused) append("F"); if (n.isEditable) append("E"); if (!n.isVisibleToUser) append("h")
            }
            val ci = n.collectionInfo?.let { " coll=${it.rowCount}x${it.columnCount}" } ?: ""
            val cii = n.collectionItemInfo?.let { " item=${it.rowIndex},${it.columnIndex}" } ?: ""
            val acts = n.actionList.filter { it.id in setOf(android.R.id.accessibilityActionScrollDown, android.R.id.accessibilityActionScrollUp, android.R.id.accessibilityActionScrollLeft, android.R.id.accessibilityActionScrollRight, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) || (Build.VERSION.SDK_INT >= 29 && it.id in setOf(android.R.id.accessibilityActionPageDown, android.R.id.accessibilityActionPageUp)) }.joinToString(",") { it.id.toString() }
            sb.append(" ".repeat(d)).append(n.className?.toString()?.substringAfterLast('.')).append(" [").append(f).append("] ")
                .append(n.viewIdResourceName?.substringAfter(":id/") ?: "").append(" ").append(r.toShortString())
                .append(ci).append(cii).append(if (acts.isNotEmpty()) " acts=$acts" else "")
                .append(n.text?.let { " t=\"" + it.toString().replace("\n", " ").take(40) + "\"" } ?: "")
                .append(n.contentDescription?.let { " d=\"" + it.toString().replace("\n", " ").take(40) + "\"" } ?: "")
                .append(n.hintText?.let { " hint=\"" + it.toString().take(30) + "\"" } ?: "")
                .append(" kids=").append(n.childCount).append("\n")
            for (i in 0 until n.childCount) n.getChild(i)?.let { node(it, d + 1) }
        }
        node(root, 0)
        try {
            java.io.File(dir, "${ts}_${pkg.substringAfterLast('.')}.txt").writeText(sb.toString())
            val files = dir.listFiles { f -> f.name.endsWith(".txt") && f.name != "events.txt" }?.sortedBy { it.name } ?: emptyList()
            if (files.size > 300) files.take(files.size - 300).forEach { it.delete() }
        } catch (_: Exception) { }
    }

    private fun detective(pkg: String, e: AccessibilityEvent) {
        try { dumpScreen(pkg, e) } catch (_: Throwable) { }
        val now = System.currentTimeMillis()
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            if (now - lastScrollLog < 300) return
            lastScrollLog = now
            val src = e.source; val r = Rect(); src?.getBoundsInScreen(r)
            val kids = src?.let { n -> (0 until minOf(n.childCount, 4)).mapNotNull { n.getChild(it) }.joinToString(";") { c -> Rect().also { c.getBoundsInScreen(it) }.toShortString() } } ?: ""
            val line = "${java.text.SimpleDateFormat("HH:mm:ss").format(now)} $pkg SCROLL src=${src?.viewIdResourceName} cls=${e.className} from=${e.fromIndex} to=${e.toIndex} n=${e.itemCount} y=${e.scrollY} dy=${e.scrollDeltaY} b=${r.toShortString()} kids=$kids seen=$pagerSeen"
            Engine.putString(this, "detective", (Engine.getString(this, "detective").lines().takeLast(60) + line).joinToString("\n"))
            return
        }
        if (now - lastDetective < 2000) return
        lastDetective = now
        val root = rootInActiveWindow ?: return
        val ids = sortedSetOf<String>()
        var nodes = 0; var texts = 0; var durs = 0; var comm = false; var pagers = 0
        walk(root, 0) { n ->
            nodes++
            n.viewIdResourceName?.let { ids.add(it.substringAfter(":id/") + if (n.isSelected) "*" else "") }
            val t = (n.text ?: n.contentDescription)?.toString()?.trim()
            if (!t.isNullOrEmpty()) { texts++; if (t.length <= 8 && DURATION.matches(t)) durs++; if (COMMENTS.any { t.startsWith(it) }) comm = true }
        }
        pagers = if (findPager(root) != null) 1 else 0
        val sel = selectedTab(root)
        val url = URL_BARS[pkg]?.let { root.findAccessibilityNodeInfosByViewId(it).firstOrNull()?.text?.toString() } ?: ""
        val line = "${java.text.SimpleDateFormat("HH:mm:ss").format(now)} $pkg ev=${e.eventType} cls=${e.className} url=$url nodes=$nodes texts=$texts lengths=$durs comments=$comm viewer=$pagers tab=$sel shield=${shield != null} ids=${ids.take(60).joinToString(",")}"
        val prev = Engine.getString(this, "detective").lines().takeLast(60)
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
    /** YouTube's own page colour (follows the phone's dark/light theme), so a cover looks like empty page, not a box. */
    private fun pageColor(): Int =
        if ((resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)
            Color.parseColor("#0F0F0F") else Color.WHITE
    private var coverBlend = false
    private var ytPath = ""
    private var ytScrolled = false

    private fun showCover(top: Int, bottom: Int, text: String, blend: Boolean = false) {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, (bottom - top).coerceAtLeast(dp(120)),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP; y = top }
        coverPkg = curPkg
        if (cover != null && blend != coverBlend) hideCover()
        cover?.let { existing -> coverText?.text = if (blend) "" else text; try { wm.updateViewLayout(existing, lp) } catch (_: Exception) { }; return }
        val tv = TextView(this).apply {
            this.text = text; setTextColor(Color.parseColor("#BFE6C6")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; letterSpacing = 0.05f
        }
        if (blend) tv.text = ""
        val v = FrameLayout(this).apply {
            setBackgroundColor(if (blend) pageColor() else Color.parseColor("#27323A")); isClickable = true
            addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply { topMargin = dp(48) })
        }
        try { wm.addView(v, lp); cover = v; coverText = tv; coverPkg = curPkg; coverBlend = blend } catch (_: Exception) { }
    }

    private fun hideCover() {
        val v = cover ?: return
        try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Exception) { }
        cover = null; coverText = null
    }
}
