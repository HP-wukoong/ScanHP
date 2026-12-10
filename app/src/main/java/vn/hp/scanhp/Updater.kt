package vn.hp.scanhp

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Kiểm tra bản mới trên GitHub Releases (HP-wukoong/ScanHP) và cài ngay trong app. */
object Updater {
    private const val API = "https://api.github.com/repos/HP-wukoong/ScanHP/releases/latest"

    class Rel(val tag: String, val notes: String, val apkUrl: String?)

    fun fetch(): Rel? {
        val c = URL(API).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) return null
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val assets = j.optJSONArray("assets")
            var apk: String? = null
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) { apk = a.optString("browser_download_url"); break }
            }
            return Rel(j.optString("tag_name"), j.optString("body"), apk)
        } finally {
            c.disconnect()
        }
    }

    fun isNewer(tag: String, cur: String): Boolean {
        fun parts(s: String) = s.trim().removePrefix("v").split(".", "-").map { it.toIntOrNull() ?: 0 }
        val a = parts(tag); val b = parts(cur)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** manual = người dùng bấm kiểm tra → luôn báo kết quả; tự động chỉ báo khi có bản mới. */
    fun check(act: AppCompatActivity, manual: Boolean) {
        if (!manual && System.currentTimeMillis() - Prefs.lastUpdateCheck < 12L * 3600 * 1000) return
        act.runBg(if (manual) Busy(act) else null, "Đang kiểm tra bản mới…", {
            try { fetch() } catch (e: Exception) { null }
        }) { rel ->
            if (!manual && rel != null) Prefs.lastUpdateCheck = System.currentTimeMillis()
            if (rel == null) {
                if (manual) act.toast("Không kiểm tra được (kiểm tra mạng)")
            } else if (isNewer(rel.tag, BuildConfig.VERSION_NAME)) {
                val notes = rel.notes.take(600)
                val b = AlertDialog.Builder(act)
                    .setTitle("Có bản mới ${rel.tag}")
                    .setMessage("Bản hiện tại: ${BuildConfig.VERSION_NAME}\n\n$notes")
                    .setNegativeButton("Để sau", null)
                if (rel.apkUrl != null) b.setPositiveButton("Tải và cài") { _, _ -> download(act, rel) }
                b.show()
            } else if (manual) {
                act.toast("Bạn đang dùng bản mới nhất (${BuildConfig.VERSION_NAME})")
            }
        }
    }

    private fun download(act: AppCompatActivity, rel: Rel) {
        val app = act.applicationContext
        val dir = app.getExternalFilesDir(null) ?: app.filesDir
        val f = File(dir, "ScanHP-${rel.tag}.apk")
        f.delete()
        val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val id = dm.enqueue(
            DownloadManager.Request(Uri.parse(rel.apkUrl))
                .setTitle("ScanHP ${rel.tag}")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationUri(Uri.fromFile(f))
        )
        act.toast("Đang tải bản ${rel.tag}…")
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) != id) return
                try { app.unregisterReceiver(this) } catch (_: Exception) {}
                if (f.exists() && f.length() > 0) install(app, f)
            }
        }
        ContextCompat.registerReceiver(app, r, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED)
    }

    private fun install(app: Context, f: File) {
        if (!app.packageManager.canRequestPackageInstalls()) {
            app.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(app, app.packageName + ".files", f)
        app.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
