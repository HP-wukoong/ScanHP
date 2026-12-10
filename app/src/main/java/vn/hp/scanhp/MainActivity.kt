package vn.hp.scanhp

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var busy: Busy
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView
    private lateinit var search: EditText
    private val adapter = DocAdapter()
    private var all: List<Doc> = emptyList()
    private var query = ""
    private var selecting = false
    private val selected = LinkedHashSet<String>()
    private val df = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val id = r.data?.getStringExtra(ScanActivity.X_DOC)
        if (r.resultCode == RESULT_OK && id != null) openDoc(id)
    }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) importUris(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "ScanHP"
        busy = Busy(this)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL

        search = EditText(this).apply {
            hint = "Tìm tài liệu…"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            setPadding(dp(16), dp(10), dp(16), dp(10))
            doAfterTextChanged { query = it?.toString()?.trim() ?: ""; applyFilter() }
        }
        root.addView(search, lp(MATCH, WRAP).apply { setMargins(dp(12), dp(8), dp(12), dp(4)) })

        val frame = FrameLayout(this)
        list = RecyclerView(this)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        list.setHasFixedSize(false)
        frame.addView(list, FrameLayout.LayoutParams(MATCH, MATCH))
        empty = TextView(this).apply {
            text = "Chưa có tài liệu nào.\nBấm CCCD, Giấy tờ hoặc Tài liệu bên dưới để quét."
            gravity = Gravity.CENTER
            textSize = 16f
            setTextColor(0xFF777777.toInt())
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        frame.addView(empty, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        root.addView(frame, lp(MATCH, 0, 1f))

        val bar = hbox()
        bar.setPadding(dp(8), dp(6), dp(8), dp(10))
        bar.setBackgroundColor(0xFFFFFFFF.toInt())
        bar.elevation = dp(8).toFloat()
        bar.addView(button("CCCD") { scan(Store.TYPE_CARD) }, lp(0, WRAP, 1.2f))
        bar.addView(button("Giấy tờ") { scan(Store.TYPE_PAPER) }, lp(0, WRAP, 1.2f))
        bar.addView(button("Tài liệu") { scan(Store.TYPE_DOC) }, lp(0, WRAP, 1.2f))
        bar.addView(button("Nhập", false) { importLauncher.launch(arrayOf("image/*", "application/pdf")) }, lp(0, WRAP, 1f))
        root.addView(bar, lp(MATCH, WRAP))
        setContentView(root)

        onBackPressedDispatcher.addCallback(this) {
            if (selecting) setSelecting(false) else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
        }
        handleIntent(intent)
        Updater.check(this, false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val uris = ArrayList<Uri>()
        when (i.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.add(it) }
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.addAll(it) }
            Intent.ACTION_VIEW -> i.data?.let { uris.add(it) }
        }
        if (uris.isNotEmpty()) {
            setIntent(Intent(this, MainActivity::class.java))
            importUris(uris)
        }
    }

    private fun scan(type: String) {
        scanLauncher.launch(Intent(this, ScanActivity::class.java).putExtra(ScanActivity.X_TYPE, type))
    }

    private fun openDoc(id: String) {
        startActivity(Intent(this, DocActivity::class.java).putExtra(DocActivity.X_DOC, id))
    }

    private fun refresh() {
        runBg(null, "", { Store.list() }) { l ->
            all = l
            selected.retainAll(l.map { it.id }.toSet())
            applyFilter()
        }
    }

    private fun applyFilter() {
        val q = query.lowercase()
        val l = if (q.isEmpty()) all else all.filter { it.name.lowercase().contains(q) || it.note.lowercase().contains(q) }
        adapter.submit(l)
        empty.show(l.isEmpty())
        updateTitle()
    }

    private fun updateTitle() {
        title = if (selecting) "Đã chọn ${selected.size}" else "ScanHP"
    }

    private fun setSelecting(v: Boolean) {
        selecting = v
        if (!v) selected.clear()
        adapter.notifyDataSetChanged()
        updateTitle()
        invalidateOptionsMenu()
    }

    // ---------- menu ----------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (selecting) {
            menu.add(0, 10, 0, "Ghép thành 1 tài liệu").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            menu.add(0, 11, 1, "Xóa đã chọn")
            menu.add(0, 12, 2, "Hủy chọn")
        } else {
            menu.add(0, 1, 0, "Chọn nhiều / Ghép")
            menu.add(0, 2, 1, "Công cụ PDF")
            menu.add(0, 3, 2, "Chữ ký của tôi")
            menu.add(0, 4, 3, "Cài đặt")
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> setSelecting(true)
            2 -> startActivity(Intent(this, ToolsActivity::class.java))
            3 -> startActivity(Intent(this, SignatureActivity::class.java))
            4 -> startActivity(Intent(this, SettingsActivity::class.java))
            10 -> mergeSelected()
            11 -> deleteSelected()
            12 -> setSelecting(false)
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun mergeSelected() {
        val docs = selected.mapNotNull { id -> all.firstOrNull { it.id == id } }
        if (docs.size < 2) { toast("Chọn ít nhất 2 tài liệu để ghép"); return }
        val et = EditText(this).apply { setText("Ghép " + Exporter.stamp()); setSingleLine() }
        AlertDialog.Builder(this)
            .setTitle("Ghép ${docs.size} tài liệu")
            .setMessage("Trang sẽ nối theo thứ tự bạn chọn. Tài liệu gốc được giữ nguyên.")
            .setView(et)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Ghép") { _, _ ->
                val name = et.text.toString().ifBlank { "Ghép" }
                runBg(busy, "Đang ghép…", { Store.merge(docs, name) }) { d ->
                    setSelecting(false)
                    openDoc(d.id)
                }
            }.show()
    }

    private fun deleteSelected() {
        val docs = selected.mapNotNull { id -> all.firstOrNull { it.id == id } }
        if (docs.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Xóa ${docs.size} tài liệu?")
            .setMessage("Không thể khôi phục.")
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Xóa") { _, _ ->
                runBg(busy, "Đang xóa…", { docs.forEach { Store.delete(it) } }) { setSelecting(false); refresh() }
            }.show()
    }

    // ---------- nhập ảnh / PDF ----------

    private fun importUris(uris: List<Uri>) {
        val pdfs = uris.filter { PdfTools.isPdf(this, it) }
        val imgs = uris.filter { it !in pdfs }
        if (imgs.isEmpty()) { runImport(emptyList(), pdfs, Store.TYPE_DOC); return }
        val types = arrayOf(Store.TYPE_DOC, Store.TYPE_PAPER, Store.TYPE_CARD)
        AlertDialog.Builder(this)
            .setTitle("Nhập ${imgs.size} ảnh thành…")
            .setItems(arrayOf("Tài liệu", "Giấy tờ", "CCCD / Thẻ (nắn đúng tỉ lệ thẻ)")) { _, w ->
                runImport(imgs, pdfs, types[w])
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun runImport(imgs: List<Uri>, pdfs: List<Uri>, type: String) {
        runBg(busy, "Đang nhập…", {
            var lastId: String? = null
            var count = 0
            if (imgs.isNotEmpty()) {
                val d = Store.create(Store.typeLabel(type) + " " + Exporter.stamp(), type)
                PdfTools.importImages(this, d, imgs) { i, n -> runOnUiThread { busy.text("Đang xử lý ảnh ${i + 1}/$n…") } }
                if (d.pages.isEmpty()) Store.delete(d) else { lastId = d.id; count++ }
            }
            for (u in pdfs) {
                val d = PdfTools.importToLibrary(this, u) { i, n -> runOnUiThread { busy.text("Đang đọc PDF trang ${i + 1}/$n…") } }
                if (d != null) { lastId = d.id; count++ }
            }
            Pair(lastId, count)
        }) { r ->
            if (r.first == null) toast("Không nhập được file nào")
            else if (r.second == 1) openDoc(r.first!!)
            else { toast("Đã nhập ${r.second} tài liệu"); refresh() }
        }
    }

    // ---------- danh sách ----------

    private fun docMenu(d: Doc) {
        AlertDialog.Builder(this)
            .setTitle(d.name)
            .setItems(arrayOf("Mở", "Đổi tên", "Chia sẻ PDF nhanh", "Xóa")) { _, w ->
                when (w) {
                    0 -> openDoc(d.id)
                    1 -> rename(d)
                    2 -> runBg(busy, "Đang tạo PDF…", {
                        Exporter.exportPdf(this, d, Prefs.pdfQuality, Prefs.pageSize, null, null)
                    }) { f -> Exporter.share(this, listOf(f), "application/pdf") }
                    3 -> AlertDialog.Builder(this).setTitle("Xóa \"${d.name}\"?")
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Xóa") { _, _ -> Store.delete(d); refresh() }.show()
                }
            }.show()
    }

    private fun rename(d: Doc) {
        val et = EditText(this).apply { setText(d.name); setSingleLine(); setSelection(d.name.length) }
        AlertDialog.Builder(this).setTitle("Đổi tên").setView(et)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Lưu") { _, _ ->
                val n = et.text.toString().trim()
                if (n.isNotEmpty()) { d.name = n; Store.save(d); refresh() }
            }.show()
    }

    private inner class VH(
        val root: LinearLayout, val thumb: ImageView, val name: TextView,
        val sub: TextView, val check: CheckBox
    ) : RecyclerView.ViewHolder(root)

    private inner class DocAdapter : RecyclerView.Adapter<VH>() {
        private var items: List<Doc> = emptyList()

        fun submit(l: List<Doc>) { items = l; notifyDataSetChanged() }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val row = ctx.hbox()
            row.setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(8))
            row.setBackgroundColor(0xFFFFFFFF.toInt())
            row.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(ctx.dp(10), ctx.dp(4), ctx.dp(10), ctx.dp(4)) }
            val th = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFFE0E6EE.toInt()) }
            row.addView(th, lp(ctx.dp(64), ctx.dp(84)))
            val col = ctx.vbox()
            col.setPadding(ctx.dp(14), 0, ctx.dp(8), 0)
            val n = ctx.label("", 16f, true, 0xFF111111.toInt()); n.maxLines = 2
            val s = ctx.label("", 13f, false, 0xFF666666.toInt())
            col.addView(n); col.addView(s)
            row.addView(col, lp(0, WRAP, 1f))
            val cb = CheckBox(ctx); cb.isClickable = false; cb.isFocusable = false
            row.addView(cb)
            return VH(row, th, n, s, cb)
        }

        override fun onBindViewHolder(h: VH, pos: Int) {
            val d = items[pos]
            h.name.text = d.name
            h.sub.text = Store.typeLabel(d.type) + " · " + d.pages.size + " trang · " + df.format(Date(d.updated))
            val first = d.pages.firstOrNull()
            if (first != null) Thumbs.load(lifecycleScope, h.thumb, d.proc(first), 260) else h.thumb.setImageDrawable(null)
            h.check.show(selecting)
            h.check.isChecked = d.id in selected
            h.root.setOnClickListener {
                if (selecting) {
                    if (!selected.add(d.id)) selected.remove(d.id)
                    notifyItemChanged(h.bindingAdapterPosition); updateTitle()
                } else openDoc(d.id)
            }
            h.root.setOnLongClickListener {
                if (selecting) false else { docMenu(d); true }
            }
        }
    }
}
