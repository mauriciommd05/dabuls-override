package app.dabul.custos

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * FULL MODE — runs inside the app.
 *
 * Chrome for Android exposes the Chrome DevTools Protocol on a local socket ("chrome_devtools_remote") while
 * USB debugging is on. Android only lets its own debugging service open that socket, so every connection goes
 * through Override's paired Wireless-debugging link (Adb.kt). We attach only to YouTube / Instagram / Facebook /
 * X / Spotify tabs and inject the same scripts the PC extension uses, in a private "isolated world" the website
 * can't see. Messages from those scripts come back through a CDP binding to the app's engine (Router).
 */
class ChromeLink(private val ctx: Context) {
    @Volatile private var payload = ""
    @Volatile private var running = false
    private val sessions = ConcurrentHashMap<String, Session>()
    @Volatile private var lastError = ""
    @Volatile private var lastScan = 0L
    // diagnostics (shown in the app and in the Detective report)
    @Volatile private var lastSockets: List<String> = emptyList()
    @Volatile private var pagesSeen = 0
    @Volatile private var socialSeen = 0
    @Volatile private var lastUrls: List<String> = emptyList()
    @Volatile private var lastTabError = ""
    @Volatile private var attachedOk = 0
    private val pool = java.util.concurrent.Executors.newCachedThreadPool()

    /** Runs a blocking step with a time limit, so a stuck connection can never freeze anything. */
    private fun <T> limited(ms: Long, f: () -> T): T = pool.submit(java.util.concurrent.Callable<T> { f() }).get(ms, java.util.concurrent.TimeUnit.MILLISECONDS)

    companion object {
        const val WORLD = "DABULOverride"
        const val MAX_TABS = 2
        const val BINDING = "__overrideSend"
        /** Only these sites are ever touched. Every other tab (banks, brokers, everything else) is never attached to. */
        val SOCIAL = Regex("^https?://([a-z0-9-]+\\.)*(youtube\\.com)(/|$)")
    }

    private fun onMessage(json: String): String = try { Router.handle(ctx, JSONObject(json), null).toString() } catch (_: Exception) { "null" }

    fun start(p: String) {
        payload = p
        if (running) { sessions.values.forEach { it.close() }; sessions.clear(); return }
        running = true
        thread(name = "override-scan", isDaemon = true) {
            while (running) {
                try { scan(); lastError = "" } catch (e: Exception) { lastError = e.toString(); android.util.Log.w("DABUL", "scan failed: $e") }
                lastScan = System.currentTimeMillis()
                Thread.sleep(1500)
            }
        }
    }

    fun stop() { running = false; sessions.values.forEach { it.close() }; sessions.clear() }

    /** Instant: never touches the network. */
    fun status(): String = JSONObject().put("running", running).put("tabs", sessions.size).put("attached", attachedOk)
        .put("sockets", JSONArray(lastSockets)).put("pages", pagesSeen).put("social", socialSeen)
        .put("urls", JSONArray(lastUrls)).put("error", lastError).put("tabError", lastTabError)
        .put("lastScan", lastScan).toString()

    /** Chrome's DevTools sockets, e.g. "chrome_devtools_remote" (Chrome) or "chrome_devtools_remote_1234" (other Chromium browsers). */
    private fun sockets(): List<String> = try {
        val st = Adb.get(ctx).openStream("shell:cat /proc/net/unix")
        val txt = st.openInputStream().readBytes().toString(Charsets.UTF_8)
        try { st.close() } catch (_: Exception) { }
        txt.lines().mapNotNull { l -> l.trim().split(Regex("\\s+")).lastOrNull()?.takeIf { it.startsWith("@chrome_devtools_remote") } }
            .map { it.removePrefix("@") }.distinct().ifEmpty { listOf("chrome_devtools_remote") }
    } catch (_: Exception) { listOf("chrome_devtools_remote") }

