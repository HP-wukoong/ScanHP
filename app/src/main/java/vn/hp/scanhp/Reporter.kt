package vn.hp.scanhp

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Ghi lại lỗi (cả crash lẫn lỗi bắt được) kèm nhật ký thao tác, rồi gửi thành Issue
 * trên GitHub HP-wukoong/ScanHP để kiểm tra trực tiếp.
 * Có mã GitHub trong Cài đặt thì gửi tự động; chưa có thì mở sẵn trang tạo issue.
 */
object Reporter {
    const val REPO = "HP-wukoong/ScanHP"
    private const val MAX_FILES = 20
    private const val DAY = 24L * 3600 * 1000

    private lateinit var app: Context
    private val ring = ArrayDeque<String>()
    private val seen = HashSet<String>()
    private val tf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val full = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private var prev: Thread.UncaughtExceptionHandler? = null
    private val exec = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    fun init(ctx: Context) {
        app = ctx.applicationContext
        prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { write("crash", "Crash", t.name, e, null) } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
        note("start v${BuildConfig.VERSION_NAME}")
    }

    /** Ghi một dòng vào nhật ký thao tác (giữ 120 dòng cuối). */
    fun note(msg: String) {
        synchronized(ring) {
            ring.addLast(tf.format(Date()) + "  " + msg)
            while (ring.size > 120) ring.removeFirst()
        }
    }

    /** Lỗi bắt được (không làm app sập). Mỗi lỗi chỉ ghi một lần trong một lần chạy. */
    fun error(where: String, t: Throwable) {
        try {
            val key = where + "|" + t.javaClass.name + "|" + frame(t)
            if (!seen.add(key)) return
            note("LỖI $where: ${t.javaClass.simpleName}: ${t.message}")
            write("err", "Lỗi", where, t, null)
            flush(null)
        } catch (_: Throwable) {
        }
    }

    // ---------- tạo báo cáo ----------

    private fun dir(): File = File(app.filesDir, "reports").apply { mkdirs() }

    private fun frame(t: Throwable): String {
        var c: Throwable = t
        while (c.cause != null && c.cause !== c) c = c.cause!!
        val st = c.stackTrace
        val e = st.firstOrNull { it.className.startsWith("vn.hp.scanhp") } ?: st.firstOrNull()
        return if (e == null) "?" else "${e.fileName}:${e.lineNumber}"
    }

    private fun device(): String {
        val rt = Runtime.getRuntime()
        return "Phiên bản ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${Build.MANUFACTURER} ${Build.MODEL} · " +
                "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.SUPPORTED_ABIS.firstOrNull()} · " +
                "RAM app ${(rt.totalMemory() - rt.freeMemory()) / 1048576}/${rt.maxMemory() / 1048576} MB · OpenCV=${App.cvReady}"
    }

    private fun log(): String = synchronized(ring) { ring.takeLast(90).joinToString("\n") }

    private fun write(kind: String, label: String, where: String, t: Throwable?, comment: String?) {
        val title = if (t != null) "[$label] ${t.javaClass.simpleName}: ${(t.message ?: "").take(80).replace('\n', ' ')} @ ${frame(t)}"
        else "[$label] " + (comment ?: "").take(80).replace('\n', ' ')
        val sb = StringBuilder()
        sb.append(title).append('\n')
        sb.append("**Máy:** ").append(device()).append('\n')
        sb.append("**Lúc:** ").append(full.format(Date())).append("  ·  **Nơi xảy ra:** ").append(where).append("\n\n")
        if (!comment.isNullOrBlank()) sb.append("**Ghi chú người dùng:** ").append(comment).append("\n\n")
        if (t != null) {
            sb.append("```\n").append(android.util.Log.getStackTraceString(t).take(9000)).append("\n```\n\n")
        }
        sb.append("<details><summary>Nhật ký thao tác</summary>\n\n```\n").append(log()).append("\n```\n</details>\n")
        val f = File(dir(), "${kind}_${System.currentTimeMillis()}.txt")
        f.writeText(sb.toString().take(60000))
        val all = dir().listFiles()?.sortedBy { it.lastModified() } ?: return
        if (all.size > MAX_FILES) all.take(all.size - MAX_FILES).forEach { it.delete() }
    }

    private fun parts(f: File): Pair<String, String> {
        val s = f.readText()
        val i = s.indexOf('\n')
        return if (i < 0) Pair(s, "") else Pair(s.substring(0, i), s.substring(i + 1))
    }

