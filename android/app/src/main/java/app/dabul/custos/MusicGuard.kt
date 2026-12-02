package app.dabul.custos

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import java.text.DateFormat
import java.util.Date

/**
 * Music windows: counts only while YouTube Music (or Spotify, so you can't just switch apps) is actually playing,
 * and pauses it when the window's minutes are used up.
 */
class MusicGuard : NotificationListenerService() {
    private val h = Handler(Looper.getMainLooper())
    private val MUSIC = setOf("com.google.android.apps.youtube.music", "com.spotify.music", "deezer.android.app", "com.amazon.mp3", "com.apple.android.music")
    private var running = false
    private var lastNotice = 0L

    private val loop = object : Runnable {
        override fun run() {
            try { check() } catch (_: Exception) { }
            if (running) h.postDelayed(this, 5_000)
        }
    }

    override fun onListenerConnected() { running = true; h.post(loop) }
    override fun onListenerDisconnected() { running = false; h.removeCallbacks(loop) }

    private fun check() {
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val sessions = msm.getActiveSessions(ComponentName(this, MusicGuard::class.java))
        val playing = sessions.filter { it.packageName in MUSIC && it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (playing.isEmpty()) return
        val st = Engine.beat(this, "music", 5)
        if (!st.optBoolean("ok", true)) {
            playing.forEach { it.transportControls.pause() }
            notifyStop(st.optString("reason"), st.optLong("until"))
        }
    }

    private fun notifyStop(reason: String, until: Long) {
        if (System.currentTimeMillis() - lastNotice < 60_000) return
        lastNotice = System.currentTimeMillis()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("music", "Music windows", NotificationManager.IMPORTANCE_DEFAULT))
        val at = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until))
        val text = if (reason == "music-closed") "Music is off until $at." else "This window's music is used up. Next window at $at."
        val n = android.app.Notification.Builder(this, "music").setSmallIcon(android.R.drawable.ic_media_pause)
            .setContentTitle("Music break").setContentText(text).setAutoCancel(true).build()
        nm.notify(11, n)
    }
}

/** Device admin: Android won't uninstall the app until this is switched off, and that screen is guarded. */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "Turning this off lets DABUL's Override be uninstalled. Your guardian should approve this."
}
