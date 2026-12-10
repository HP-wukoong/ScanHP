package vn.hp.scanhp

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import java.io.File

/** Đặt chữ ký lên trang: chạm chữ ký đã lưu để thêm, kéo để di chuyển, chụm để đổi cỡ. */
class SignPlaceActivity : AppCompatActivity() {
    companion object {
        const val X_DOC = "doc"
        const val X_PAGE = "page"
    }

    private var doc: Doc? = null
    private var page: Page? = null
    private lateinit var ov: OverlayView
    private lateinit var strip: LinearLayout
    private lateinit var allPages: CheckBox
    private lateinit var busy: Busy

    private val newSigLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refreshStrip() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Đặt chữ ký"
        busy = Busy(this)
        val d = Store.load(intent.getStringExtra(X_DOC))
        val p = d?.pages?.getOrNull(intent.getIntExtra(X_PAGE, 0))
        if (d == null || p == null) { finish(); return }
        doc = d; page = p

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.BLACK)
        ov = OverlayView(this)
        root.addView(ov, lp(MATCH, 0, 1f))

        root.addView(label("Chạm chữ ký bên dưới để thêm · kéo để di chuyển · chụm 2 ngón để đổi cỡ", 12f, false, Color.LTGRAY)
            .apply { setPadding(dp(10), dp(4), dp(10), dp(2)) })
        strip = hbox()
        strip.setPadding(dp(6), dp(2), dp(6), dp(2))
        root.addView(HorizontalScrollView(this).apply { addView(strip) }, lp(MATCH, dp(76)))

        allPages = CheckBox(this).apply {
            text = "Áp dụng cho mọi trang (cùng vị trí)"
            setTextColor(Color.WHITE)
            visibility = if (d.pages.size > 1) android.view.View.VISIBLE else android.view.View.GONE
        }
        root.addView(allPages, lp(MATCH, WRAP).apply { leftMargin = dp(10) })

        val bar = hbox()
        bar.setPadding(dp(6), dp(2), dp(6), dp(8))
        bar.addView(button("Chữ ký mới", false) { newSigLauncher.launch(Intent(this, SignatureActivity::class.java)) }, lp(0, WRAP, 1f))
        bar.addView(button("Bỏ chữ ký chọn", false) { ov.removeSelected() }, lp(0, WRAP, 1f))
        bar.addView(button("Xong") { finishPlace() }, lp(0, WRAP, 1f))
        root.addView(bar, lp(MATCH, WRAP))
        setContentView(root)
        refreshStrip()

        runBg(busy, "Đang mở trang…", {
            val base = Pipeline.renderBase(d, p)
            val loaded = ArrayList<OverlayView.Item>()
            for (o in p.overlays) {
                val b = BitmapFactory.decodeFile(File(Store.sigDir, o.file).path) ?: continue
                loaded.add(OverlayView.Item(o.file, b, o.cx, o.cy, o.w))
            }
            Pair(base, loaded)
        }) { r ->
            if (r.first == null) { toast("Không mở được trang"); finish() }
            else {
                ov.base = r.first
                ov.items.addAll(r.second)
                ov.invalidate()
            }
        }
    }

    private fun refreshStrip() {
        strip.removeAllViews()
        val files = (Store.sigDir.listFiles() ?: emptyArray()).filter { it.name.endsWith(".png") }.sortedByDescending { it.lastModified() }
        if (files.isEmpty()) strip.addView(label("Chưa có chữ ký — bấm \"Chữ ký mới\"", 13f, false, Color.LTGRAY))
        for (f in files) {
            val iv = ImageView(this).apply {
                setBackgroundColor(0xFFFFFFFF.toInt()); setPadding(dp(6), dp(4), dp(6), dp(4))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            Thumbs.load(lifecycleScope, iv, f, 300)
            iv.setOnClickListener {
                val b = BitmapFactory.decodeFile(f.path)
                if (b != null) ov.add(f.name, b) else toast("Không đọc được chữ ký")
            }
            strip.addView(iv, lp(dp(130), dp(64)).apply { rightMargin = dp(8) })
        }
    }

    private fun finishPlace() {
        val d = doc ?: return
        val p = page ?: return
        val list = ov.items.map { Overlay(it.file, it.cx, it.cy, it.w) }
        val targets = if (allPages.isChecked) d.pages.toList() else listOf(p)
        runBg(busy, "Đang áp chữ ký…", {
            for (t in targets) {
                t.overlays.clear()
                t.overlays.addAll(list.map { Overlay(it.file, it.cx, it.cy, it.w) })
                Pipeline.render(d, t)
            }
            Store.save(d)
        }) {
            setResult(RESULT_OK)
            finish()
        }
    }
}
