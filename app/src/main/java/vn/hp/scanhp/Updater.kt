package vn.hp.scanhp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Kiểm tra bản mới trên GitHub Releases (HP-wukoong/ScanHP), tải có thanh tiến độ và cài ngay. */
object Updater {
    private const val API = "https://api.github.com/repos/HP-wukoong/ScanHP/releases/latest"

    class Rel(val tag: String, val notes: String, val apkUrl: String?, val size: Long)

    fun fetch(): Rel? {
        val c = URL(API).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "ScanHP-App")
            if (c.responseCode != 200) return null
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val assets = j.optJSONArray("assets")
            var apk: String? = null
            var size = 0L
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) {
                    apk = a.optString("browser_download_url"); size = a.optLong("size"); break
                }
            }
            return Rel(j.optString("tag_name"), j.optString("body"), apk, size)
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
        if (!manual && System.currentTimeMillis() - Prefs.lastUpdateCheck < 6L * 3600 * 1000) return
        act.runBg(if (manual) Busy(act) else null, "Đang kiểm tra bản mới…", {
            try { fetch() } catch (e: Exception) { null }
        }) { rel ->
            if (!manual && rel != null) Prefs.lastUpdateCheck = System.currentTimeMillis()
            if (rel == null) {
                if (manual) act.toast("Không kiểm tra được (kiểm tra mạng)")
            } else if (isNewer(rel.tag, BuildConfig.VERSION_NAME)) {
                val b = AlertDialog.Builder(act)
                    .setTitle("Có bản mới ${rel.tag}")
                    .setMessage("Bản hiện tại: ${BuildConfig.VERSION_NAME}\n\n${rel.notes.take(700)}")
                    .setNegativeButton("Để sau", null)
                if (rel.apkUrl != null) b.setPositiveButton("Tải và cài") { _, _ -> Task(act, rel).start() }
                b.show()
            } else if (manual) {
                act.toast("Bạn đang dùng bản mới nhất (${BuildConfig.VERSION_NAME})")
            }
        }
    }

    /** Sau khi mở app: báo vừa cập nhật lên bản mới, dọn file APK cũ. */
    fun afterStart(act: AppCompatActivity) {
        val cur = BuildConfig.VERSION_NAME
        val last = Prefs.lastVersion
        if (last.isNotEmpty() && last != cur) {
            act.toast("Đã cập nhật lên bản $cur")
            Fx.burst(act, "MỚI!", color = 0xFFFF7043.toInt())
            Reporter.note("đã cập nhật $last → $cur")
        }
        Prefs.lastVersion = cur
        try {
            (act.getExternalFilesDir(null)?.listFiles() ?: emptyArray())
                .filter { it.name.endsWith(".apk") || it.name.endsWith(".part") }.forEach { it.delete() }
        } catch (_: Exception) {
        }
    }

    /** Đã cấp quyền "cài app từ nguồn này" xong thì cài tiếp file đã tải. */
    fun resumePending(act: AppCompatActivity) {
        val path = Prefs.pendingApk
        if (path.isEmpty()) return
        val f = File(path)
        if (!f.exists()) { Prefs.pendingApk = ""; return }
        if (act.packageManager.canRequestPackageInstalls()) {
            Prefs.pendingApk = ""
            install(act, f)
        }
    }

    private fun install(ctx: Context, f: File): Boolean {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            Prefs.pendingApk = f.path
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return true
    }

    /** Hộp thoại tiến độ: tải → cài đặt. */
    private class Task(val act: AppCompatActivity, val rel: Rel) {
        @Volatile private var cancelled = false
        private lateinit var bar: ProgressBar
        private lateinit var title: TextView
        private lateinit var info: TextView
        private var dlg: AlertDialog? = null

        fun start() {
            val v = act.vbox(20)
            title = act.label("Đang kết nối…", 16f, true, 0xFF111111.toInt())
            bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; isIndeterminate = true }
            info = act.label("", 13f, false, 0xFF666666.toInt())
            v.addView(title)
            v.addView(bar, lp(MATCH, WRAP).apply { topMargin = act.dp(14) })
            v.addView(info, lp(MATCH, WRAP).apply { topMargin = act.dp(8) })
            dlg = AlertDialog.Builder(act).setTitle("Cập nhật ScanHP ${rel.tag}").setView(v)
                .setCancelable(false).setNegativeButton("Hủy") { _, _ -> cancelled = true }.create()
            dlg?.show()
            Reporter.note("tải bản ${rel.tag}")
            val dir = act.getExternalFilesDir(null) ?: act.filesDir
            val f = File(dir, "ScanHP-${rel.tag}.apk")
            act.lifecycleScope.launch {
                var err: Throwable? = null
                val ok = withContext(Dispatchers.IO) {
                    try { download(f) } catch (e: Throwable) { err = e; false }
                }
                if (!ok) {
                    dlg?.dismiss()
                    if (cancelled) act.toast("Đã hủy tải")
                    else {
                        act.toast("Tải thất bại: " + (err?.message ?: ""))
                        err?.let { Reporter.error("update.download", it) }
                    }
                    return@launch
                }
                title.text = "Đang cài đặt…"
                bar.isIndeterminate = true
                info.text = "Làm theo hộp thoại cài đặt của hệ thống"
                val started = install(act, f)
                kotlinx.coroutines.delay(900)
                dlg?.dismiss()
                if (!started) act.toast("Cho phép ScanHP cài ứng dụng rồi quay lại, app sẽ tự cài tiếp")
            }
        }

        private fun ui(done: Long, total: Long, speed: Double) {
            act.runOnUiThread {
                if (total > 0) {
                    bar.isIndeterminate = false
                    bar.progress = (done * 1000 / total).toInt()
                    title.text = "Đang tải… ${done * 100 / total}%"
                    val left = if (speed > 1) ((total - done) / speed).toInt() else 0
                    info.text = String.format("%.1f / %.1f MB · %.1f MB/s · còn khoảng %d giây",
                        done / 1048576.0, total / 1048576.0, speed / 1048576.0, left)
                } else {
                    title.text = "Đang tải…"
                    info.text = String.format("%.1f MB", done / 1048576.0)
                }
            }
        }

        /** Tải có tiếp tục (Range) và tự thử lại khi mạng 4G chập chờn. */
        private fun download(f: File): Boolean {
            if (f.exists() && rel.size > 0 && f.length() == rel.size) return true
            val part = File(f.path + ".part")
            var lastErr: Throwable? = null
            var speed = 0.0
            for (attempt in 1..6) {
                if (cancelled) { part.delete(); return false }
                var c: HttpURLConnection? = null
                try {
                    val have = if (part.exists()) part.length() else 0L
                    c = URL(rel.apkUrl).openConnection() as HttpURLConnection
                    c.connectTimeout = 20000; c.readTimeout = 45000
                    c.instanceFollowRedirects = true
                    c.setRequestProperty("User-Agent", "ScanHP-App")
                    if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                    val code = c.responseCode
                    if (code !in 200..299) throw IOException("HTTP $code")
                    var done = have
                    if (code == 200 && have > 0) { part.delete(); done = 0 } // máy chủ không hỗ trợ tiếp tục
                    val len = c.contentLengthLong
                    val total = if (rel.size > 0) rel.size else if (len > 0) len + done else 0L
                    var lastBytes = done; var lastT = SystemClock.elapsedRealtime()
                    c.inputStream.use { i ->
                        java.io.FileOutputStream(part, done > 0).use { o ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                if (cancelled) { part.delete(); return false }
                                val n = i.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n); done += n
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastT >= 250) {
                                    speed = (done - lastBytes) * 1000.0 / (now - lastT)
                                    lastBytes = done; lastT = now
                                    ui(done, total, speed)
                                }
                            }
                        }
                    }
                    if (total > 0 && done != total) throw IOException("Thiếu dữ liệu $done/$total")
                    f.delete()
                    if (!part.renameTo(f)) throw IOException("Không lưu được file")
                    ui(done, total, speed)
                    return true
                } catch (e: Throwable) {
                    lastErr = e
                    Reporter.note("tải lần $attempt lỗi: ${e.javaClass.simpleName} ${e.message}")
                    Thread.sleep(1200L * attempt)
                } finally {
                    c?.disconnect()
                }
            }
            part.delete()
            throw lastErr ?: IOException("Không tải được")
        }
    }
}