    private var listFails = 0
    private fun dumpThreads() {
        for ((t, st) in Thread.getAllStackTraces()) {
            val top = st.take(14).joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            if (top.contains("adb", true) || top.contains("ChromeLink") || top.contains("Ssl", true) || top.contains("Conscrypt", true))
                android.util.Log.w("DABUL", "THREAD ${t.name} ${t.state}: $top")
        }
    }
    private fun resetConnection() {
        android.util.Log.w("DABUL", "rebuilding the debugging connection")
        sessions.values.forEach { it.close() }; sessions.clear()
        try { limited(4000) { Adb.get(ctx).disconnect() } } catch (_: Exception) { }
        try { limited(10000) { Adb.get(ctx).connectTls(ctx, 8_000) } } catch (e: Exception) { android.util.Log.w("DABUL", "reconnect failed: $e") }
    }

    private fun scan() {
        if (payload.isEmpty()) return
        val alive = HashSet<String>()
        val socks = listOf("chrome_devtools_remote")   // Chrome's debugging socket always has this name
        lastSockets = socks
        var pages = 0; var social = 0; val urls = ArrayList<String>(); var failed = false
        for (sock in socks) {
            // one socket failing (e.g. another app's) must never stop Chrome from being reached
            val list = try {
                val raw = limited(5000) { httpGet(sock, "/json/list") }
                JSONArray(raw.substring(raw.indexOf('[').coerceAtLeast(0)))
            } catch (e: Exception) {
                android.util.Log.w("DABUL", "list $sock failed: $e"); lastError = "$sock: $e".take(120); failed = true
                // the adb library can wedge on new streams; after 2 misses in a row, rebuild the connection
                if (++listFails == 2) dumpThreads()
                continue
            }
            listFails = 0
            android.util.Log.i("DABUL", "socket $sock: ${list.length()} targets")
            for (i in 0 until list.length()) {
                val t = list.getJSONObject(i)
                if (t.optString("type") != "page") continue
                pages++
                val u = t.optString("url")
                urls.add(u.substringBefore("?").take(60))
                if (!SOCIAL.containsMatchIn(u)) continue   // not a social site: leave the tab completely alone
                social++
                // Chrome freezes background tabs: only the most recent YouTube tabs can answer, so attach to those only
                if (social > MAX_TABS) continue
                val key = "$sock/${t.getString("id")}"
                alive.add(key)
                if (!sessions.containsKey(key)) {
                    val s = Session(sock, t.getString("id"))
                    sessions[key] = s
                    android.util.Log.i("DABUL", "attaching to ${u.take(60)}")
                    thread(name = "override-tab", isDaemon = true) { try { s.run() } catch (e: Exception) { lastTabError = e.toString().take(120); android.util.Log.w("DABUL", "tab ${t.optString("id")}: $e") } finally { sessions.remove(key) } }
                }
            }
        }
        pagesSeen = pages; socialSeen = social; lastUrls = urls.take(8)
        // a slow answer from Chrome is not "all tabs closed": keep existing connections then
        if (!failed) sessions.keys.filter { it !in alive }.forEach { sessions.remove(it)?.close() }
    }

    // ---------- tiny HTTP + WebSocket client over a local socket ----------
    /** A raw byte pipe to Chrome's socket, opened by Android's debugging service on our behalf. */
    private class Pipe(val input: InputStream, val output: OutputStream, val closer: () -> Unit) { fun close() { try { closer() } catch (_: Exception) { } } }
    private fun connect(sock: String): Pipe {
        val st = Adb.get(ctx).openStream("localabstract:$sock")
        return Pipe(st.openInputStream(), st.openOutputStream()) { st.close() }
    }

    private fun httpGet(sock: String, path: String): String {
        val s = connect(sock)
        try {
            s.output.write("GET $path HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray()); s.output.flush()
            val raw = readHttp(s.input)
            val body = raw.substringAfter("\r\n\r\n")
            return if (raw.lowercase().contains("transfer-encoding: chunked")) dechunk(body) else body
        } finally { try { s.close() } catch (_: Exception) { } }
    }

    /** Reads one HTTP response (headers + body) without waiting for the stream to close. */
    private fun readHttp(inp: InputStream): String {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val c = inp.read(); if (c < 0) break; head.append(c.toChar()) }
        val h = head.toString()
        val len = Regex("(?i)content-length:\\s*(\\d+)").find(h)?.groupValues?.get(1)?.toIntOrNull()
        val body = if (len != null) { val b = ByteArray(len); var off = 0; while (off < len) { val r = inp.read(b, off, len - off); if (r < 0) break; off += r }; String(b, 0, off, Charsets.UTF_8) }
                   else inp.readBytes().toString(Charsets.UTF_8)
        return h + body
    }

