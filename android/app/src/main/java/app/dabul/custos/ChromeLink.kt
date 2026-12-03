package app.dabul.custos

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * FULL MODE — runs inside the app.
 *
 * Chrome for Android exposes the Chrome DevTools Protocol on a local socket ("chrome_devtools_remote") while
 * debugging is on. Every connection goes through Override's paired Wireless-debugging link (Adb.kt).
 *
 * Design (1.16): no long-lived connections. Every 0.7 s (and at once when YouTube comes on screen) we look at the
 * two most recent YouTube tabs, open a short connection, check whether our script is already in the page (a marker
 * on <html>), inject it into a private isolated world if not, and disconnect. Long-lived debugging connections
 * froze the adb link; short ones don't. Only youtube.com tabs are ever touched — never banks or anything else.
 */
class ChromeLink(private val ctx: Context) {
    @Volatile private var payload = ""
    @Volatile private var running = false
    @Volatile private var lastError = ""
    @Volatile private var lastScan = 0L
    @Volatile private var pagesSeen = 0
    @Volatile private var socialSeen = 0
    @Volatile private var injected = 0
    @Volatile private var lastInjectAt = 0L
    private val wake = Object()
    private var fails = 0
    private fun dumpThreads() {
        for ((t, st) in Thread.getAllStackTraces()) {
            val top = st.take(16).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            if (top.contains("adb", true) || top.contains("ChromeLink") || top.contains("ssl", true) || top.contains("conscrypt", true) || t.name.contains("pool"))
                android.util.Log.w("DABUL", "THREAD ${t.name} ${t.state}: $top")
        }
    }
    private val pool = java.util.concurrent.Executors.newCachedThreadPool()

    /** Runs a blocking step with a time limit, so a stuck connection can never freeze anything. */
    private fun <T> limited(ms: Long, f: () -> T): T = pool.submit(java.util.concurrent.Callable<T> { f() }).get(ms, java.util.concurrent.TimeUnit.MILLISECONDS)

    companion object {
        const val WORLD = "DABULOverride"
        const val MAX_TABS = 2
        const val SOCK = "chrome_devtools_remote"
        const val MARK = "data-dabul"
        /** Only YouTube is ever touched. Every other tab (banks, brokers, everything else) is never connected to. */
        val SOCIAL = Regex("^https?://([a-z0-9-]+\\.)*(youtube\\.com)(/|$)")
    }

    fun start(p: String) {
        payload = p
        if (running) { kick(); return }
        running = true
        thread(name = "override-scan", isDaemon = true) {
            while (running) {
                try { scan(); lastError = ""; fails = 0 } catch (e: Exception) { lastError = e.toString().take(120); android.util.Log.w("DABUL", "scan: $e"); if (++fails == 2) dumpThreads() }
                lastScan = System.currentTimeMillis()
                synchronized(wake) { try { wake.wait(700) } catch (_: InterruptedException) { } }
            }
        }
    }

    /** YouTube just came on screen: check right now instead of waiting. */
    fun kick() { synchronized(wake) { wake.notifyAll() } }

    fun stop() { running = false; kick() }

    /** Instant: never touches the network. */
    fun status(): String = JSONObject().put("running", running).put("pages", pagesSeen).put("social", socialSeen)
        .put("injected", injected).put("lastInject", lastInjectAt).put("error", lastError).put("lastScan", lastScan).toString()

    private fun scan() {
        if (payload.isEmpty()) return
        val raw = limited(4000) { httpGet("/json/list") }
        val list = JSONArray(raw.substring(raw.indexOf('[').coerceAtLeast(0)))
        var pages = 0; var social = 0
        for (i in 0 until list.length()) {
            val t = list.getJSONObject(i)
            if (t.optString("type") != "page") continue
            pages++
            if (!SOCIAL.containsMatchIn(t.optString("url"))) continue   // not YouTube: never touched
            social++
            if (social > MAX_TABS) continue   // background tabs are frozen by Chrome and can't answer
            val id = t.getString("id")
            try { limited(5000) { ensureIn(id) } } catch (e: Exception) { android.util.Log.w("DABUL", "tab $id: $e") }
        }
        pagesSeen = pages; socialSeen = social
    }

