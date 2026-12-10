package vn.hp.scanhp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import java.util.Collections

/** Xem một tài liệu: lưới trang (kéo để đổi thứ tự), xuất PDF/ảnh/A4 thẻ, ký, OCR. */
class DocActivity : AppCompatActivity() {
    companion object { const val X_DOC = "doc" }

    private lateinit var docId: String
    private var doc: Doc? = null
    private lateinit var busy: Busy
    private lateinit var grid: RecyclerView
    private lateinit var infoBox: LinearLayout
    private lateinit var infoTv: TextView
    private val adapter = PageAdapter()

    private val refreshLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { reload() }
    private val pickLauncher = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        val d = doc
        if (d != null && !uris.isNullOrEmpty()) {
            runBg(busy, "Đang nhập ảnh…", {
                PdfTools.importImages(this, d, uris) { i, n -> runOnUiThread { busy.text("Đang xử lý ảnh ${i + 1}/$n…") } }
            }) { reload() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        busy = Busy(this)
        docId = intent.getStringExtra(X_DOC) ?: run { finish(); return }
        doc = Store.load(docId)
        if (doc == null) { finish(); return }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL

        infoBox = vbox(12)
        infoBox.setBackgroundColor(0xFFE8F5E9.toInt())
        infoTv = label("", 14f, false, 0xFF1B5E20.toInt())
        infoBox.addView(infoTv)
        infoBox.addView(button("Sao chép thông tin", false) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("CCCD", doc?.note ?: ""))
            toast("Đã sao chép")
        })
        root.addView(infoBox, lp(MATCH, WRAP))

