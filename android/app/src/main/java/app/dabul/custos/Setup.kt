package app.dabul.custos

import android.Manifest
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

/** Phone-side setup checklist shown at the top of the dashboard. */
object Setup {
    const val DNS_HOST = "adult-filter-dns.cleanbrowsing.org"

    fun accessibilityOn(c: Context): Boolean {
        val list = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.contains("${c.packageName}/") && list.contains("CustosService")
    }

    fun musicOn(c: Context) = NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName)

    fun adminOn(c: Context): Boolean {
        val dpm = c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return dpm.isAdminActive(ComponentName(c, AdminReceiver::class.java))
    }

    fun dnsOn(c: Context): Boolean {
        val mode = Settings.Global.getString(c.contentResolver, "private_dns_mode")
        val host = Settings.Global.getString(c.contentResolver, "private_dns_specifier") ?: ""
        return mode == "hostname" && host.contains("cleanbrowsing.org")
    }

    fun canEnforceDns(c: Context) = c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** If the guardian granted WRITE_SECURE_SETTINGS once over USB, the app re-applies filtered DNS by itself. */
    fun enforceDns(c: Context) {
        if (!canEnforceDns(c) || dnsOn(c)) return
        try {
            Settings.Global.putString(c.contentResolver, "private_dns_specifier", DNS_HOST)
            Settings.Global.putString(c.contentResolver, "private_dns_mode", "hostname")
        } catch (_: Exception) { }
    }

    fun state(c: Context): JSONObject = JSONObject()
        .put("accessibility", accessibilityOn(c))
        .put("music", musicOn(c))
        .put("admin", adminOn(c))
        .put("dns", dnsOn(c))
        .put("dnsAuto", canEnforceDns(c))
        .put("guardian", Engine.hasPw(c, "adult"))
        .put("detective", Engine.flag(c, "detective"))
        .put("battery", (c.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(c.packageName))
        .put("usbDebugging", FullMode.usbDebugging(c))
        .put("shizukuInstalled", FullMode.shizukuInstalled(c))
        .put("shizukuRunning", FullMode.shizukuRunning())
        .put("shizukuPermitted", FullMode.permitted())
        .put("fullActive", FullMode.active(c))
        .put("fullStatus", FullMode.lastStatus)

    fun fix(a: Activity, what: String) {
        when (what) {
            "accessibility" -> a.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            "restricted" -> a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
            "music" -> a.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            "admin" -> a.startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(a, AdminReceiver::class.java))
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Stops DABUL's Override from being uninstalled without your guardian."))
            "dns" -> {
                (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("dns", DNS_HOST))
                Toast.makeText(a, "Copied: $DNS_HOST\nPrivate DNS → Private DNS provider hostname → paste", Toast.LENGTH_LONG).show()
                a.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
            }
            "notifications" -> if (Build.VERSION.SDK_INT >= 33) a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
            "battery" -> try { a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${a.packageName}"))) }
                catch (_: Exception) { a.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            "devOptions" -> a.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            "shizukuInstall" -> try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=moe.shizuku.privileged.api"))) }
                catch (_: Exception) { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api"))) }
            "shizukuOpen" -> a.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { a.startActivity(it) }
            "shizukuPermit" -> { FullMode.requestPermission(); FullMode.ensure(a) }
            "copyReport" -> {
                (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("report", Engine.getString(a, "detective")))
                Toast.makeText(a, "Report copied. Paste it to Claude.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