    /** One short visit to a tab: is our script there? If not, put it in. */
    private fun ensureIn(id: String) {
        val c = Cdp(id)
        try {
            val has = c.call("Runtime.evaluate", JSONObject().put("returnByValue", true)
                .put("expression", "(function(){var d=document.documentElement;if(!d)return true;if(document.visibilityState!=='visible')return true;return Date.now()-(+d.getAttribute('$MARK')||0)<5000;})()"))
                .optJSONObject("result")?.optJSONObject("result")?.optBoolean("value", false) ?: false
            if (has) return
            val frameId = c.call("Page.getFrameTree").optJSONObject("result")?.optJSONObject("frameTree")?.optJSONObject("frame")?.optString("id") ?: return
            val ctxId = c.call("Page.createIsolatedWorld", JSONObject().put("frameId", frameId).put("worldName", WORLD))
                .optJSONObject("result")?.optInt("executionContextId") ?: return
            val r = c.call("Runtime.evaluate", JSONObject().put("expression", payload).put("contextId", ctxId))
            injected++; lastInjectAt = System.currentTimeMillis()
            android.util.Log.i("DABUL", "tab $id: script in" + (r.optJSONObject("result")?.optJSONObject("exceptionDetails")?.let { " (error ${it.optString("text")})" } ?: ""))
        } finally { c.close() }
    }

    // ---------- tiny HTTP + WebSocket client over adb ----------
    private class Pipe(val input: InputStream, val output: OutputStream, val closer: () -> Unit) { fun close() { try { closer() } catch (_: Exception) { } } }
    private fun connect(): Pipe {
        val st = Adb.get(ctx).openStream("localabstract:$SOCK")
        return Pipe(st.openInputStream(), st.openOutputStream()) { st.close() }
    }

    /** libadb's single-byte read() returns a SIGNED byte (0x81 -> -127); always read through an array. */
    private fun readByte(inp: InputStream, one: ByteArray): Int { val r = inp.read(one, 0, 1); return if (r < 1) -1 else one[0].toInt() and 0xff }

    private fun httpGet(path: String): String {
        val s = connect()
        try {
            s.output.write("GET $path HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray()); s.output.flush()
            val one = ByteArray(1); val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) { val c = readByte(s.input, one); if (c < 0) break; head.append(c.toChar()) }
            val h = head.toString()
            val len = Regex("(?i)content-length:\\s*(\\d+)").find(h)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val b = ByteArray(len); var off = 0
            while (off < len) { val r = s.input.read(b, off, len - off); if (r < 0) break; off += r }
            return String(b, 0, off, Charsets.UTF_8)
        } finally { s.close() }
    }

    private inner class Cdp(val targetId: String) {
        private val s = connect()
        private val one = ByteArray(1)
        private var n = 0

        init {
            val key = Base64.encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) }, Base64.NO_WRAP)
            s.output.write(("GET /devtools/page/$targetId HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray()); s.output.flush()
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) { val c = readByte(s.input, one); if (c < 0) break; head.append(c.toChar()) }
            if (!head.startsWith("HTTP/1.1 101")) { s.close(); throw IllegalStateException("handshake: ${head.take(40)}") }
        }

        fun close() = s.close()

        /** Sends one command and returns its reply (events in between are skipped). */
        fun call(method: String, params: JSONObject = JSONObject()): JSONObject {
            val id = ++n
            writeFrame(JSONObject().put("id", id).put("method", method).put("params", params).toString())
            while (true) {
                val msg = readFrame() ?: throw java.io.EOFException("closed")
                val j = try { JSONObject(msg) } catch (_: Exception) { continue }
                if (j.optInt("id", -1) == id) return j
            }
        }

        private fun writeFrame(text: String) {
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
            // libadb sends one adb packet per write without waiting in between if a write is bigger than its
            // packet size, which makes adbd drop the stream; small writes each wait for the go-ahead.
            val all = buf.toByteArray(); var off = 0
            while (off < all.size) { val k = minOf(4000, all.size - off); s.output.write(all, off, k); s.output.flush(); off += k }
        }

        private fun readFully(k: Int): ByteArray {
            val b = ByteArray(k); var off = 0
            while (off < k) { val r = s.input.read(b, off, k - off); if (r < 0) throw java.io.EOFException(); off += r }
            return b
        }

        private fun readFrame(): String? {
            val msg = ByteArrayOutputStream()
            while (true) {
                val b0 = readByte(s.input, one); if (b0 < 0) return null
                val b1 = readByte(s.input, one); if (b1 < 0) return null
                var len = (b1 and 0x7f).toLong()
                if (len == 126L) { val e = readFully(2); len = ((e[0].toInt() and 0xff) shl 8 or (e[1].toInt() and 0xff)).toLong() }
                else if (len == 127L) { val e = readFully(8); len = 0; for (x in e) len = (len shl 8) or (x.toLong() and 0xff) }
                val mask = if ((b1 and 0x80) != 0) readFully(4) else null
                val data = readFully(len.toInt())
                if (mask != null) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                when (b0 and 0x0f) {
                    0x8 -> return null
                    0x9, 0xA -> continue
                    else -> msg.write(data)
                }
                if ((b0 and 0x80) != 0) return msg.toString("UTF-8")
            }
        }
    }
}
