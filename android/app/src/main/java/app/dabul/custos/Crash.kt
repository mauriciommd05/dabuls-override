package app.dabul.custos

import android.content.Context
import android.os.Looper
import android.util.Log

/**
 * Records any unexpected error so it shows up in the report.
 * An error in a background helper only stops that helper — never the whole app.
 */
object Crash {
    @Volatile private var installed = false

    fun install(c: Context) {
        if (installed) return
        installed = true
        val app = c.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                app.getSharedPreferences("crash", 0).edit()
                    .putString("last", "${java.util.Date()} [${t.name}] ${Log.getStackTraceString(e).take(1500)}").commit()
            } catch (_: Throwable) { }
            if (t === Looper.getMainLooper().thread) prev?.uncaughtException(t, e)
        }
    }

    fun last(c: Context): String = c.getSharedPreferences("crash", 0).getString("last", "") ?: ""
}