    private fun dechunk(b: String): String {
        val out = StringBuilder(); var rest = b
        while (true) {
            val n = rest.substringBefore("\r\n").trim().toIntOrNull(16) ?: break
            if (n == 0) break
            rest = rest.substringAfter("\r\n")
            out.append(rest.substring(0, minOf(n, rest.length))); rest = rest.substring(minOf(n, rest.length)).removePrefix("\r\n")
        }
        return out.toString()
    }

    private inner class Session(val sock: String, val targetId: String) {
        private lateinit var s: Pipe
        private lateinit var input: InputStream
        private lateinit var output: OutputStream
        private val ids = AtomicInteger(1)
        private val pending = ConcurrentHashMap<Int, (JSONObject) -> Unit>()
        @Volatile private var open = true
        private var frames = 0

        fun close() { open = false; try { s.close() } catch (_: Exception) { } }

        fun run() {
            s = connect(sock); input = s.input; output = s.output
            var shook = false
            thread(isDaemon = true) { Thread.sleep(6000); if (!shook) { android.util.Log.w("DABUL", "tab $targetId: no answer (frozen tab)"); close() } }
            val key = Base64.encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) }, Base64.NO_WRAP)
            output.write(("GET /devtools/page/$targetId HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray()); output.flush()
            val head = readHeaders()
            shook = true
            if (!head.startsWith("HTTP/1.1 101")) throw IllegalStateException("handshake: ${head.take(60)}")
            attachedOk++
            android.util.Log.i("DABUL", "tab $targetId: connected, payload ${payload.length} chars")

            send("Page.enable")
            send("Runtime.addBinding", JSONObject().put("name", BINDING).put("executionContextName", WORLD))
            send("Page.addScriptToEvaluateOnNewDocument", JSONObject().put("source", payload).put("worldName", WORLD))
            // the page that's already open: create our world in its main frame and run the payload there
            send("Page.getFrameTree") { r ->
                val frameId = r.optJSONObject("result")?.optJSONObject("frameTree")?.optJSONObject("frame")?.optString("id") ?: return@send
                send("Page.createIsolatedWorld", JSONObject().put("frameId", frameId).put("worldName", WORLD)) { w ->
                    val ctx = w.optJSONObject("result")?.optInt("executionContextId") ?: return@send
                    send("Runtime.evaluate", JSONObject().put("expression", payload).put("contextId", ctx))
                }
            }
            while (open) {
                val msg = readFrame() ?: run { android.util.Log.w("DABUL", "tab $targetId: Chrome closed the connection"); null } ?: break
                val j = try { JSONObject(msg) } catch (_: Exception) { continue }
                if (j.has("error")) android.util.Log.w("DABUL", "tab $targetId: error ${j.optJSONObject("error")}")
                if (j.has("id")) { pending.remove(j.getInt("id"))?.invoke(j); continue }
                // tab left the social site (e.g. to your bank): detach at once
                if (j.optString("method") == "Page.frameNavigated") {
                    val f = j.optJSONObject("params")?.optJSONObject("frame")
                    if (f != null && !f.has("parentId") && !SOCIAL.containsMatchIn(f.optString("url"))) { android.util.Log.i("DABUL", "tab $targetId: left YouTube"); close(); break }
                }
                if (j.optString("method") == "Runtime.bindingCalled") {
                    val p = j.getJSONObject("params")
                    if (p.optString("name") != BINDING) continue
                    val ctx = p.getInt("executionContextId")
                    val req = JSONObject(p.getString("payload"))
                    thread(isDaemon = true) {
                        try {
                            val resp = onMessage(req.getJSONObject("msg").toString())
                            send("Runtime.evaluate", JSONObject().put("contextId", ctx)
                                .put("expression", "window.__overrideReply && window.__overrideReply(${req.getInt("id")}, $resp)"))
                        } catch (_: Throwable) { }
                    }
                }
            }
        }

        @Synchronized private fun writeFrame(text: String) {
            val data = text.toByteArray(Charsets.UTF_8)
            val mask = ByteArray(4).also { SecureRandom().nextBytes(it) }
            val buf = ByteArrayOutputStream()
            buf.write(0x81)
            when {
                data.size < 126 -> buf.write(0x80 or data.size)
                data.size < 65536 -> { buf.write(0x80 or 126); buf.write(data.size shr 8); buf.write(data.size and 0xff) }
                else -> { buf.write(0x80 or 127); for (i in 7 downTo 0) buf.write(((data.size.toLong() shr (8 * i)) and 0xff).toInt()) }
            }
            buf.write(mask)
            for (i in data.indices) buf.write(data[i].toInt() xor mask[i % 4].toInt())
            // small pieces: the debugging connection mangles very large single writes
            val all = buf.toByteArray(); var off = 0
            while (off < all.size) { val n = minOf(4000, all.size - off); output.write(all, off, n); output.flush(); off += n }
        }

        private fun send(method: String, params: JSONObject = JSONObject(), onReply: ((JSONObject) -> Unit)? = null) {
            val id = ids.getAndIncrement()
            if (onReply != null) pending[id] = onReply
            try { writeFrame(JSONObject().put("id", id).put("method", method).put("params", params).toString()) }
            catch (e: Exception) { android.util.Log.w("DABUL", "tab $targetId: send $method failed: $e"); close() }
        }

        private fun readHeaders(): String {
            val sb = StringBuilder()
            while (!sb.endsWith("\r\n\r\n")) { val c = readByte(); if (c < 0) break; sb.append(c.toChar()) }
            return sb.toString()
        }

        private val one = ByteArray(1)
        private fun readByte(): Int { val r = input.read(one, 0, 1); return if (r < 1) -1 else one[0].toInt() and 0xff }

        private fun readFully(n: Int): ByteArray {
            val b = ByteArray(n); var off = 0
            while (off < n) { val r = input.read(b, off, n - off); if (r < 0) throw java.io.EOFException(); off += r }
            return b
        }

        /** Returns the next text message (handles continuation frames, answers pings). */
        private fun readFrame(): String? {
            val msg = ByteArrayOutputStream()
            while (true) {
                // libadb's single-byte read() returns a SIGNED byte (0x81 -> -127), so read through an array instead
                val b0 = readByte(); if (b0 < 0) return null
                val b1 = readByte(); if (b1 < 0) return null
                var len = (b1 and 0x7f).toLong()
                if (len == 126L) { val e = readFully(2); len = ((e[0].toInt() and 0xff) shl 8 or (e[1].toInt() and 0xff)).toLong() }
                else if (len == 127L) { val e = readFully(8); len = 0; for (x in e) len = (len shl 8) or (x.toLong() and 0xff) }
                val masked = (b1 and 0x80) != 0
                val mask = if (masked) readFully(4) else null
                val data = readFully(len.toInt())
                if (mask != null) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                when (b0 and 0x0f) {
                    0x8 -> { val code = if (data.size >= 2) ((data[0].toInt() and 0xff) shl 8) or (data[1].toInt() and 0xff) else -1
                             android.util.Log.w("DABUL", "tab $targetId: close frame code=$code reason=${if (data.size > 2) String(data, 2, data.size - 2) else ""} after $frames frames"); return null }
                    0x9 -> { synchronized(this) { output.write(byteArrayOf(0x8A.toByte(), 0x80.toByte(), 0, 0, 0, 0)); output.flush() }; continue } // ping -> pong
                    0xA -> continue                                      // pong
                    else -> msg.write(data)
                }
                if ((b0 and 0x80) != 0) { frames++; val t = msg.toString("UTF-8"); if (frames <= 8) android.util.Log.d("DABUL", "tab $targetId: got ${t.take(90)}"); return t }
            }
        }
    }
}
