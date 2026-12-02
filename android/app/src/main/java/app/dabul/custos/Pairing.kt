package app.dabul.custos

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread

/**
 * One-time pairing with Wireless debugging, the same way Shizuku does it:
 * the app listens for the pairing screen, then a notification lets you type the 6-digit code without leaving Settings.
 */
object Pairing {
    private const val CH = "pair"
    private const val NOTE = 31
    @Volatile var port = 0
    private var listener: NsdManager.DiscoveryListener? = null

    fun start(c: Context) {
        val ctx = c.applicationContext
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Pairing", NotificationManager.IMPORTANCE_HIGH))
        note(ctx, "Waiting for the pairing screen…", "Developer options → Wireless debugging → Pair device with pairing code", false)
        val nsd = ctx.getSystemService(NsdManager::class.java)
        stop(ctx)
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onServiceFound(s: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo, e: Int) {}
                    override fun onServiceResolved(s: NsdServiceInfo) {
                        port = s.port
                        note(ctx, "Pairing screen found", "Tap Enter code and type the 6 digits shown in Settings", true)
                    }
                })
            }
        }
        listener = l
        try { nsd.discoverServices("_adb-tls-pairing._tcp", NsdManager.PROTOCOL_DNS_SD, l) } catch (_: Exception) { }
        Handler(Looper.getMainLooper()).postDelayed({ stop(ctx) }, 5 * 60_000L)
    }

    fun stop(c: Context) {
        val l = listener ?: return
        listener = null
        try { c.getSystemService(NsdManager::class.java).stopServiceDiscovery(l) } catch (_: Exception) { }
    }

    fun note(c: Context, title: String, text: String, withInput: Boolean) {
        val b = Notification.Builder(c, CH).setSmallIcon(android.R.drawable.ic_lock_lock).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setOnlyAlertOnce(false)
        if (withInput) {
            val input = RemoteInput.Builder("code").setLabel("6-digit code").build()
            val pi = PendingIntent.getBroadcast(c, 7, Intent(c, PairReceiver::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(Notification.Action.Builder(null, "Enter code", pi).addRemoteInput(input).build())
        }
        c.getSystemService(NotificationManager::class.java).notify(NOTE, b.build())
    }
}

class PairReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val code = RemoteInput.getResultsFromIntent(i)?.getCharSequence("code")?.toString()?.trim() ?: return
        val pending = goAsync()
        Pairing.note(c, "Pairing…", "One moment", false)
        thread {
            val ok = try { Adb.get(c).pair("127.0.0.1", Pairing.port, code) } catch (_: Throwable) { false }
            if (ok) {
                Engine.setFlag(c, "adbPaired", true); Engine.setFlag(c, "fullEnabled", true)
                Pairing.stop(c)
                Pairing.note(c, "Paired ✓", "DABUL's Override will now connect to Chrome. You can leave Settings.", false)
                FullMode.connectSoon(c)
            } else Pairing.note(c, "Pairing failed", "Check the code and try again (tap Pair again in the app).", true)
            pending.finish()
        }
    }
}
