package vn.hp.scanhp

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** Xem 1 trang cỡ lớn: đổi bộ lọc, xoay, chỉnh góc, ký, OCR, xóa. */
class PageActivity : AppCompatActivity() {
    companion object {
        const val X_DOC = "doc"
        const val X_PAGE = "page"
    }

    private var doc: Doc? = null
    private var idx = 0
    private lateinit var zoom: ZoomImageView
    private lateinit var filters: LinearLayout
    private lateinit var busy: Busy
    private var cur: Bitmap? = null

    private val editLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { show() }

    private val page: Page? get() = doc?.pages?.getOrNull(idx)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        busy = Busy(this)
        val d = Store.load(intent.getStringExtra(X_DOC))
        if (d == null || d.pages.isEmpty()) { finish(); return }
        doc = d
        idx = intent.getIntExtra(X_PAGE, 0).coerceIn(0, d.pages.size - 1)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.BLACK)
        zoom = ZoomImageView(this)
        root.addView(zoom, lp(MATCH, 0, 1f))

        filters = hbox()
        filters.setPadding(dp(6), dp(4), dp(6), dp(0))
        root.addView(HorizontalScrollView(this).apply { addView(filters); isHorizontalScrollBarEnabled = false }, lp(MATCH, WRAP))

        val tools = hbox()
        tools.setPadding(dp(6), dp(0), dp(6), dp(6))
        tools.addView(button("◀", false) { go(-1) })
        tools.addView(button("▶", false) { go(1) })
        tools.addView(button("↺", false) { rotate(270) })
        tools.addView(button("↻", false) { rotate(90) })
        tools.addView(button("Chỉnh góc", false) { crop() })
        tools.addView(button("Chỉnh ảnh", false) { adjustDialog() })
        tools.addView(button("Ký", false) { sign() })
        tools.addView(button("OCR", false) { ocr() })
        tools.addView(button("Xóa", false) { delete() })
        root.addView(HorizontalScrollView(this).apply { addView(tools); isHorizontalScrollBarEnabled = false }, lp(MATCH, WRAP))
        setContentView(root)
        show()
    }

    private fun go(delta: Int) {
        val d = doc ?: return
        val n = idx + delta
        if (n in 0 until d.pages.size) { idx = n; show() }
    }

    private fun show() {
        val d = Store.load(doc?.id) ?: run { finish(); return }
        doc = d
        if (d.pages.isEmpty()) { Store.delete(d); finish(); return }
        idx = idx.coerceIn(0, d.pages.size - 1)
        val p = d.pages[idx]
        title = "Trang ${idx + 1}/${d.pages.size}"
        buildFilters(p)
        runBg(null, "", { Img.decodeSampled(d.proc(p), 2600) }) { b ->
            if (b != null) {
                val old = cur
                cur = b
                zoom.setImageBitmap(b)
                if (old != null && old !== b) old.recycle()
            }
        }
    }

    private fun buildFilters(p: Page) {
        filters.removeAllViews()
        for (f in Filter.values()) {
            filters.addView(button(f.label, p.filter == f.name) { setFilter(f) })
        }
    }

    private fun setFilter(f: Filter) {
        val d = doc ?: return
        val p = page ?: return
        if (p.filter == f.name) return
        p.filter = f.name
        Store.save(d)
        rerender()
    }

    /** Thanh trượt sáng / tương phản / độ nét, áp dụng khi bấm Xong. */
    private fun adjustDialog() {
        val d = doc ?: return
        val p = page ?: return
        val box = LinearLayout(this); box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(12), dp(20), dp(4))
        val vals = p.adj.copyOf()
        val names = arrayOf("Độ sáng", "Tương phản", "Độ nét")
        for (i in 0 until 3) {
            val tv = TextView(this); tv.text = "${names[i]}: ${vals[i]}"
            val sb = SeekBar(this); sb.max = 100; sb.progress = vals[i] + 50
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, u: Boolean) { vals[i] = v - 50; tv.text = "${names[i]}: ${vals[i]}" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            box.addView(tv); box.addView(sb)
        }
        AlertDialog.Builder(this).setTitle("Chỉnh ảnh").setView(box)
            .setNeutralButton("Đặt lại") { _, _ -> p.adj = intArrayOf(0, 0, 0); Store.save(d); rerender() }
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Xong") { _, _ -> p.adj = vals; Store.save(d); rerender() }.show()
    }

    private fun rotate(deg: Int) {
        val d = doc ?: return
        val p = page ?: return
        p.rot = (p.rot + deg) % 360
        Store.save(d)
        rerender()
    }

    private fun rerender() {
        val d = doc ?: return
        val p = page ?: return
        runBg(busy, "Đang xử lý…", { Pipeline.render(d, p) }) { ok ->
            if (!ok) toast("Không xử lý được trang")
            show()
        }
    }

    private fun crop() {
        val d = doc ?: return
        editLauncher.launch(Intent(this, CropActivity::class.java).putExtra(CropActivity.X_DOC, d.id).putExtra(CropActivity.X_PAGE, idx))
    }

    private fun sign() {
        val d = doc ?: return
        editLauncher.launch(Intent(this, SignPlaceActivity::class.java)
            .putExtra(SignPlaceActivity.X_DOC, d.id).putExtra(SignPlaceActivity.X_PAGE, idx))
    }

    private fun ocr() {
        val d = doc ?: return
        startActivity(Intent(this, OcrActivity::class.java).putExtra(OcrActivity.X_DOC, d.id).putExtra(OcrActivity.X_PAGE, idx))
    }

    private fun delete() {
        val d = doc ?: return
        val p = page ?: return
        AlertDialog.Builder(this).setTitle("Xóa trang ${idx + 1}?")
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Xóa") { _, _ ->
                Store.deletePage(d, p)
                if (d.pages.isEmpty()) { Store.delete(d); finish() }
                else { idx = minOf(idx, d.pages.size - 1); show() }
            }.show()
    }
}
