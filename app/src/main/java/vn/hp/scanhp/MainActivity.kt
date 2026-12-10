package vn.hp.scanhp

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
    private val TEAL = 0xFF2E9E7E.toInt()
    private val GREY = 0xFF8A94A0.toInt()

    private lateinit var busy: Busy
    private lateinit var panes: List<View>
    private lateinit var tabIcons: List<TextView>
    private lateinit var tabLabels: List<TextView>
    private lateinit var homeRecents: LinearLayout
    private lateinit var homeEmpty: TextView
    private lateinit var filesList: RecyclerView
    private lateinit var filesEmpty: TextView
    private lateinit var search: EditText
    private lateinit var selBar: LinearLayout
    private lateinit var selTitle: TextView
    private lateinit var chooseBtn: TextView
    private val adapter = DocAdapter()
    private var all: List<Doc> = emptyList()
    private var query = ""
    private var tab = 0
    private var selecting = false
    private val selected = LinkedHashSet<String>()
    private val df = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val id = r.data?.getStringExtra(ScanActivity.X_DOC)
        if (r.resultCode == RESULT_OK && id != null) openDoc(id)
    }
    private val importFilesLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) importUris(uris, false)
    }
    private val importImagesLauncher = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (!uris.isNullOrEmpty()) importUris(uris, false)
    }
    private val ocrPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) extractText(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        busy = Busy(this)

        val outer = FrameLayout(this)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val frame = FrameLayout(this)
        val home = buildHome()
        val files = buildFiles()
        val tools = buildTools()
        val me = buildMe()
        panes = listOf(home, files, tools, me)
        for (p in panes) frame.addView(p, FrameLayout.LayoutParams(MATCH, MATCH))
        col.addView(frame, lp(MATCH, 0, 1f))
        col.addView(buildNav(), lp(MATCH, dp(62)))
        outer.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        val fab = TextView(this).apply {
            text = "📷"
            textSize = 28f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(TEAL) }
            elevation = dp(8).toFloat()
            setOnClickListener { scan(Store.TYPE_AUTO) }
        }
        Fx.spring(fab)
        outer.addView(fab, FrameLayout.LayoutParams(dp(68), dp(68), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            .apply { bottomMargin = dp(28) })
        setContentView(outer)

        onBackPressedDispatcher.addCallback(this) {
            when {
                selecting -> setSelecting(false)
                tab != 0 -> showTab(0)
                else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        }
        showTab(0)
        handleIntent(intent)
        Updater.afterStart(this)
        Updater.check(this, false)
        Reporter.onStart(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        Updater.resumePending(this)
        refresh()
    }

    // ---------- khung giao diện ----------

    private fun circleTile(icon: String, label: String, bg: Int, onClick: () -> Unit): LinearLayout {
        val c = vbox()
        c.gravity = Gravity.CENTER_HORIZONTAL
        c.setPadding(dp(2), dp(6), dp(2), dp(6))
        val ic = TextView(this).apply {
            text = icon; textSize = 25f; gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(bg); setStroke(dp(1), 0xFFE3E8EE.toInt())
            }
        }
        c.addView(ic, lp(dp(62), dp(62)))
        c.addView(TextView(this).apply {
            text = label; textSize = 13f; gravity = Gravity.CENTER; setTextColor(0xFF222222.toInt())
            maxLines = 2; setPadding(0, dp(6), 0, 0)
        }, lp(MATCH, WRAP))
        c.setOnClickListener { onClick() }
        Fx.spring(c)
        return c
    }

    private fun buildHome(): View {
        val sv = ScrollView(this)
        val v = vbox()
        v.setPadding(dp(14), dp(10), dp(14), dp(100))

        val top = hbox()
        val s = TextView(this).apply {
            text = "🔍   Tìm tài liệu"; textSize = 16f; setTextColor(GREY)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0xFFEDEFF3.toInt()) }
            setOnClickListener { showTab(1); search.requestFocus() }
        }
        top.addView(s, lp(0, WRAP, 1f))
        top.addView(TextView(this).apply {
            text = "⚙"; textSize = 24f; setPadding(dp(14), 0, dp(4), 0); setTextColor(GREY)
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        })
        v.addView(top, lp(MATCH, WRAP))

        fun row(vararg tiles: View): LinearLayout {
            val r = LinearLayout(this); r.orientation = LinearLayout.HORIZONTAL
            for (t in tiles) r.addView(t, lp(0, WRAP, 1f))
            return r
        }
        val w = 0xFFFFFFFF.toInt()
        val r1 = row(
            circleTile("📷", "Quét\nthông minh", 0xFFE6F6F0.toInt()) { scan(Store.TYPE_AUTO) },
            circleTile("📕", "Công cụ\nPDF", 0xFFFDECEA.toInt()) { showTab(2) },
            circleTile("🖼", "Nhập\nảnh", 0xFFE8F0FE.toInt()) { importImagesLauncher.launch("image/*") },
            circleTile("📁", "Nhập\nfile", 0xFFE8F0FE.toInt()) {
                importFilesLauncher.launch(arrayOf("image/*", "application/pdf"))
            })
        val r2 = row(
            circleTile("🪪", "Thẻ CCCD\n2 mặt", 0xFFE6F6F0.toInt()) { scan(Store.TYPE_CARD) },
            circleTile("🔤", "Trích\nchữ", 0xFFE6F6F0.toInt()) { ocrPicker.launch("image/*") },
            circleTile("✍", "Chữ ký", 0xFFFFF4E0.toInt()) {
                startActivity(Intent(this, SignatureActivity::class.java))
            },
            circleTile("▦", "Tất cả", w) { showTab(2) })
        v.addView(r1, lp(MATCH, WRAP).apply { topMargin = dp(14) })
        v.addView(r2, lp(MATCH, WRAP).apply { topMargin = dp(4) })

        val head = hbox()
        head.addView(label("Gần đây", 24f, true, 0xFF111111.toInt()), lp(0, WRAP, 1f))
        head.addView(TextView(this).apply {
            text = "Xem tất cả  ›"; textSize = 14f; setTextColor(GREY); setOnClickListener { showTab(1) }
        })
        v.addView(head, lp(MATCH, WRAP).apply { topMargin = dp(22); bottomMargin = dp(8) })

        homeRecents = vbox()
        v.addView(homeRecents, lp(MATCH, WRAP))
        homeEmpty = TextView(this).apply {
            text = "Chưa có tài liệu.\nBấm nút máy ảnh ở giữa để quét."
            gravity = Gravity.CENTER; textSize = 15f; setTextColor(GREY); setPadding(dp(20), dp(40), dp(20), dp(40))
        }
        v.addView(homeEmpty, lp(MATCH, WRAP))
        sv.addView(v)
        return sv
    }

    private fun buildFiles(): View {
        val v = vbox()
        val head = hbox()
        head.setPadding(dp(16), dp(12), dp(10), dp(4))
        head.addView(label("Tệp", 24f, true, 0xFF111111.toInt()), lp(0, WRAP, 1f))
        chooseBtn = TextView(this).apply {
            text = "Chọn"; textSize = 16f; setTextColor(TEAL); setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { setSelecting(!selecting) }
        }
        head.addView(chooseBtn)
        v.addView(head, lp(MATCH, WRAP))

        search = EditText(this).apply {
            hint = "Tìm tài liệu…"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0xFFEDEFF3.toInt()) }
            doAfterTextChanged { query = it?.toString()?.trim() ?: ""; applyFilter() }
        }
        v.addView(search, lp(MATCH, WRAP).apply { setMargins(dp(12), dp(4), dp(12), dp(6)) })

        selBar = hbox()
        selBar.setPadding(dp(12), dp(0), dp(12), dp(4))
        selTitle = label("", 14f, true, 0xFF333333.toInt())
        selBar.addView(selTitle, lp(0, WRAP, 1f))
        selBar.addView(button("Ghép", true) { mergeSelected() })
        selBar.addView(button("Xóa", false) { deleteSelected() })
        selBar.show(false)
        v.addView(selBar, lp(MATCH, WRAP))

        val fr = FrameLayout(this)
        filesList = RecyclerView(this)
        filesList.layoutManager = LinearLayoutManager(this)
        filesList.adapter = adapter
        filesList.clipToPadding = false
        filesList.setPadding(0, 0, 0, dp(100))
        fr.addView(filesList, FrameLayout.LayoutParams(MATCH, MATCH))
        filesEmpty = TextView(this).apply {
            text = "Không có tài liệu nào"; gravity = Gravity.CENTER; textSize = 15f; setTextColor(GREY)
        }
        fr.addView(filesEmpty, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        v.addView(fr, lp(MATCH, 0, 1f))
        return v
    }

    private fun listRow(icon: String, title: String, desc: String, onClick: () -> Unit): View {
        val r = hbox()
        r.setPadding(dp(16), dp(14), dp(16), dp(14))
        r.background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.WHITE) }
        r.addView(TextView(this).apply { text = icon; textSize = 24f; setPadding(0, 0, dp(14), 0) })
        val c = vbox()
        c.addView(label(title, 16f, true, 0xFF111111.toInt()))
        if (desc.isNotEmpty()) c.addView(label(desc, 12f, false, GREY))
        r.addView(c, lp(0, WRAP, 1f))
        r.addView(TextView(this).apply { text = "›"; textSize = 22f; setTextColor(GREY) })
        r.setOnClickListener { onClick() }
        Fx.spring(r)
        r.layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(12), dp(5), dp(12), dp(5)) }
        return r
    }

    private fun tool(act: String) = {
        startActivity(Intent(this, ToolsActivity::class.java).putExtra("act", act))
    }

    private fun buildTools(): View {
        val sv = ScrollView(this)
        val v = vbox()
        v.setPadding(0, dp(12), 0, dp(100))
        v.addView(label("Công cụ", 24f, true, 0xFF111111.toInt()), lp(MATCH, WRAP).apply { setMargins(dp(16), 0, 0, dp(8)) })
        v.addView(listRow("🧩", "Ghép PDF / ảnh", "Nối nhiều file thành một", tool("merge")))
        v.addView(listRow("✂", "Tách / lấy trang PDF", "Chọn khoảng trang cần giữ", tool("split")))
        v.addView(listRow("🗜", "Nén PDF", "Giảm dung lượng để gửi Zalo, email", tool("compress")))
        v.addView(listRow("🖼", "PDF → ảnh JPG", "Mỗi trang một ảnh", tool("toimg")))
        v.addView(listRow("📄", "Ảnh → PDF", "Ghép nhiều ảnh thành PDF", tool("img2pdf")))
        v.addView(listRow("🪪", "Quét thẻ CCCD 2 mặt", "Tự đọc QR, xuất A4 đúng kích thước thẻ") { scan(Store.TYPE_CARD) })
        v.addView(listRow("🔤", "Trích chữ (OCR)", "Chọn ảnh, nhận dạng tiếng Việt") { ocrPicker.launch("image/*") })
        v.addView(listRow("✍", "Chữ ký của tôi", "Vẽ tay hoặc tách từ ảnh") {
            startActivity(Intent(this, SignatureActivity::class.java))
        })
        sv.addView(v)
        return sv
    }

    private fun buildMe(): View {
        val sv = ScrollView(this)
        val v = vbox()
        v.setPadding(0, dp(12), 0, dp(100))
        v.addView(label("Tôi", 24f, true, 0xFF111111.toInt()), lp(MATCH, WRAP).apply { setMargins(dp(16), 0, 0, dp(8)) })
        val card = vbox(18)
        card.background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(TEAL) }
        card.addView(label("ScanHP", 24f, true, Color.WHITE))
        card.addView(label("Phiên bản ${BuildConfig.VERSION_NAME}", 14f, false, 0xFFE6F6F0.toInt()))
        card.addView(label("Miễn phí · không quảng cáo · dữ liệu chỉ nằm trên máy\nTác giả: Nguyễn Hồ Hoài Phúc (HP-wukoong)", 13f, false, 0xFFE6F6F0.toInt()))
        v.addView(card, lp(MATCH, WRAP).apply { setMargins(dp(12), dp(4), dp(12), dp(10)) })
        v.addView(listRow("⚙", "Cài đặt", "Tự chụp, bộ lọc mặc định, viền thẻ") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        v.addView(listRow("⬆", "Kiểm tra bản mới", "Tải và cài ngay từ GitHub") { Updater.check(this, true) })
        v.addView(listRow("🐞", "Báo lỗi / gửi nhật ký", "Gửi log lên GitHub để kiểm tra và sửa") {
            val et = EditText(this).apply { hint = "Mô tả lỗi (không bắt buộc)"; minLines = 2 }
            AlertDialog.Builder(this).setTitle("Báo lỗi").setView(et)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Gửi") { _, _ -> Reporter.feedback(this, et.text.toString()) { toast(it) } }.show()
        })
        v.addView(listRow("🌐", "Trang GitHub", "HP-wukoong/ScanHP") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/HP-wukoong/ScanHP")))
        })
        sv.addView(v)
        return sv
    }

    private fun buildNav(): View {
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setBackgroundColor(Color.WHITE)
        bar.elevation = dp(10).toFloat()
        val icons = ArrayList<TextView>(); val labels = ArrayList<TextView>()
        fun item(icon: String, name: String, idx: Int): View {
            val c = vbox()
            c.gravity = Gravity.CENTER
            val i = TextView(this).apply { text = icon; textSize = 21f; gravity = Gravity.CENTER }
            val l = TextView(this).apply { text = name; textSize = 12f; gravity = Gravity.CENTER }
            c.addView(i); c.addView(l)
            icons.add(i); labels.add(l)
            c.setOnClickListener { showTab(idx) }
            Fx.spring(c)
            return c
        }
        bar.addView(item("🏠", "Trang chủ", 0), lp(0, MATCH, 1f))
        bar.addView(item("🗂", "Tệp", 1), lp(0, MATCH, 1f))
        bar.addView(View(this), lp(0, MATCH, 1f))
        bar.addView(item("🧰", "Công cụ", 2), lp(0, MATCH, 1f))
        bar.addView(item("👤", "Tôi", 3), lp(0, MATCH, 1f))
        tabIcons = icons; tabLabels = labels
        return bar
    }

    private fun showTab(t: Int) {
        if (selecting && t != 1) setSelecting(false)
        tab = t
        for ((i, p) in panes.withIndex()) p.show(i == t)
        for (i in tabIcons.indices) {
            tabLabels[i].setTextColor(if (i == t) TEAL else GREY)
            tabIcons[i].alpha = if (i == t) 1f else 0.55f
        }
    }

    // ---------- dữ liệu ----------

    private fun refresh() {
        runBg(null, "", { Store.list() }) { l ->
            all = l
            selected.retainAll(l.map { it.id }.toSet())
            applyFilter()
            buildRecents()
        }
    }

    private fun buildRecents() {
        homeRecents.removeAllViews()
        homeEmpty.show(all.isEmpty())
        for ((i, d) in all.take(6).withIndex()) {
            val box = vbox()
            box.background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.WHITE) }
            box.setPadding(dp(10), dp(10), dp(10), dp(10))
            val row = hbox()
            val th = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFFE0E6EE.toInt()) }
            val f = d.pages.firstOrNull()
            if (f != null) Thumbs.load(lifecycleScope, th, d.proc(f), 260)
            row.addView(th, lp(dp(66), dp(86)))
            val c = vbox()
            c.setPadding(dp(14), 0, dp(6), 0)
            c.addView(label(d.name, 16f, true, 0xFF111111.toInt()).apply { maxLines = 2 })
            c.addView(label(df.format(Date(d.updated)) + "  ·  " + d.pages.size + " trang", 13f, false, GREY))
            row.addView(c, lp(0, WRAP, 1f))
            box.addView(row)
            if (i == 0) {
                val act = hbox()
                act.addView(button("Chia sẻ", false) { shareDoc(d) }, lp(0, WRAP, 1f))
                act.addView(button("Trích chữ", false) {
                    startActivity(Intent(this, OcrActivity::class.java).putExtra(OcrActivity.X_DOC, d.id).putExtra(OcrActivity.X_PAGE, -1))
                }, lp(0, WRAP, 1f))
                act.addView(button("Xem") { openDoc(d.id) }, lp(0, WRAP, 1f))
                box.addView(act, lp(MATCH, WRAP).apply { topMargin = dp(8) })
            }
            box.setOnClickListener { openDoc(d.id) }
            box.setOnLongClickListener { docMenu(d); true }
            homeRecents.addView(box, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
    }

    private fun applyFilter() {
        val q = query.lowercase()
        val l = if (q.isEmpty()) all else all.filter { it.name.lowercase().contains(q) || it.note.lowercase().contains(q) }
        adapter.submit(l)
        filesEmpty.show(l.isEmpty())
        updateSel()
    }

    private fun setSelecting(v: Boolean) {
        selecting = v
        if (!v) selected.clear()
        adapter.notifyDataSetChanged()
        updateSel()
    }

    private fun updateSel() {
        selBar.show(selecting)
        chooseBtn.text = if (selecting) "Hủy" else "Chọn"
        selTitle.text = "Đã chọn ${selected.size}"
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
            importUris(uris, true)
        }
    }

    private fun scan(type: String) {
        scanLauncher.launch(Intent(this, ScanActivity::class.java).putExtra(ScanActivity.X_TYPE, type))
    }

    private fun openDoc(id: String) {
        startActivity(Intent(this, DocActivity::class.java).putExtra(DocActivity.X_DOC, id))
    }

    private fun shareDoc(d: Doc) {
        runBg(busy, "Đang tạo PDF…", {
            Exporter.exportPdf(this, d, Prefs.pdfQuality, Prefs.pageSize, null, null)
        }) { f -> Exporter.share(this, listOf(f), "application/pdf") }
    }

    private fun extractText(uri: Uri) {
        runBg(busy, "Đang chuẩn bị ảnh…", {
            val d = Store.create("Trích chữ " + Exporter.stamp(), Store.TYPE_AUTO)
            PdfTools.importImages(this, d, listOf(uri)) { _, _ -> }
            if (d.pages.isEmpty()) { Store.delete(d); null } else d.id
        }) { id ->
            if (id == null) toast("Không đọc được ảnh")
            else startActivity(Intent(this, OcrActivity::class.java).putExtra(OcrActivity.X_DOC, id).putExtra(OcrActivity.X_PAGE, 0))
        }
    }

    // ---------- ghép / xóa ----------

    private fun mergeSelected() {
        val docs = selected.mapNotNull { id -> all.firstOrNull { it.id == id } }
        if (docs.size < 2) { toast("Chọn ít nhất 2 tài liệu để ghép"); return }
        val et = EditText(this).apply { setText("Ghép " + Exporter.stamp()); setSingleLine() }
        AlertDialog.Builder(this)
            .setTitle("Ghép ${docs.size} tài liệu")
            .setMessage("Trang nối theo thứ tự bạn chọn. Tài liệu gốc được giữ nguyên.")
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

    private fun importUris(uris: List<Uri>, ask: Boolean) {
        val pdfs = uris.filter { PdfTools.isPdf(this, it) }
        val imgs = uris.filter { it !in pdfs }
        if (imgs.isEmpty() || !ask) { runImport(imgs, pdfs, Store.TYPE_AUTO); return }
        val types = arrayOf(Store.TYPE_AUTO, Store.TYPE_DOC, Store.TYPE_PAPER, Store.TYPE_CARD)
        AlertDialog.Builder(this)
            .setTitle("Nhập ${imgs.size} ảnh thành…")
            .setItems(arrayOf("Tự nhận dạng (khuyên dùng)", "Tài liệu", "Giấy tờ", "CCCD / Thẻ")) { _, w ->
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
            else if (r.second == 1) { Fx.burst(this, "XONG!"); openDoc(r.first!!) }
            else { toast("Đã nhập ${r.second} tài liệu"); refresh() }
        }
    }

    private fun docMenu(d: Doc) {
        AlertDialog.Builder(this)
            .setTitle(d.name)
            .setItems(arrayOf("Mở", "Đổi tên", "Chia sẻ PDF nhanh", "Xóa")) { _, w ->
                when (w) {
                    0 -> openDoc(d.id)
                    1 -> rename(d)
                    2 -> shareDoc(d)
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

    // ---------- danh sách tệp ----------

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
            row.background = GradientDrawable().apply { cornerRadius = ctx.dp(14).toFloat(); setColor(Color.WHITE) }
            row.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(ctx.dp(12), ctx.dp(4), ctx.dp(12), ctx.dp(4)) }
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
                    notifyItemChanged(h.bindingAdapterPosition); updateSel()
                } else openDoc(d.id)
            }
            h.root.setOnLongClickListener {
                if (selecting) false else { docMenu(d); true }
            }
        }
    }
}