        grid = RecyclerView(this)
        grid.layoutManager = GridLayoutManager(this, 2)
        grid.adapter = adapter
        grid.setPadding(dp(6), dp(6), dp(6), dp(6))
        grid.clipToPadding = false
        root.addView(grid, lp(MATCH, 0, 1f))
        val touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.START or ItemTouchHelper.END, 0
        ) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder): Boolean {
                val d = doc ?: return false
                val a = vh.bindingAdapterPosition; val b = t.bindingAdapterPosition
                if (a < 0 || b < 0) return false
                Collections.swap(d.pages, a, b)
                adapter.notifyItemMoved(a, b)
                return true
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {}

            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                doc?.let { Store.save(it) }
                rv.post { adapter.notifyDataSetChanged() }
            }
        })
        touch.attachToRecyclerView(grid)

        val bar = hbox()
        bar.setPadding(dp(6), dp(6), dp(6), dp(10))
        bar.setBackgroundColor(0xFFFFFFFF.toInt())
        bar.elevation = dp(8).toFloat()
        bar.addView(button("Chụp thêm") { addPages() }, lp(0, WRAP, 1f))
        bar.addView(button("Ký tên", false) { pickPage("Ký tên trang nào?") { openSign(it) } }, lp(0, WRAP, 1f))
        bar.addView(button("OCR", false) { ocrDialog() }, lp(0, WRAP, 1f))
        bar.addView(button("Xuất") { exportMenu() }, lp(0, WRAP, 1f))
        root.addView(bar, lp(MATCH, WRAP))
        setContentView(root)
        bind()
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        val d = Store.load(docId)
        if (d == null) { finish(); return }
        doc = d
        bind()
    }

    private fun bind() {
        val d = doc ?: return
        title = d.name
        infoBox.show(d.note.isNotBlank())
        infoTv.text = d.note
        adapter.notifyDataSetChanged()
    }

    private fun addPages() {
        val d = doc ?: return
        AlertDialog.Builder(this).setTitle("Thêm trang")
            .setItems(arrayOf("Chụp bằng camera", "Chọn ảnh từ máy")) { _, w ->
                if (w == 0) refreshLauncher.launch(
                    Intent(this, ScanActivity::class.java).putExtra(ScanActivity.X_DOC, d.id).putExtra(ScanActivity.X_TYPE, d.type)
                ) else pickLauncher.launch("image/*")
            }.show()
    }

    private fun pickPage(title: String, then: (Int) -> Unit) {
        val d = doc ?: return
        if (d.pages.isEmpty()) { toast("Tài liệu chưa có trang"); return }
        if (d.pages.size == 1) { then(0); return }
        val names = Array(d.pages.size) { "Trang ${it + 1}" }
        AlertDialog.Builder(this).setTitle(title).setItems(names) { _, w -> then(w) }.show()
    }

    private fun openSign(i: Int) {
        val d = doc ?: return
        refreshLauncher.launch(Intent(this, SignPlaceActivity::class.java)
            .putExtra(SignPlaceActivity.X_DOC, d.id).putExtra(SignPlaceActivity.X_PAGE, i))
    }

    private fun ocrDialog() {
        val d = doc ?: return
        if (d.pages.isEmpty()) { toast("Tài liệu chưa có trang"); return }
        if (d.pages.size == 1) { openOcr(0); return }
        val names = ArrayList<String>()
        names.add("Cả tài liệu (${d.pages.size} trang)")
        for (i in d.pages.indices) names.add("Trang ${i + 1}")
        AlertDialog.Builder(this).setTitle("Nhận dạng chữ (OCR)")
            .setItems(names.toTypedArray()) { _, w -> openOcr(w - 1) }.show()
    }

    private fun openOcr(page: Int) {
        val d = doc ?: return
        startActivity(Intent(this, OcrActivity::class.java)
            .putExtra(OcrActivity.X_DOC, d.id).putExtra(OcrActivity.X_PAGE, page))
    }

    // ---------- xuất ----------

    private fun exportMenu() {
        val d = doc ?: return
        if (d.pages.isEmpty()) { toast("Tài liệu chưa có trang"); return }
        val items = ArrayList<String>()
        items.add("PDF (chia sẻ / lưu / in)")
        items.add("Ảnh JPG")
        val hasCard = d.isCard || d.pages.any { it.card }
        if (hasCard) items.add("Bản in A4 có đủ 2 mặt thẻ")
        AlertDialog.Builder(this).setTitle("Xuất").setItems(items.toTypedArray()) { _, w ->
            when (w) {
                0 -> pdfDialog()
                1 -> runBg(busy, "Đang chuẩn bị ảnh…", { Exporter.exportImages(this, d) }) {
                    offerFiles(it, "image/jpeg", "Ảnh JPG")
                }
                2 -> cardDialog()
            }
        }.show()
    }

    private fun pdfDialog() {
        val d = doc ?: return
        val v = vbox(20)
        v.addView(label("Chất lượng", 14f, true))
        val rgQ = RadioGroup(this)
        val qIds = ArrayList<Int>()
        for ((i, q) in Exporter.QUALITIES.withIndex()) {
            val rb = RadioButton(this); rb.text = q.label; rb.id = View.generateViewId(); qIds.add(rb.id)
            rgQ.addView(rb)
            if (i == Prefs.pdfQuality) rb.isChecked = true
        }
        v.addView(rgQ)
        v.addView(label("Khổ giấy", 14f, true))
        val rgS = RadioGroup(this)
        val a4 = RadioButton(this); a4.text = "Vừa khổ A4"; a4.id = View.generateViewId()
        val fit = RadioButton(this); fit.text = "Theo kích thước ảnh"; fit.id = View.generateViewId()
        rgS.addView(a4); rgS.addView(fit)
        (if (Prefs.pageSize == "FIT") fit else a4).isChecked = true
        v.addView(rgS)
        val wm = EditText(this).apply { hint = "Chữ mờ đóng dấu (tùy chọn)"; setSingleLine() }
        val pw = EditText(this).apply {
            hint = "Mật khẩu mở PDF (tùy chọn)"; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        v.addView(wm); v.addView(pw)
        AlertDialog.Builder(this).setTitle("Xuất PDF").setView(ScrollView(this).apply { addView(v) })
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Tạo PDF") { _, _ ->
                val qi = qIds.indexOf(rgQ.checkedRadioButtonId).coerceAtLeast(0)
                val ps = if (rgS.checkedRadioButtonId == fit.id) "FIT" else "A4"
                Prefs.pdfQuality = qi; Prefs.pageSize = ps
                val wmt = wm.text.toString().trim(); val pws = pw.text.toString()
                runBg(busy, "Đang tạo PDF…", {
                    Exporter.exportPdf(this, d, qi, ps, wmt, pws)
                }) { f -> offerFiles(listOf(f), "application/pdf", "PDF ${f.length() / 1024} KB") }
            }.show()
    }

    private fun cardDialog() {
        val d = doc ?: return
        val copies = intArrayOf(1, 2, 4, 1)
        val pdf = booleanArrayOf(true, true, true, false)
        AlertDialog.Builder(this).setTitle("Bản in A4 (đúng kích thước thẻ 85,6×54 mm)")
            .setItems(arrayOf("PDF · 1 bản", "PDF · 2 bản", "PDF · 4 bản", "Ảnh JPG · 1 bản")) { _, w ->
                runBg(busy, "Đang dàn trang A4…", {
                    Exporter.exportCardSheet(this, d, copies[w], Prefs.cardBorder, pdf[w])
                }) { f -> offerFiles(listOf(f), if (pdf[w]) "application/pdf" else "image/jpeg", "Bản in A4") }
            }.show()
    }

    // ---------- menu ----------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Đổi tên")
        menu.add(0, 2, 1, "Xóa tài liệu")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val d = doc ?: return true
        when (item.itemId) {
            1 -> {
                val et = EditText(this).apply { setText(d.name); setSingleLine(); setSelection(d.name.length) }
                AlertDialog.Builder(this).setTitle("Đổi tên").setView(et).setNegativeButton("Hủy", null)
                    .setPositiveButton("Lưu") { _, _ ->
                        val n = et.text.toString().trim()
                        if (n.isNotEmpty()) { d.name = n; Store.save(d); title = n }
                    }.show()
            }
            2 -> AlertDialog.Builder(this).setTitle("Xóa \"${d.name}\"?").setMessage("Không thể khôi phục.")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Xóa") { _, _ -> Store.delete(d); finish() }.show()
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    // ---------- lưới trang ----------

    private inner class PageVH(val root: FrameLayout, val img: ImageView, val num: TextView) : RecyclerView.ViewHolder(root)

    private inner class PageAdapter : RecyclerView.Adapter<PageVH>() {
        override fun getItemCount() = doc?.pages?.size ?: 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageVH {
            val ctx = parent.context
            val f = FrameLayout(ctx)
            f.layoutParams = RecyclerView.LayoutParams(MATCH, ctx.dp(250)).apply { setMargins(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4)) }
            f.setBackgroundColor(0xFFDDE3EA.toInt())
            val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4)) }
            f.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
            val n = TextView(ctx).apply {
                setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
                setPadding(ctx.dp(10), ctx.dp(3), ctx.dp(10), ctx.dp(3))
                setBackgroundColor(0xCC1565C0.toInt())
            }
            f.addView(n, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START))
            return PageVH(f, iv, n)
        }

        override fun onBindViewHolder(h: PageVH, pos: Int) {
            val d = doc ?: return
            val p = d.pages[pos]
            h.num.text = "${pos + 1}"
            Thumbs.load(lifecycleScope, h.img, d.proc(p), 520)
            h.root.setOnClickListener {
                refreshLauncher.launch(Intent(this@DocActivity, PageActivity::class.java)
                    .putExtra(PageActivity.X_DOC, d.id).putExtra(PageActivity.X_PAGE, h.bindingAdapterPosition))
            }
        }
    }
}
