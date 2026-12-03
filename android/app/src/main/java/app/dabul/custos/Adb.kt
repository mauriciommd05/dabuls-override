package app.dabul.custos

import android.content.Context
import android.os.Build
import android.util.Base64
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/**
 * Override's own connection to Android's debugging service (Wireless debugging).
 * Android lets that service open Chrome's DevTools channel; ordinary apps (and Shizuku's process) may not.
 * The key below is created once on the phone and is what you approve when pairing. It never leaves the phone.
 */
class Adb private constructor(private val ctx: Context) : AbsAdbConnectionManager() {
    private val key: PrivateKey
    private val cert: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        val k = Engine.getString(ctx, "adbKey")
        val c = Engine.getString(ctx, "adbCert")
        if (k.isNotEmpty() && c.isNotEmpty()) {
            key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(k, Base64.NO_WRAP)))
            cert = CertificateFactory.getInstance("X.509").generateCertificate(Base64.decode(c, Base64.NO_WRAP).inputStream())
        } else {
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val name = X500Name("CN=DABUL's Override")
            val now = System.currentTimeMillis()
            val holder = JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now), Date(now - 86_400_000L), Date(now + 30L * 365 * 86_400_000L), name, kp.public)
                .build(JcaContentSignerBuilder("SHA256withRSA").build(kp.private))
            key = kp.private
            cert = JcaX509CertificateConverter().getCertificate(holder)
            Engine.putString(ctx, "adbKey", Base64.encodeToString(key.encoded, Base64.NO_WRAP))
            Engine.putString(ctx, "adbCert", Base64.encodeToString(cert.encoded, Base64.NO_WRAP))
        }
    }

    override fun getPrivateKey(): PrivateKey = key
    override fun getCertificate(): Certificate = cert
    override fun getDeviceName(): String = "DABUL's Override"

    /**
     * Opens a channel, like openStream(), but without libadb's bug: it sends OPEN and only then starts waiting for
     * the OKAY, so a fast OKAY is missed and the caller waits forever — and because openStream() holds the manager's
     * lock, every later channel waits too. Here we hold the stream's lock from before sending until we wait, so the
     * OKAY can't slip past, we never take the manager's lock, and we give up after a few seconds.
     */
    fun open(destination: String, timeoutMs: Long = 4000): io.github.muntashirakon.adb.AdbStream {
        val conn = adbConnection ?: throw java.io.IOException("Not connected to ADB.")
        if (!conn.isConnected) throw java.io.IOException("Not connected to ADB.")
        val cc = io.github.muntashirakon.adb.AdbConnection::class.java
        val sc = io.github.muntashirakon.adb.AdbStream::class.java
        val fLast = cc.getDeclaredField("mLastLocalId").apply { isAccessible = true }
        val fStreams = cc.getDeclaredField("mOpenedStreams").apply { isAccessible = true }
        val fRemote = sc.getDeclaredField("mRemoteId").apply { isAccessible = true }
        val ctor = sc.getDeclaredConstructor(cc, Int::class.javaPrimitiveType).apply { isAccessible = true }
        val send = cc.getDeclaredMethod("sendPacket", ByteArray::class.java).apply { isAccessible = true }
        val gen = Class.forName("io.github.muntashirakon.adb.AdbProtocol")
            .getDeclaredMethod("generateOpen", Int::class.javaPrimitiveType, String::class.java).apply { isAccessible = true }
        val localId = synchronized(OPEN_LOCK) { val n = fLast.getInt(conn) + 1; fLast.setInt(conn, n); n }
        val stream = ctor.newInstance(conn, localId) as io.github.muntashirakon.adb.AdbStream
        @Suppress("UNCHECKED_CAST") val map = fStreams.get(conn) as MutableMap<Int, io.github.muntashirakon.adb.AdbStream>
        map[localId] = stream
        val packet = gen.invoke(null, localId, destination) as ByteArray
        val lock = stream as Object
        synchronized(lock) {
            try { send.invoke(conn, packet) } catch (e: java.lang.reflect.InvocationTargetException) { map.remove(localId); throw (e.targetException as? java.io.IOException ?: java.io.IOException(e.targetException)) }
            val end = System.currentTimeMillis() + timeoutMs
            while (fRemote.getInt(stream) == 0 && !stream.isClosed) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) break
                lock.wait(left)
            }
        }
        if (stream.isClosed || fRemote.getInt(stream) == 0) {
            map.remove(localId); try { stream.close() } catch (_: Exception) { }
            throw java.io.IOException("Channel to $destination not opened")
        }
        return stream
    }

    companion object {
        @Volatile private var inst: Adb? = null
        private val OPEN_LOCK = Any()
        fun get(c: Context): Adb = inst ?: synchronized(this) {
            inst ?: Adb(c.applicationContext).also { inst = it }
        }
        init {
            // TLS for Wireless debugging (Android 11+)
            try { java.security.Security.insertProviderAt(org.conscrypt.Conscrypt.newProvider(), 1) } catch (_: Throwable) { }
        }
    }
}
