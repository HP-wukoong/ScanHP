package vn.hp.scanhp

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.io.FileOutputStream

/** Tạo và quản lý chữ ký: vẽ tay hoặc tách từ ảnh chụp chữ ký trên giấy trắng. Lưu PNG nền trong suốt. */
class SignatureActivity : AppCompatActivity() {
    private lateinit var sv: SigView
    private lateinit var strip: LinearLayout
    private lateinit var busy: Busy
    private var inkColor = Color.rgb(20, 20, 20)

    private val photoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runBg(busy, "Đang tách chữ ký…", {
                val tmp = Img.newRaw(this)
                if (!Img.importTo(this, uri, tmp, 1400)) null
                else {
                    val b = android.graphics.BitmapFactory.decodeFile(tmp.path)
                    tmp.delete()
                    if (b == null) null else inkFromPhoto(b, inkColor).also { b.recycle() }
                }
            }) { out ->
                if (out == null) toast("Không tách được chữ ký từ ảnh này")
                else { saveBitmap(out); out.recycle() }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Chữ ký của tôi"
        busy = Busy(this)
        val root = vbox(14)

        root.addView(label("Ký vào khung bên dưới", 14f))
        sv = SigView(this)
        val box = FrameLayout(this)
        box.setBackgroundColor(0xFF9E9E9E.toInt())
        box.setPadding(dp(1), dp(1), dp(1), dp(1))
        box.addView(sv, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(box, lp(MATCH, dp(240)).apply { topMargin = dp(6) })

        val colors = hbox()
        colors.addView(label("Màu mực: ", 14f))
        colors.addView(button("Đen", false) { setInk(Color.rgb(20, 20, 20)) })
        colors.addView(button("Xanh", false) { setInk(Color.rgb(13, 71, 161)) })
        colors.addView(button("Tím than", false) { setInk(Color.rgb(40, 20, 120)) })
        root.addView(colors, lp(MATCH, WRAP))

        val thick = hbox()
        thick.addView(label("Nét: ", 14f))
        val sb = SeekBar(this)
        sb.max = 8; sb.progress = 3
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { sv.penWidth = dp(2).toFloat() + dp(1) * p }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        thick.addView(sb, lp(0, WRAP, 1f))
        root.addView(thick, lp(MATCH, WRAP))

        val row = hbox()
        row.addView(button("Xóa", false) { sv.clear() }, lp(0, WRAP, 1f))
        row.addView(button("Hoàn tác", false) { sv.undo() }, lp(0, WRAP, 1f))
        row.addView(button("Từ ảnh", false) { photoLauncher.launch("image/*") }, lp(0, WRAP, 1f))
        row.addView(button("Lưu") { saveDrawn() }, lp(0, WRAP, 1f))
        root.addView(row, lp(MATCH, WRAP))

        root.addView(label("Chữ ký đã lưu (chạm để xóa)", 14f, true), lp(MATCH, WRAP).apply { topMargin = dp(14) })
        strip = hbox()
        root.addView(HorizontalScrollView(this).apply { addView(strip) }, lp(MATCH, WRAP))
        setContentView(root)
        refreshSaved()
    }

    private fun setInk(c: Int) { inkColor = c; sv.penColor = c }

    private fun saveDrawn() {
        val b = sv.toBitmap()
        if (b == null) { toast("Hãy ký vào khung trước"); return }
        saveBitmap(b)
        b.recycle()
        sv.clear()
    }

    private fun saveBitmap(b: Bitmap) {
        val f = File(Store.sigDir, "sig_${System.currentTimeMillis()}.png")
        FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        toast("Đã lưu chữ ký")
        refreshSaved()
    }

    private fun refreshSaved() {
        strip.removeAllViews()
        val files = (Store.sigDir.listFiles() ?: emptyArray()).filter { it.name.endsWith(".png") }.sortedByDescending { it.lastModified() }
        if (files.isEmpty()) strip.addView(label("Chưa có chữ ký nào", 13f))
        for (f in files) {
            val iv = ImageView(this).apply {
                setBackgroundColor(0xFFFFFFFF.toInt()); setPadding(dp(6), dp(6), dp(6), dp(6))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            Thumbs.load(lifecycleScope, iv, f, 300)
            iv.setOnClickListener {
                AlertDialog.Builder(this).setTitle("Xóa chữ ký này?")
                    .setNegativeButton("Hủy", null)
                    .setPositiveButton("Xóa") { _, _ -> f.delete(); refreshSaved() }.show()
            }
            strip.addView(iv, lp(dp(150), dp(80)).apply { rightMargin = dp(8) })
        }
    }

    companion object {
        /** Ảnh chữ ký trên giấy trắng → PNG nền trong suốt (độ đậm mực theo độ tối). */
        fun inkFromPhoto(src: Bitmap, ink: Int): Bitmap? {
            val w = src.width; val h = src.height
            val px = IntArray(w * h)
            src.getPixels(px, 0, w, 0, 0, w, h)
            val lum = IntArray(px.size)
            val hist = IntArray(256)
            for (i in px.indices) {
                val c = px[i]
                val l = (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000
                lum[i] = l; hist[l]++
            }
            var acc = 0; var bg = 255
            val target = (px.size * 0.9).toInt()
            for (i in 0..255) { acc += hist[i]; if (acc >= target) { bg = i; break } }
            val span = (bg * 0.5f - 12f).coerceAtLeast(20f)
            var minX = w; var minY = h; var maxX = -1; var maxY = -1
            val rgb = ink and 0xFFFFFF
            for (i in px.indices) {
                val a = (((bg - lum[i]) - 12f) / span).coerceIn(0f, 1f)
                val al = (a * 255).toInt()
                px[i] = (al shl 24) or rgb
                if (al > 60) {
                    val x = i % w; val y = i / w
                    if (x < minX) minX = x; if (x > maxX) maxX = x
                    if (y < minY) minY = y; if (y > maxY) maxY = y
                }
            }
            if (maxX < 0) return null
            val pad = 6
            val x0 = (minX - pad).coerceAtLeast(0); val y0 = (minY - pad).coerceAtLeast(0)
            val x1 = (maxX + pad).coerceAtMost(w - 1); val y1 = (maxY + pad).coerceAtMost(h - 1)
            val full = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
            val out = Bitmap.createBitmap(full, x0, y0, x1 - x0 + 1, y1 - y0 + 1)
            if (out !== full) full.recycle()
            return out
        }
    }
}