    // ---------- gửi lên GitHub ----------

    private fun post(token: String, title: String, body: String): String? {
        var c: HttpURLConnection? = null
        try {
            c = URL("https://api.github.com/repos/$REPO/issues").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 15000; c.readTimeout = 20000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("User-Agent", "ScanHP-App")
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val j = JSONObject()
            j.put("title", title.take(200))
            j.put("body", body)
            j.put("labels", org.json.JSONArray().put("app-log"))
            c.outputStream.use { it.write(j.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code == 201) return null
            val msg = try { (c.errorStream ?: c.inputStream).bufferedReader().readText().take(160) } catch (_: Exception) { "" }
            return "GitHub trả về $code" + (if (code == 401 || code == 403 || code == 404) " — kiểm tra mã truy cập và quyền Issues" else "") + " $msg"
        } catch (e: Exception) {
            return "Không kết nối được: ${e.message}"
        } finally {
            c?.disconnect()
        }
    }

    /** Gửi mọi báo cáo đang chờ (nền). cb nhận kết quả trên luồng chính. */
    fun flush(cb: ((String) -> Unit)?) {
        exec.execute {
            val token = Prefs.ghToken
            var result = ""
            if (token.isBlank()) {
                result = "Chưa có mã GitHub trong Cài đặt"
            } else {
                var ok = 0
                val files = dir().listFiles()?.sortedBy { it.lastModified() } ?: emptyList()
                if (files.isEmpty()) result = "Không có báo cáo nào đang chờ"
                for (f in files) {
                    val (title, body) = parts(f)
                    val key = Integer.toHexString(title.hashCode())
                    if (!f.name.startsWith("fb_") && System.currentTimeMillis() - Prefs.sentAt(key) < DAY) { f.delete(); continue }
                    val err = post(token, title, body)
                    if (err == null) { ok++; f.delete(); Prefs.markSent(key) } else { result = err; break }
                }
                if (result.isEmpty() || ok > 0 && result.isEmpty()) result = "Đã gửi $ok báo cáo lên GitHub"
                else if (ok > 0) result = "Đã gửi $ok báo cáo. $result"
            }
            if (cb != null) { val r = result; ui.post { cb(r) } }
        }
    }

    /** Người dùng chủ động gửi phản hồi kèm nhật ký. */
    fun feedback(act: Activity, comment: String, cb: (String) -> Unit) {
        note("phản hồi: $comment")
        try { write("fb", "Phản hồi", "người dùng", null, comment.ifBlank { "(không ghi chú)" }) } catch (e: Throwable) { cb("Không ghi được báo cáo"); return }
        if (Prefs.ghToken.isBlank()) { openIssuePage(act, true); cb("Đã mở trang GitHub, bấm Submit new issue để gửi") }
        else flush(cb)
    }

    private fun openIssuePage(act: Activity, onlyNewest: Boolean) {
        val files = dir().listFiles()?.sortedByDescending { it.lastModified() } ?: return
        val f = files.firstOrNull() ?: return
        val (title, body) = parts(f)
        val url = "https://github.com/$REPO/issues/new?title=" + Uri.encode(title) + "&body=" + Uri.encode(body.take(5200))
        try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
        if (onlyNewest) files.forEach { it.delete() }
    }

    /** Gọi khi mở app: có crash chưa gửi thì gửi tự động (nếu có mã) hoặc hỏi người dùng. */
    fun onStart(act: Activity) {
        val crashes = dir().listFiles()?.filter { it.name.startsWith("crash_") } ?: emptyList()
        if (Prefs.ghToken.isNotBlank()) { flush(null); return }
        if (crashes.isEmpty()) return
        AlertDialog.Builder(act)
            .setTitle("ScanHP vừa gặp lỗi")
            .setMessage("Gửi báo cáo lên GitHub để kiểm tra và sửa? Báo cáo chỉ gồm thông tin lỗi và nhật ký thao tác, không có ảnh hay nội dung tài liệu.\n\nĐể lần sau gửi tự động, dán mã GitHub trong Cài đặt.")
            .setPositiveButton("Gửi") { _, _ -> openIssuePage(act, true) }
            .setNegativeButton("Bỏ qua") { _, _ -> dir().listFiles()?.forEach { it.delete() } }
            .setNeutralButton("Cài đặt") { _, _ -> act.startActivity(Intent(act, SettingsActivity::class.java)) }
            .show()
    }
}
