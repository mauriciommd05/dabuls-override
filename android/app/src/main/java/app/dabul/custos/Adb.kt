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

    companion object {
        @Volatile private var inst: Adb? = null
        fun get(c: Context): Adb = inst ?: synchronized(this) {
            inst ?: Adb(c.applicationContext).also { inst = it }
        }
        init {
            // TLS for Wireless debugging (Android 11+)
            try { java.security.Security.insertProviderAt(org.conscrypt.Conscrypt.newProvider(), 1) } catch (_: Throwable) { }
        }
    }
}
