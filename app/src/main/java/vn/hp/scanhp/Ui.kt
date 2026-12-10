package vn.hp.scanhp

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Activity.toast(s: String) {
    Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

fun Context.vbox(pad: Int = 0): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
}

fun Context.hbox(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

fun Context.button(text: String, filled: Boolean = true, onClick: () -> Unit): MaterialButton {
    val b = if (filled) MaterialButton(this)
    else MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
    b.text = text
    b.isAllCaps = false
    b.setOnClickListener { onClick() }
    Fx.spring(b)
    return b
}

fun Context.label(text: String, size: Float = 15f, bold: Boolean = false, color: Int = Color.DKGRAY): TextView =
    TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

fun lp(w: Int, h: Int, weight: Float = 0f): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h, weight)

const val MATCH = -1
const val WRAP = -2

/** Hộp thoại "đang xử lý". */
class Busy(private val act: AppCompatActivity) {
    private var dlg: AlertDialog? = null
    private var tv: TextView? = null

    fun show(msg: String) {
        if (act.isFinishing || act.isDestroyed) return
        if (dlg == null) {
            val l = act.hbox()
            l.setPadding(act.dp(22), act.dp(20), act.dp(22), act.dp(20))
            l.addView(ProgressBar(act), lp(act.dp(40), act.dp(40)))
            tv = TextView(act).apply { textSize = 16f; setPadding(act.dp(16), 0, 0, 0) }
            l.addView(tv)
            dlg = AlertDialog.Builder(act).setView(l).setCancelable(false).create()
        }
        tv?.text = msg
        if (dlg?.isShowing != true) dlg?.show()
    }

    fun text(msg: String) { tv?.text = msg }

    fun hide() {
        try { dlg?.dismiss() } catch (_: Exception) {}
    }
}

/** Chạy việc nặng ở luồng nền, kết quả trả về luồng chính. */
fun <T> AppCompatActivity.runBg(busy: Busy?, msg: String, block: () -> T, done: (T) -> Unit) {
    busy?.show(msg)
    lifecycleScope.launch {
        var value: T? = null
        var err: Throwable? = null
        try {
            value = withContext(Dispatchers.Default) { block() }
        } catch (e: Throwable) {
            err = e
        }
        busy?.hide()
        if (err != null) {
            Reporter.error("runBg: $msg", err)
            toast("Lỗi: " + (err.message ?: err.javaClass.simpleName))
        } else {
            @Suppress("UNCHECKED_CAST")
            done(value as T)
        }
    }
}

/** Ảnh nhỏ có bộ nhớ đệm để cuộn danh sách không giật. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(scope: LifecycleCoroutineScope, iv: ImageView, f: File, px: Int) {
        val key = f.path + "@" + f.lastModified() + "@" + px
        iv.tag = key
        val hit = cache.get(key)
        if (hit != null) { iv.setImageBitmap(hit); return }
        iv.setImageDrawable(null)
        scope.launch {
            val b = withContext(Dispatchers.IO) { if (f.exists()) Img.decodeSampled(f, px) else null }
            if (b != null) {
                cache.put(key, b)
                if (iv.tag == key) iv.setImageBitmap(b)
            }
        }
    }
}

fun View.show(v: Boolean) { visibility = if (v) View.VISIBLE else View.GONE }
